import SwiftUI

struct DemoBanner: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let exit: () -> Void

    var body: some View {
        let row = BannerRow {
            Text("Demo family · Changes are temporary")
                .type(.figtree(13.3, 600))
                .frame(maxWidth: .infinity, alignment: .leading)
            BannerButton("Exit demo", size: 13.3, action: exit).accessibilityIdentifier("demo-exit")
        }
        // The button's height is padding enough for one line, not for text that wraps.
        ViewThatFits(in: .horizontal) {
            row.padding(.vertical, typeSize.isAccessibilitySize ? 12 : 3)
            row.padding(.vertical, 12)
        }
        .foregroundStyle(Palette.diaper)
        .padding(.horizontal, 11)
        .background(Palette.diaperBg, in: .rect(cornerRadius: Radius.photo))
    }
}

/// Shown while live updates are paused.
struct SyncBanner: View {
    static let message = "Updates paused. Your log may be out of date."

    let retry: () -> Void

    var body: some View {
        BannerRow {
            HStack(spacing: Spacing.icon) {
                Glyph(.cloudOff)
                Text(Self.message)
                    .type(.figtree(14.4, 600))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("sync-error")
            }
            BannerButton("Retry", size: 14.9, icon: .refreshCw, action: retry)
                .foregroundStyle(Palette.accent)
                .accessibilityIdentifier("sync-retry")
        }
        .errorSurface()
    }
}

struct ErrorBanner: View {
    private let message: String

    init(_ message: String) { self.message = message }

    var body: some View {
        Text(message)
            .type(.figtree(16, 600))
            .frame(maxWidth: .infinity, alignment: .leading)
            .errorSurface()
            .accessibilityIdentifier("form-error")
            .onChange(of: message, initial: true) { AccessibilityNotification.Announcement(message).post() }
    }
}

/// Moves the button under the message at accessibility text sizes.
private struct BannerRow<Content: View>: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @ViewBuilder let content: Content

    var body: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: Spacing.icon))
        layout { content }
    }
}

private struct BannerButton: View {
    private let title: String
    private let size: CGFloat
    private let icon: Icon?
    private let action: () -> Void

    init(_ title: String, size: CGFloat, icon: Icon? = nil, action: @escaping () -> Void) {
        self.title = title
        self.size = size
        self.icon = icon
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: Spacing.icon) {
                if let icon { Glyph(icon, size: 15) }
                Text(title).type(.figtree(size, 750, lineHeight: 1.25)).underline()
            }
            .fixedSize()
            .frame(minWidth: 44, minHeight: 44)
            .contentShape(.rect)
        }
        .buttonStyle(.dimming)
    }
}

private extension View {
    func errorSurface() -> some View {
        foregroundStyle(Palette.danger)
            .padding(.horizontal, 15)
            .padding(.vertical, 12)
            .background(Palette.paper.mix(with: Palette.danger, by: 0.08, in: .device), in: .rect(cornerRadius: Radius.photo))
    }
}

/// `feedback` is the haptic that plays when the toast appears.
struct Toast: Equatable, Identifiable {
    let id = UUID()
    let message: String
    var feedback: SensoryFeedback?

    var duration: Duration { .milliseconds(message.count > 50 ? 6000 : 2700) }
}

struct ToastView: View {
    let message: String

    var body: some View {
        IconLabel(message, icon: .check, size: 17)
            .type(.figtree(16, 650))
            .foregroundStyle(Palette.paper)
            .padding(.horizontal, 22)
            .padding(.vertical, 13)
            .background(Palette.ink, in: .rect(cornerRadius: 32))
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("toast")
    }
}

#Preview("Banners", traits: .themes) {
    VStack(spacing: Spacing.stack) {
        DemoBanner {}
        SyncBanner {}
        ErrorBanner("Enter the amount of milk.")
        ToastView(message: "Entry saved")
    }
}
