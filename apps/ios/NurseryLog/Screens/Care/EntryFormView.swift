import NurseryLogCore
import SwiftUI

/// Logs a new activity, or edits `entry`.
struct EntryFormView: View {
    @Environment(Session.self) private var session
    /// The current version of an entry that changed while its form was open.
    @State private var reopened: Entry?
    let kind: Kind
    let entry: Entry?

    var body: some View {
        if let state = session.state {
            let entry = reopened ?? entry
            EntryForm(
                draft: EntryDraft(kind: entry?.kind ?? kind, entry: entry, state: state, now: Date.now.ms),
                journal: LiveJournal(state, editing: entry), reopen: { reopened = $0 })
                .id(entry?.version)
        }
    }
}

/// What an open form follows in the journal. Found once per change of the journal, not on every keystroke.
private struct LiveJournal {
    struct Conflict {
        let message: String
        /// Nil when the entry was deleted.
        let current: Entry?
    }

    let newborn: NewbornMode
    /// The newest two, which include the newest one besides the feed in the form.
    let newestFeeds: [Entry]
    /// What happened to the entry since the form opened. Nothing can be saved then.
    let conflict: Conflict?

    init(_ state: JournalState, editing entry: Entry?) {
        newborn = state.newborn
        newestFeeds = Array(state.entries.lazy.filter { $0.kind == .feed }.prefix(2))
        conflict = entry.flatMap { Self.conflict($0, state) }
    }

    private static func conflict(_ entry: Entry, _ state: JournalState) -> Conflict? {
        guard let current = state.entries.first(where: { $0.id == entry.id }) else {
            return Conflict(message: "This entry was deleted, so it can’t be saved. You can still copy what you typed.", current: nil)
        }
        if current.version == entry.version { return nil }
        let who = current.updatedBy == state.me.id ? "You" : state.memberName(current.updatedBy) ?? "Someone"
        return Conflict(
            message: entry.isRunning && !current.isRunning
                ? who + " finished this timer. Reopen the entry to change it." : who + " changed this entry. Reopen it before saving.",
            current: current)
    }
}

