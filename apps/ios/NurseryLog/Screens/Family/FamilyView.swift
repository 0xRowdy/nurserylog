import NurseryLogCore
import SwiftUI

struct FamilyView: View {
    private enum Sheet: Identifiable {
        case newborn, invite, link, backups, signOut
        case profile(Baby)
        case remove(Member)

        var id: String {
            switch self {
            case .newborn: "newborn"
            case .invite: "invite"
            case .link: "link"
            case .backups: "backups"
            case .signOut: "signOut"
            case .profile: "profile"
            case let .remove(member): member.id
            }
        }
    }

    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @AppStorage(Appearance.key) private var appearance = Appearance.system
    @State private var sheet: Sheet?
    @State private var opensNotifications = false

    private var isDemo: Bool { session.phase == .demo }

    var body: some View {
        Screen("Family") {
            if let state = session.state {
                VStack(alignment: .leading, spacing: 0) {
                    profile(state)
                    caregivers(state)
                    tools(state)
                    look
                    privacy
                }
                .frame(maxWidth: 720, alignment: .leading)
            }
        }
        .sheet(item: $sheet) {
            // Two sheets can't change places at once, so Notifications waits until Newborn mode has closed.
            if opensNotifications && session.phase == .live && app.tab == .family { app.openNotifications() }
            opensNotifications = false
        } content: { sheet in
            switch sheet {
            case let .profile(baby): ProfileSheet(baby)
            case .newborn: NewbornSheet { opensNotifications = true }
            case .invite: PairingSheet(device: false)
            case .link: PairingSheet(device: true)
            case .backups: BackupsSheet()
            case let .remove(member): RemoveSheet(member: member)
            case .signOut: SignOutSheet()
            }
        }
        // An alert opens Today, which a sheet would hide. The profile stays, because closing it would lose changes.
        .onChange(of: app.tab) {
            if case .profile = sheet { return }
            sheet = nil
        }
    }

    private func profile(_ state: JournalState) -> some View {
        FamilySection {
            PersonRow {
                SymbolBadge(size: 44) { Glyph(.baby, size: 24) }
            } details: {
                Text(state.baby.name).type(.title).accessibilityAddTraits(.isHeader)
                Text("\(Format.age(state.baby.birthDate, now: app.minute, .current)) · \(state.baby.units == .us ? "US" : "Metric") units")
                    .type(.figtree(14.7)).foregroundStyle(Palette.muted)
            } action: {
                if state.me.owner {
                    IconButton("Edit baby profile", icon: .pencil) { sheet = .profile(state.baby) }.accessibilityIdentifier("family-profile")
                }
            }
        }
    }

