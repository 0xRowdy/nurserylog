import SwiftUI

/// A sheet with a title, a closing button and optional actions pinned above the keyboard.
/// It is as tall as its content, like the web app's dialog, so that a short form stays within reach of a thumb.
/// Where pinned actions would leave no room for the content, they scroll with it.
struct SheetScaffold<Content: View, Actions: View>: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.isNarrow) private var isNarrow
    /// About two lines of a form.
    @ScaledMetric private var leastRoom = 130
    @State private var confirmsDiscard = false
    @State private var hasBottomInset = true
    @State private var showsKeyboard = false
    /// Lasts until the keyboard has gone, because a sheet that shrinks together with it throws the pinned actions around.
    @State private var makesRoomForKeyboard = false
    @State private var pinsActions = true
    @State private var height: CGFloat?
    @State private var actionsHeight: CGFloat = 0
    @State private var noticeHeight: CGFloat = 0
    @State private var titleHeight: CGFloat = 0
    @State private var contentHeight: CGFloat = 0
    @State private var barHeight: CGFloat = 0
    @State private var detent = PresentationDetent.large
    @State private var detents: Set<PresentationDetent> = [.large]
    private let title: String
    private let closeTitle: String
    private let isBusy: Bool
    private let hasChanges: Bool
    private let leavePrompt: LeavePrompt
    private let notice: String?
    private let content: Content
    private let actions: Actions

    /// `isBusy` blocks closing while a request is running. `hasChanges` asks `leavePrompt` before closing loses them.
    /// `notice` explains why the actions changed. It moves to the top when they scroll with the content.
    init(
        _ title: String, closeTitle: String = "Close", isBusy: Bool = false, hasChanges: Bool = false, leavePrompt: LeavePrompt = .unsaved,
        notice: String? = nil,
        @ViewBuilder content: () -> Content, @ViewBuilder actions: () -> Actions = { EmptyView() }
    ) {
        self.title = title
        self.closeTitle = closeTitle
        self.isBusy = isBusy
        self.hasChanges = hasChanges
        self.leavePrompt = leavePrompt
        self.notice = notice
        self.content = content()
        self.actions = actions()
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.stack) {
                    if !pinsActions { noticeBanner }
                    content
                    if hasActions && !pinsActions { actionStack }
                }
                .type(.body)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 20)
                .padding(.vertical, Spacing.controls)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { contentHeight = $0 }
            }
            .scrollDismissesKeyboard(.interactively)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if showsBar { bar.onGeometryChange(for: CGFloat.self) { $0.size.height } action: { barHeight = $0 } }
            }
            .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.top } action: { titleHeight = $0 }
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
            .onChange(of: room) {
                // The step between the two limits keeps a bar that changes its height by moving from moving back.
                if let room { pinsActions = room >= leastRoom + (pinsActions ? 0 : 44) }
            }
            .background(Palette.paper)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(closeTitle) {
                        if hasChanges { confirmsDiscard = true } else { dismiss() }
                    }
                    .disabled(isBusy)
                }
            }
        }
        .leavePrompt(leavePrompt, isPresented: $confirmsDiscard) { dismiss() }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            showsKeyboard = true
            makesRoomForKeyboard = true
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in showsKeyboard = false }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidHideNotification)) { _ in makesRoomForKeyboard = false }
        .onGeometryChange(for: Bool.self) { $0.safeAreaInsets.bottom > 0 } action: { hasBottomInset = $0 }
        .foregroundStyle(Palette.ink)
        .presentationBackground(Palette.paper)
        .presentationDetents(detents, selection: $detent)
        .presentationDragIndicator(.hidden)
        .onChange(of: fittingDetent) { old, new in
            guard let new else { return }
            detent = new
            // The sheet glides to another height only while the old one is still offered.
            if old == nil { detents = [new] } else { detents.insert(new) }
        }
        .task(id: detent) {
            try? await Task.sleep(for: .milliseconds(500))
            if !Task.isCancelled { detents = [detent] }
        }
        .interactiveDismissDisabled(isBusy || hasChanges)
    }

    private var hasActions: Bool { Actions.self != EmptyView.self }
    private var showsBar: Bool { hasActions && (pinsActions || showsKeyboard) }

    /// Nil until everything is laid out.
    private var fittingDetent: PresentationDetent? {
        guard titleHeight > 0, contentHeight > 0, barHeight > 0 || !showsBar else { return nil }
        return makesRoomForKeyboard ? .large : .height(titleHeight + contentHeight + (showsBar ? barHeight : 0))
    }

    private var doneTakesRow: Bool { isNarrow || typeSize.isAccessibilitySize }

    /// What pinned actions leave for the content.
    private var room: CGFloat? {
        height.map { $0 - actionsHeight - (notice == nil ? 0 : noticeHeight + 10) - 2 * Spacing.controls - (showsKeyboard && doneTakesRow ? 44 : 0) }
    }

    private var bar: some View {
        VStack(alignment: .trailing, spacing: 0) {
            HStack(alignment: .bottom, spacing: Spacing.stack) {
                if pinsActions {
                    VStack(spacing: 10) {
                        noticeBanner
                        actionStack
                    }
                }
                if showsKeyboard && pinsActions && !doneTakesRow { done.frame(minHeight: 49) }
            }
            if showsKeyboard && (!pinsActions || doneTakesRow) { done }
        }
        .type(.body)
        .frame(maxWidth: .infinity, alignment: .trailing)
        .padding(.horizontal, 20)
        .padding(.top, pinsActions ? Spacing.controls : 0)
        .padding(.bottom, !pinsActions ? 0 : hasBottomInset ? Spacing.controls : 20)
        .background(Palette.paper)
    }

    @ViewBuilder private var noticeBanner: some View {
        if let notice {
            ErrorBanner(notice).onGeometryChange(for: CGFloat.self) { $0.size.height } action: { noticeHeight = $0 }
        }
    }

    private var actionStack: some View {
        VStack(spacing: 10) { actions }
            .environment(\.actionHeight, 49)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { actionsHeight = $0 }
    }

    /// Number pads have no return key. A keyboard toolbar can cover the actions on iOS 26 and later.
    private var done: some View { Button("Done", action: dismissKeyboard).buttonStyle(.text) }
}

/// The question before a form closes with changes in it.
struct LeavePrompt {
    let title, message, leave, stay: String

    static let unsaved = Self(
        title: "Discard changes?", message: "What you entered here hasn’t been saved.", leave: "Discard", stay: "Keep editing")
    /// For a form that can't be saved any more.
    static let unsavable = Self(
        title: "Leave without saving?", message: "Your edits here can’t be saved. Copy anything you want to keep before leaving.",
        leave: "Leave", stay: "Stay")
    static let reopening = Self(
        title: "Reopen without saving?", message: "Your edits here can’t be saved. Copy anything you want to keep before reopening.",
        leave: "Reopen", stay: "Stay")
}

extension View {
    func leavePrompt(_ prompt: LeavePrompt, isPresented: Binding<Bool>, leave: @escaping () -> Void) -> some View {
        alert(prompt.title, isPresented: isPresented) {
            Button(prompt.leave, role: .destructive, action: leave)
            Button(prompt.stay, role: .cancel) {}
        } message: {
            Text(prompt.message)
        }
    }
}

@MainActor func dismissKeyboard() {
    UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
}

#Preview("Sheet") {
    SheetScaffold("Log feed", closeTitle: "Cancel") {
        Text("Content").type(.body)
    } actions: {
        Button("Save feed", icon: .check) {}.buttonStyle(.primary)
    }
}