private struct EntryForm: View {
    private enum Field { case title, dose, note }

    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.isNarrow) private var isNarrow
    @Environment(\.dismiss) private var dismiss
    @FocusState private var focus: Field?
    @State private var draft: EntryDraft
    @State private var opened: EntryDraft
    @State private var photoSource: PhotoSource?
    @State private var isSaving = false
    @State private var sent: Submission?
    @State private var isDeleting = false
    @State private var confirmsLeaving = false
    @State private var error = ""
    /// Makes a new banner for every failure, because VoiceOver stays silent about one that didn't change.
    @State private var attempt = 0
    private let journal: LiveJournal
    private let reopen: (Entry) -> Void

    /// SwiftUI keeps the first draft, so live updates never reset the form.
    init(draft: EntryDraft, journal: LiveJournal, reopen: @escaping (Entry) -> Void) {
        _draft = State(initialValue: draft)
        _opened = State(initialValue: draft)
        self.journal = journal
        self.reopen = reopen
    }

    var body: some View {
        SheetScaffold(
            (draft.previous == nil ? "Log " : "Edit ") + draft.kind.label.lowercased(),
            closeTitle: "Cancel", isBusy: isSaving, hasChanges: hasChanges, leavePrompt: conflict == nil ? .unsaved : .unsavable,
            notice: conflict?.message
        ) {
            if let previous = draft.previous { history(previous) }
            if draft.kind == .feed {
                Choices("Feeding method", options: [(.nursing, "Nursing"), (.bottle, "Bottle"), (.solids, "Solids")], selection: $draft.method)
                FeedSchedule(
                    draft: $draft, isEarlier: isEarlierFeed(journal.newestFeeds, id: draft.id, start: draft.startMs))
            }
            if draft.nursing || draft.kind == .pump {
                Choices("Side", options: [(.left, "Left"), (.right, "Right"), (.both, "Both")], selection: $draft.side)
            }
            if draft.timed {
                let labels: [EntryDraft.Mode: String] = [.timer: "Timer", .manual: "Start & end", .amount: "Amount only"]
                Choices("Timing", options: draft.availableModes.map { ($0, labels[$0]!) }, selection: $draft.mode)
            }
            if draft.bottle { SelectRow("Milk", options: milks, selection: $draft.milk) }
            if draft.bottle || draft.kind == .pump {
                let isOptional = draft.kind == .pump && draft.mode != .amount
                NumberField("Amount (\(Format.volumeUnit(draft.units)))" + (isOptional ? " · Optional" : ""), text: $draft.amount)
                    .accessibilityIdentifier("field-amount")
            }
            if draft.kind == .feed && draft.method == .solids {
                TextEntryField("Food and amount", text: $draft.food, prompt: "Avocado, 2 teaspoons", limit: EntryLimits.maxText)
            }
            if draft.kind == .diaper { diaper }
            if draft.kind == .growth { growth }
            if draft.kind == .temperature {
                NumberField("Temperature (\(Format.temperatureUnit(draft.units)))", text: $draft.temperature)
            }
            titleAndDose
            EntryTimes(draft: $draft)
            TextEntryField("Notes", text: $draft.note, prompt: "Anything to remember?", limit: EntryLimits.maxNote, lines: 2...8)
                .focused($focus, equals: .note)
                .accessibilityIdentifier("field-note")
            if draft.kind == .milestone || draft.kind == .note || draft.previous?.hasPhoto == true {
                PhotoField(entry: draft.previous, photo: $draft.photo, source: $photoSource, onFailure: fail)
            }
        } actions: {
            if let conflict {
                Button(conflict.current == nil ? "Close" : "Reopen entry", icon: conflict.current == nil ? .x : .refreshCw) {
                    if hasChanges { confirmsLeaving = true } else { leave() }
                }
                .buttonStyle(.primary)
                .accessibilityIdentifier("entry-reopen")
            } else {
                if !error.isEmpty { ErrorBanner(error).id(attempt) }
                if error == PhotoField.cameraIsOff { SettingsButton() }
                if isDeleting { deleteConfirmation } else { saveActions }
            }
        }
        .disabled(isSaving)
        .leavePrompt(conflict?.current == nil ? .unsavable : .reopening, isPresented: $confirmsLeaving, leave: leave)
        .onChange(of: journal.newborn, followFamily)
        .onChange(of: resendsSchedule) { if !resendsSchedule { followFamily() } }
        .onChange(of: photoSource) { if photoSource != nil { error = "" } }
        .onSubmit { focus = focus == .title && hasDose ? .dose : .note }
    }

    /// The form's own save also changes the entry, so it doesn't count.
    private var conflict: LiveJournal.Conflict? { isSaving ? nil : journal.conflict }
    private var hasChanges: Bool { photoSource != nil || draft.differs(from: opened) }
    private var canSubmit: Bool { !isSaving && conflict == nil }
    private var canSave: Bool { canSubmit && photoSource == nil }

    /// Whether trying again would send a schedule that was chosen here. Until the form is edited it keeps showing that one.
    private var resendsSchedule: Bool { sent.map { $0.input.nextFeed != nil && !draft.differs(from: $0.draft) } ?? false }

    private func followFamily() {
        guard !resendsSchedule else { return }
        draft.follow(journal.newborn)
        opened.follow(journal.newborn)
        sent?.draft.follow(journal.newborn)
    }

    private func leave() {
        if let current = conflict?.current { reopen(current) } else { dismiss() }
    }

    // MARK: Fields

    @ViewBuilder private func history(_ entry: Entry) -> some View {
        let author = session.state?.memberName(entry.author) ?? ""
        let editor = entry.updatedBy == entry.author ? nil : session.state?.memberName(entry.updatedBy)
        Text("Logged by \(author)" + (editor.map { " · Last edited by " + $0 } ?? "")).type(.small).foregroundStyle(Palette.muted)
        if entry.isRunning, let current = conflict == nil ? entry : conflict?.current { TimerBanner(entry: current) }
    }

    private var milks: [(Milk?, String)] {
        let known: [(Milk?, String)] = [(.breast, "Breast milk"), (.formula, "Formula"), (.mixed, "Mixed"), (.other, "Other")]
        guard let previous = draft.previous, !known.contains(where: { $0.0 == previous.milk }) else { return known }
        // A newer server may know more kinds of milk than this list.
        return [(previous.milk, previous.milk.map { $0.rawValue.prefix(1).uppercased() + $0.rawValue.dropFirst() } ?? "Not recorded")] + known
    }

    @ViewBuilder private var diaper: some View {
        Choices("Diaper type", options: [(.wet, "Wet"), (.dirty, "Dirty"), (.both, "Both"), (.dry, "Dry")], selection: $draft.diaper)
        if draft.showsStoolColor {
            TextEntryField("Stool color · Optional", text: $draft.color, limit: EntryLimits.maxText)
        }
    }

    @ViewBuilder private var growth: some View {
        let unit = Format.lengthUnit(draft.units)
        if draft.units == .us {
            pair {
                NumberField("Weight (lb)", text: $draft.pounds)
                NumberField("Plus ounces", text: $draft.ounces)
            }
        } else {
            NumberField("Weight (kg)", text: $draft.kilograms)
        }
        pair {
            NumberField("Length (\(unit))", text: $draft.length)
            NumberField("Head circumference (\(unit))", text: $draft.head)
        }
    }

    private var hasDose: Bool { draft.kind == .vaccine || draft.kind == .medicine }

    @ViewBuilder private var titleAndDose: some View {
        let titles: [Kind: String] = [
            .note: "Title", .milestone: "Milestone", .visit: "Visit or doctor", .vaccine: "Vaccine name", .medicine: "Medicine name",
        ]
        if let title = titles[draft.kind] {
            TextEntryField(title, text: $draft.title, limit: EntryLimits.maxText)
                .focused($focus, equals: .title)
                .submitLabel(.next)
                .accessibilityIdentifier("field-title")
        }
        if hasDose {
            TextEntryField("Dose · Optional", text: $draft.dose, limit: EntryLimits.maxText)
                .focused($focus, equals: .dose)
                .submitLabel(.next)
        }
    }

    /// Two controls side by side, or stacked when the text is large.
    private func pair(@ViewBuilder _ content: () -> some View) -> some View {
        let layout = typeSize.stacksPairs(isNarrow: isNarrow)
            ? AnyLayout(VStackLayout(spacing: Spacing.stack)) : AnyLayout(HStackLayout(alignment: .bottom, spacing: 9))
        return layout(content)
    }

    // MARK: Actions

    private static let deleteQuestion = "Delete this entry for everyone? This can’t be undone."

    @ViewBuilder private var saveActions: some View {
        if draft.canStop {
            Button("Stop & save", icon: .square) { save(stop: true) }
                .buttonStyle(.primary)
                .disabled(!canSave)
                .accessibilityIdentifier("entry-stop")
        }
        HStack(spacing: 7) {
            if draft.previous != nil {
                IconButton("Delete entry", icon: .trash2, color: Palette.danger) {
                    dismissKeyboard()
                    isDeleting = true
                    AccessibilityNotification.Announcement(Self.deleteQuestion).post()
                }
                .accessibilityIdentifier("entry-delete")
            }
            let starts = draft.timer && !draft.canStop
            let title = isSaving ? "Saving…" : starts ? "Start timer"
                : draft.previous == nil ? "Save " + draft.kind.label.lowercased() : "Save changes"
            Button(title, icon: starts ? .play : .check) { save() }
                .buttonStyle(draft.canStop ? .secondary : .primary)
                .disabled(!canSave)
                .accessibilityIdentifier("entry-save")
        }
    }

    @ViewBuilder private var deleteConfirmation: some View {
        Text(Self.deleteQuestion).frame(maxWidth: .infinity, alignment: .leading)
        pair {
            Button("Keep entry") { isDeleting = false }.buttonStyle(.secondary)
            Button("Delete entry") {
                if let previous = draft.previous { submit(LogEntryInput(previous.fields), remove: true) }
            }
            .buttonStyle(.danger)
            .accessibilityIdentifier("entry-delete-confirm")
        }
    }

    /// What was sent last. Until the form is edited, trying again sends exactly the same, also the time a timer was stopped.
    private struct Submission {
        var draft: EntryDraft
        let stop: Bool
        let input: LogEntryInput
    }

    private func save(stop: Bool = false) {
        // A second tap can arrive before the buttons are drawn as disabled.
        guard canSave else { return }
        do {
            if let sent, sent.stop == stop, !draft.differs(from: sent.draft) { return submit(sent.input) }
            let input = try draft.makeInput(now: Date.now.ms, stop: stop)
            sent = Submission(draft: draft, stop: stop, input: input)
            submit(input)
        } catch {
            fail(errorMessage(error))
        }
    }

    private func fail(_ message: String) {
        dismissKeyboard()
        error = message
        attempt += 1
    }

    private func submit(_ input: LogEntryInput, remove: Bool = false) {
        guard canSubmit else { return }
        isSaving = true
        error = ""
        dismissKeyboard()
        Task {
            do {
                // A finished save closes the form, so it stays busy until then.
                try await app.save(input, previous: draft.previous, remove: remove)
            } catch {
                isSaving = false
                if !(error is CancellationError) { fail(errorMessage(error)) }
            }
        }
    }
}

