import NurseryLogCore
import SwiftUI

/// A journal entry in a list. Opens its form.
struct EntryRow: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.calendar) private var calendar
    @Environment(\.dynamicTypeSize) private var typeSize
    let entry: Entry
    /// The short date above the time, for lists without day headings.
    var date: String?

    var body: some View {
        let (title, detail) = summary(entry, session.state?.baby.units ?? .us)
        let note = entry.note ?? ""
        let time = Format.time(entry.start, calendar)
        Button { app.edit(entry) } label: {
            HStack(alignment: isLarge ? .top : .center, spacing: 11) {
                if entry.hasPhoto {
                    EntryThumbnail(entry: entry)
                } else {
                    SymbolBadge(tone: entry.kind.tone) { CareIcon(entry.kind) }
                }
                let layout = isLarge ? AnyLayout(VStackLayout(alignment: .leading, spacing: 3)) : AnyLayout(HStackLayout(spacing: 11))
                layout {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(title).type(.figtree(16, 720, lineHeight: 1.35))
                        if !detail.isEmpty { Text(detail).lineLimit(isLarge ? nil : 2) }
                        if !note.isEmpty { Text(note).lineLimit(isLarge ? nil : 2) }
                        Text(authors).type(.small).foregroundStyle(Palette.muted)
                    }
                    .type(.figtree(14.6, 400, lineHeight: 1.35))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    VStack(alignment: isLarge ? .leading : .trailing, spacing: 3) {
                        if let date { Text(date).type(.small) }
                        Text(time)
                        if entry.isRunning {
                            HStack(spacing: Spacing.inset) {
                                Glyph(.timer, size: 13)
                                ElapsedText(since: entry.start)
                            }
                            .type(.small)
                            .foregroundStyle(Palette.accent)
                        }
                        if isPlanned { Text("Planned").type(.small) }
                    }
                    .type(.figtree(14.6, 620, lineHeight: 1.35))
                    .foregroundStyle(Palette.muted)
                    .fixedSize(horizontal: !isLarge, vertical: true)
                }
            }
            .multilineTextAlignment(.leading)
            .padding(.vertical, 14)
            .contentShape(.rect)
        }
        .buttonStyle(.dimming)
        .accessibilityLabel([
            title, detail, note, authors, date ?? "", time,
            entry.isRunning ? "Timer running, " + Format.duration(app.now - entry.start) : "", isPlanned ? "Planned" : "", entry.hasPhoto ? "Attached photo" : "",
        ].filter { !$0.isEmpty }.joined(separator: ", "))
        .accessibilityIdentifier("entry-row")
    }

    private var isLarge: Bool { typeSize.isAccessibilitySize }

    // Only planned kinds can lie ahead, so other rows don't follow the clock.
    private var isPlanned: Bool {
        plannedKinds.contains(entry.kind) && entry.start > app.now + EntryLimits.plannedThresholdMs
    }

    private var authors: String { session.authors(of: entry) }
}

extension Session {
    /// "Sam · Edited by Alex"
    func authors(of entry: Entry) -> String {
        let author = state?.memberName(entry.author)
        let editor = entry.updatedBy == entry.author ? nil : state?.memberName(entry.updatedBy)
        return [author, editor.map { "Edited by " + $0 }].compactMap(\.self).joined(separator: " · ")
    }
}

/// A running timer's time. It follows the clock on its own, so the views around it don't.
struct ElapsedText: View {
    @Environment(AppModel.self) private var app
    private let start: Milliseconds

    init(since start: Milliseconds) { self.start = start }

    var body: some View { FittingText(Format.elapsed(app.now - start)) }
}

private struct EntryThumbnail: View {
    @Environment(Session.self) private var session
    @Environment(\.displayScale) private var displayScale
    @ScaledMetric private var scale = 1.0
    let entry: Entry

    var body: some View {
        let side = 40 * min(scale, Glyph.maxScale)
        PhotoLoader(key: entry.version, maxPixels: side * displayScale * 2, freesOffScreen: true) {
            try await session.photo(for: entry)
        } content: { photo in
            CareIcon(entry.kind)
                .foregroundStyle(entry.kind.tone.foreground)
                .frame(width: side, height: side)
                .background(entry.kind.tone.background)
                .overlay {
                    if let photo { Image(uiImage: photo).resizable().scaledToFill() }
                }
                .clipShape(.rect(cornerRadius: Radius.photo))
        }
    }
}

/// Shown while the journal has no entries at all.
struct EmptyJournal: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        EmptyState("Your log is ready", message: "Record the first activity and everyone in your family will see it here.", icon: .clipboardList) {
            Button("Log an activity", icon: .plus) { app.openPicker() }.buttonStyle(.compact(.secondary))
        }
        .padding(.top, 7)
    }
}