    private func caregivers(_ state: JournalState) -> some View {
        FamilySection("Caregivers") {
            ForEach(state.members.filter { !$0.revoked }) { member in
                PersonRow {
                    Avatar(member.name)
                } details: {
                    Text(member.name + (member.id == state.me.id ? " (you)" : "")).type(.strong)
                    Text(member.owner ? "Owner" : "Caregiver").type(.figtree(14.7)).foregroundStyle(Palette.muted)
                } action: {
                    if state.me.owner && !member.owner && !isDemo {
                        Button("Remove") { sheet = .remove(member) }
                            .buttonStyle(.dangerText)
                            .accessibilityLabel("Remove \(member.name)")
                    }
                }
            }
            if isDemo {
                Text("Invites and device pairing are available in your private family log.")
            } else {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 9) { pairingButtons(state) }
                    VStack(spacing: 9) { pairingButtons(state) }
                }
                .padding(.top, Spacing.gutter)
            }
        }
    }

    @ViewBuilder private func pairingButtons(_ state: JournalState) -> some View {
        if state.me.owner {
            Button("Invite caregiver", icon: .userPlus) { sheet = .invite }.buttonStyle(.primary).accessibilityIdentifier("family-invite")
        }
        Button("Link my device", icon: .link2) { sheet = .link }.buttonStyle(.secondary).accessibilityIdentifier("family-link")
    }

    private func tools(_ state: JournalState) -> some View {
        FamilySection("Tools") {
            Button { sheet = .newborn } label: {
                MenuRow("Newborn mode", icon: .alarmClock, value: state.newborn.enabled ? "On" : "Off")
            }
            .accessibilityIdentifier("family-newborn")
            if !isDemo {
                Button(action: app.openNotifications) { MenuRow("Notifications", icon: .bell) }
                    .accessibilityIdentifier("family-notifications")
                if state.me.owner {
                    Button { sheet = .backups } label: { MenuRow("Backups", icon: .hardDrive) }
                        .accessibilityIdentifier("family-backups")
                }
            }
            Button(action: app.showReport) { MenuRow("Pediatrician report", icon: .fileText) }
            if let address = session.address {
                Link(destination: address.url) {
                    MenuRow(
                        "More on the web", icon: .externalLink,
                        detail: state.me.owner
                            ? "Import from another app, Home Assistant, Siri & Apple Watch, backup downloads and the app tour. Your browser signs in separately."
                            : "Import from another app, Siri & Apple Watch and the app tour. Your browser signs in separately.")
                }
                .accessibilityIdentifier("family-web")
            }
        }
        .buttonStyle(.dimming)
    }

    private var look: some View {
        FamilySection("Appearance") {
            Choices("Appearance", options: Appearance.allCases.map { ($0, $0.label) }, selection: $appearance, showsTitle: false)
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("family-appearance")
        }
    }

    private var privacy: some View {
        FamilySection("Privacy", icon: .shieldCheck) {
            Text(isDemo
                ? "This demo lives only in this app. Leaving it clears all changes."
                : "Your server stores the shared log and photos. Connected caregivers can view, edit, delete and print records. Only the owner can edit the baby profile or invite and remove other caregivers.")
                .type(.figtree(16, lineHeight: 1.5))
                .foregroundStyle(Palette.muted)
            NavigationLink { LicensesView() } label: { MenuRow("Open-source licenses", icon: .bookOpen) }
                .buttonStyle(.dimming)
                .padding(.top, Spacing.icon)
            Button(isDemo ? "Exit demo" : "Sign out of this device", icon: .logOut) {
                if isDemo { Task { try? await session.logout() } } else { sheet = .signOut }
            }
            .buttonStyle(.dangerText)
            .accessibilityIdentifier("family-signout")
        }
    }
}

private struct FamilySection<Content: View>: View {
    private let title: String?
    private let icon: Icon?
    private let content: Content

    init(_ title: String? = nil, icon: Icon? = nil, @ViewBuilder content: () -> Content) {
        self.title = title
        self.icon = icon
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let title {
                HStack(spacing: 9) {
                    if let icon { Glyph(icon, size: 21) }
                    Text(title).type(.title).accessibilityAddTraits(.isHeader)
                }
                .padding(.bottom, Spacing.controls)
            }
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 20)
        Hairline()
    }
}

/// A badge, a name and a button on one line. The name moves below when it doesn't fit.
private struct PersonRow<Badge: View, Details: View, Action: View>: View {
    @ViewBuilder let badge: Badge
    @ViewBuilder let details: Details
    @ViewBuilder let action: Action

    var body: some View {
        let text = VStack(alignment: .leading, spacing: 3) { details }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 14) {
                badge
                text
                action
            }
            VStack(alignment: .leading, spacing: Spacing.icon) {
                HStack {
                    badge
                    Spacer()
                    action
                }
                text
            }
        }
        .padding(.vertical, 10)
    }
}

private struct MenuRow: View {
    private let title: String
    private let icon: Icon
    private let value: String?
    private let detail: String?

    init(_ title: String, icon: Icon, value: String? = nil, detail: String? = nil) {
        self.title = title
        self.icon = icon
        self.value = value
        self.detail = detail
    }

    var body: some View {
        HStack(spacing: Spacing.controls) {
            Glyph(icon)
            VStack(alignment: .leading, spacing: 3) {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: Spacing.controls) { heading }
                    VStack(alignment: .leading, spacing: 3) { heading }
                }
                if let detail { Text(detail).type(.small).foregroundStyle(Palette.muted) }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            Glyph(.chevronRight, size: 17).foregroundStyle(Palette.muted)
        }
        // A link would tint its label.
        .foregroundStyle(Palette.ink)
        .padding(.vertical, detail == nil ? Spacing.icon : Spacing.controls)
        .frame(minHeight: 52)
        .contentShape(.rect)
    }

    @ViewBuilder private var heading: some View {
        Text(title).type(.figtree(16, 630))
        if let value { Text(value).type(.small).foregroundStyle(Palette.muted) }
    }
}
