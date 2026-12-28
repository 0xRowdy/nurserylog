import NurseryLogCore
import SwiftUI

/// The scrolling page behind every tab: title, status, banners, gutters and pull to refresh.
/// `subtitle` sits right under the title, above the banners.
/// `logsActivity` adds the + button, for Today and Journal.
struct Screen<Content: View>: View {
    @Environment(Session.self) private var session
    @Environment(AppModel.self) private var app
    @Environment(\.isNarrow) private var isNarrow
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    private let title: String
    private let subtitle: String?
    private let logsActivity: Bool
    private let content: Content

    init(_ title: String, subtitle: String? = nil, logsActivity: Bool = false, @ViewBuilder content: () -> Content) {
        self.title = title
        self.subtitle = subtitle
        self.logsActivity = logsActivity
        self.content = content()
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if isWide { Text(title).type(.headline).accessibilityAddTraits(.isHeader).padding(.bottom, subtitle == nil ? 16 : 5) }
                if let subtitle {
                    Text(subtitle).type(.figtree(15, 500)).foregroundStyle(Palette.muted).padding(.bottom, 18)
                }
                if session.storageIssue != nil { StorageBanner().padding(.bottom, 14) }
                banner
                content
            }
            .type(.body)
            .padding(.horizontal, isNarrow ? 12 : Spacing.gutter)
            .padding(.top, isWide || subtitle == nil ? 6 : 0)
            .padding(.bottom, Spacing.section)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .background(Palette.bg)
        .fadesBehindTabBar()
        .refreshable { await session.refresh() }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(isWide ? .inline : .automatic)
        .toolbar(removing: isWide ? .title : nil)
        .toolbar {
            if #available(iOS 26, *) {
                ToolbarItem(placement: .topBarTrailing) { ConnectionStatus() }.sharedBackgroundVisibility(.hidden)
            } else {
                ToolbarItem(placement: .topBarTrailing) { ConnectionStatus() }
            }
            if logsActivity {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Log activity", systemImage: "plus") { app.openPicker() }.accessibilityIdentifier("log-activity")
                }
            }
        }
    }

    /// On an iPad the system's title would stay at the edge of the screen, away from the column it belongs to.
    private var isWide: Bool { horizontalSizeClass == .regular && verticalSizeClass == .regular }

    @ViewBuilder private var banner: some View {
        if session.phase == .demo {
            DemoBanner { Task { try? await session.logout() } }.padding(.bottom, 14)
        } else if session.isPaused {
            SyncBanner {
                Task {
                    await session.refresh()
                    // Nothing on screen changes when it fails again.
                    if session.isPaused { AccessibilityNotification.Announcement(SyncBanner.message).post() }
                }
            }
            .padding(.bottom, 14)
        }
    }
}

extension View {
    /// Without this, rows stay readable through the glass of the tab bar and of the timer above it.
    func fadesBehindTabBar() -> some View { modifier(BottomEdge()) }
}

/// The system's soft edge leaves the gap between the tab bar and a running timer clear, so the page's own color covers that.
/// Its hard edge would hide the rows too, but it swallows taps just above the bar.
private struct BottomEdge: ViewModifier {
    @Environment(Session.self) private var session

    func body(content: Content) -> some View {
        if #available(iOS 26, *) {
            content
                .scrollEdgeEffectStyle(.soft, for: .bottom)
                .overlay(alignment: .bottom) {
                    if session.state?.entries.contains(where: { $0.isRunning }) == true { cover }
                }
        } else {
            content
        }
    }

    private var cover: some View {
        LinearGradient(colors: [Palette.bg.opacity(0), Palette.bg], startPoint: .top, endPoint: .bottom)
            .frame(height: Spacing.controls)
            // Reaches down behind the bars.
            .background(alignment: .top) { Palette.bg.frame(height: 200).offset(y: Spacing.controls) }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

extension Session {
    var isPaused: Bool { phase == .live && (!connected || !error.isEmpty) }
}

private struct ConnectionStatus: View {
    @Environment(Session.self) private var session
    @Environment(\.isNarrow) private var isNarrow

    var body: some View {
        HStack(spacing: 3) {
            if session.phase == .live && !isNarrow { Glyph(session.connected ? .check : .cloudOff, size: 15, maxScale: 1.25) }
            Text(session.phase == .demo ? "Demo" : session.connected ? "Synced" : "Reconnecting")
                .type(.figtree(13.1, 600), maxScale: 1.25)
        }
        .foregroundStyle(Palette.accent)
        .fixedSize()
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("status")
    }
}
