import NurseryLogCore
import SwiftUI

struct JournalFilters: View {
    @FocusState private var searches: Bool
    @State private var picksDay = false
    @ScaledMetric private var iconScale = 1.0
    @Binding var filter: JournalFilter

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.icon) {
            searchField
            ViewThatFits(in: .horizontal) {
                HStack(spacing: Spacing.icon) {
                    activityMenu
                    dayField
                    photosButton
                }
                VStack(spacing: Spacing.icon) {
                    activityMenu
                    HStack(spacing: Spacing.icon) {
                        dayField
                        photosButton
                    }
                }
                VStack(alignment: .leading, spacing: Spacing.icon) {
                    activityMenu
                    dayField
                    photosButton
                }
            }
            .environment(\.fieldInset, 8)
        }
        .sheet(isPresented: $picksDay) {
            SheetScaffold("Journal date") {
                // Unlike a date picker, this can start with nothing chosen. Choosing the same day again clears it.
                MultiDatePicker("Journal date", selection: Binding {
                    Set(filter.day.map { [$0] } ?? [])
                } set: { days in
                    filter.day = days.first { $0 != filter.day }
                    picksDay = false
                })
                // The system calendar draws its days in the wrong place after a rotation changes its width.
                .frame(maxWidth: 340)
                .frame(maxWidth: .infinity)
            } actions: {
                if filter.day != nil {
                    Button("Show all dates") {
                        filter.day = nil
                        picksDay = false
                    }
                    .buttonStyle(.secondary)
                }
            }
        }
    }

    private var searchField: some View {
        HStack(spacing: 10) {
            Glyph(.search, size: 19).foregroundStyle(Palette.muted)
            TextField("Search journal", text: $filter.text, prompt: Text("Search notes and activities").foregroundStyle(Palette.muted))
                .focused($searches)
                .submitLabel(.search)
                .autocorrectionDisabled()
                .accessibilityLabel("Search journal")
                .accessibilityIdentifier("journal-search")
        }
        .padding(.trailing, filter.text.isEmpty ? 0 : 32)
        .fieldBox(isFocused: searches)
        .onTapGesture { searches = true }
        .overlay(alignment: .trailing) {
            if !filter.text.isEmpty { IconButton("Clear search", icon: .x, color: Palette.muted) { filter.text = "" } }
        }
    }

    private var activityMenu: some View {
        let activities: [(JournalFilter.Activity, String)] =
            [(.all, "All activities"), (.upcoming, "Upcoming")] + Kind.allCases.map { (.kind($0), $0.label) }
        return SelectRow("Activity", options: activities, selection: $filter.activity, showsTitle: false, fitsOptions: true)
            .accessibilityIdentifier("journal-kind")
    }

    private var dayField: some View {
        let day = filter.day?.date.map(Self.text) ?? "All dates"
        return Button {
            // Otherwise the keyboard comes back over the entries of the chosen day.
            searches = false
            picksDay = true
        } label: {
            ZStack(alignment: .leading) {
                // Keeps the row from changing its layout when a date is chosen.
                Text(Self.text(Date(timeIntervalSince1970: 1_853_000_000))).lineLimit(1).hidden()
                Text(day).frame(maxWidth: .infinity, alignment: .leading)
            }
            .multilineTextAlignment(.leading)
            // Clears the icon of the button on top, which stops growing before the text does.
            .padding(.trailing, 20 + 10 * min(iconScale, Glyph.maxScale))
            .fieldBox()
        }
        .buttonStyle(.dimming)
        .accessibilityLabel("Journal date")
        .accessibilityValue(day)
        .accessibilityIdentifier("journal-date")
        .overlay(alignment: .trailing) {
            if filter.day == nil {
                Glyph(.calendarDays, size: 17).foregroundStyle(Palette.muted).padding(.trailing, 8).allowsHitTesting(false)
            } else {
                IconButton("Clear journal date", icon: .x, color: Palette.muted) { filter.day = nil }
            }
        }
    }

    private var photosButton: some View {
        IconButton("Photos only", icon: .image, isOn: filter.photosOnly) { filter.photosOnly.toggle() }
            .accessibilityIdentifier("journal-photos")
    }

    private static func text(_ day: Date) -> String { day.formatted(date: .abbreviated, time: .omitted) }
}
