import NurseryLogCore
import SwiftUI

struct MainView: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.colorScheme) private var colorScheme
    @State private var showsSidebar = false

    var body: some View {
        @Bindable var app = app
        tabs(selection: $app.tab)
            .tabViewStyle(.sidebarAdaptable)
            // The iPad's sidebar writes white on the selected row, which can't be read on the dark theme's mint.
            .tint(showsSidebar && colorScheme == .dark ? Palette.accent.mix(with: Palette.paper, by: 0.56, in: .device) : Palette.accent)
            // Announced here because every open tab has its own banner.
            .onChange(of: session.isPaused, initial: true) {
                if session.isPaused { AccessibilityNotification.Announcement(SyncBanner.message).post() }
            }
            .sheet(item: $app.sheet) { sheet in
                switch sheet {
                case .picker: ActivityPickerView()
                case let .entry(kind, entry): EntryFormView(kind: kind, entry: entry)
                case .notifications: NotificationsView()
                }
            }
    }

    @ViewBuilder private func tabs(selection: Binding<AppModel.Tab>) -> some View {
        let tabs = TabView(selection: selection) {
            Tab("Today", systemImage: "house", value: .today) { stack { TodayView() } }.accessibilityIdentifier("tab-today")
            Tab("Journal", systemImage: "book", value: .journal) { stack { JournalView() } }.accessibilityIdentifier("tab-journal")
            Tab("Trends", systemImage: "chart.bar", value: .trends) { stack { InsightsView() } }.accessibilityIdentifier("tab-trends")
            Tab("Family", systemImage: "person.2", value: .family) { stack { FamilyView() } }.accessibilityIdentifier("tab-family")
        }
        // iOS 26.0 can't hide an empty accessory without rebuilding every tab, so it relies on Today's timer row.
        if #available(iOS 26.1, *) {
            let timer = session.state?.entries.first { $0.isRunning }
            tabs.tabViewBottomAccessory(isEnabled: timer != nil) {
                if let timer { TimerAccessory(entry: timer, units: session.state?.baby.units ?? .us) }
            }
            // On its side a phone has little height, and a timer above the tabs takes a third of it.
            .tabBarMinimizeBehavior(verticalSizeClass == .compact ? .onScrollDown : .never)
        } else {
            tabs
        }
    }

    private func stack(@ViewBuilder content: () -> some View) -> some View {
        NavigationStack(root: content).toastHost().tint(Palette.accent).modifier(SidebarWatch(isShown: $showsSidebar))
    }
}

private struct SidebarWatch: ViewModifier {
    @Environment(\.tabBarPlacement) private var placement
    @Binding var isShown: Bool

    func body(content: Content) -> some View {
        content.onChange(of: placement, initial: true) { isShown = placement == .sidebar }
    }
}

/// The newest running timer. Opens its form, where Stop & save finishes it.
@available(iOS 26, *)
private struct TimerAccessory: View {
    /// The system fixes the height of the accessory.
    private static let maxScale: CGFloat = 1.25

    @Environment(AppModel.self) private var app
    @Environment(\.tabViewBottomAccessoryPlacement) private var placement
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    let entry: Entry
    let units: Units

    var body: some View {
        let name = summary(entry, units).title
        let elapsed = app.now - entry.start
        // Beside a minimized tab bar there is room for the words only while the phone is on its side.
        let isShort = placement == .inline && verticalSizeClass != .compact
        Button { app.edit(entry) } label: {
            HStack(spacing: Spacing.icon) {
                Glyph(.timer, maxScale: Self.maxScale)
                HStack(spacing: 0) {
                    if !isShort {
                        Text(name).lineLimit(1)
                        Text(" · ")
                    }
                    Text(Format.elapsed(elapsed)).fixedSize().layoutPriority(1)
                }
                Spacer(minLength: 0)
                Glyph(.square, size: 13, maxScale: Self.maxScale)
                if !isShort { Text("Finish").fixedSize() }
            }
            .type(.strong, maxScale: Self.maxScale)
            .foregroundStyle(Palette.accent)
            .padding(.horizontal, isShort ? Spacing.controls : Spacing.gutter)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(.rect)
        }
        .buttonStyle(.dimming)
        .accessibilityLabel("Finish \(name.lowercased()) timer")
        .accessibilityValue(Format.duration(elapsed))
        .accessibilityIdentifier("timer-accessory")
    }
}