/// Counts until someone finishes the timer. VoiceOver hears minutes, so it isn't interrupted every second.
private struct TimerBanner: View {
    @Environment(AppModel.self) private var app
    let entry: Entry

    var body: some View {
        let title = entry.isRunning ? "Timer running" : "Timer finished"
        let elapsed = (entry.isRunning ? app.now : entry.end ?? entry.start) - entry.start
        AdaptiveRow {
            Text(title)
        } trailing: {
            FittingText(Format.elapsed(elapsed)).type(.figtree(18, 720))
        }
        .foregroundStyle(Palette.accent)
        .padding(.horizontal, 15)
        .padding(.vertical, 13)
        .background(Palette.soft, in: .rect(cornerRadius: Radius.field))
        .accessibilityElement()
        .accessibilityLabel(title)
        .accessibilityValue(Format.duration(elapsed))
    }
}

/// Start and end. Only planned kinds can lie ahead, and the limit follows the clock while the form is open.
private struct EntryTimes: View {
    @Environment(AppModel.self) private var app
    @Binding var draft: EntryDraft

    var body: some View {
        DateTimeField(draft.timed && draft.mode != .amount ? "Start" : "Date and time", date: $draft.start, in: range(including: draft.start))
        if draft.manual { DateTimeField("End", date: $draft.end, in: range(including: draft.end)) }
        if draft.showsOptionalEnd {
            OptionalDateTimeField(
                "End time · Optional", date: $draft.optionalEnd, in: range(including: draft.optionalEnd ?? .distantPast),
                hint: draft.newborn && draft.countFrom == .end ? "Leave blank to count from the logged time." : nil)
        }
    }

    /// A time that is already stored stays, also when the phone that wrote it ran ahead.
    private func range(including date: Date) -> ClosedRange<Date> {
        .distantPast ... (plannedKinds.contains(draft.kind) ? .distantFuture : max(date, Date(ms: app.minute + 60_000 - 1)))
    }
}

extension DynamicTypeSize {
    /// Whether two controls beside each other would break their words.
    func stacksPairs(isNarrow: Bool) -> Bool { isAccessibilitySize || isNarrow && self >= .xxLarge }
}
