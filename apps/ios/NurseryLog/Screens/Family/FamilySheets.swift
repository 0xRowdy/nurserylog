import NurseryLogCore
import SwiftUI

struct ProfileSheet: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.dismiss) private var dismiss
    private let saved: BabyDraft
    @State private var baby: BabyDraft
    @State private var request = FormRequest()

    init(_ baby: Baby) {
        saved = BabyDraft(baby)
        _baby = State(initialValue: saved)
    }

    var body: some View {
        SheetScaffold("Edit baby profile", closeTitle: "Cancel", isBusy: request.isBusy, hasChanges: baby != saved) {
            Group { BabyFields(baby: $baby) }.disabled(request.isBusy)
        } actions: {
            FormError(request)
            Button("Save profile", icon: .check) {
                request.run {
                    try await session.updateBaby(baby.baby)
                    dismiss()
                    app.show("Profile saved", feedback: .success)
                }
            }
            .buttonStyle(.primary)
            .disabled(request.isBusy)
        }
    }
}

struct NewbornSheet: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.dismiss) private var dismiss
    /// Runs before this sheet closes for Notification settings.
    let onNotifications: () -> Void
    @State private var request = FormRequest()

    var body: some View {
        SheetScaffold("Newborn mode", isBusy: request.isBusy) {
            if let newborn = session.state?.newborn {
                Group {
                    EmphasizedText(
                        "Everyone shares one countdown on Today. It counts ",
                        strong: "\(Format.duration(newborn.minutes * 60_000)) from the \(newborn.from.rawValue)",
                        " of the latest feed. You can change both choices each time you log a feed.")
                    Text("If you’re tracking feeds while your baby regains birth weight, ask your clinician about the interval and when to stop. Turn this mode off here when you’re ready. Weight entries won’t turn it off.")
                    if session.phase == .live {
                        Text("Enable notifications on each phone for alerts. Delivery can be delayed, so use a separate alarm for time-sensitive care.")
                    }
                }
                .foregroundStyle(Palette.muted)
                FormError(request)
                Button("Turn \(newborn.enabled ? "off" : "on") newborn mode") {
                    request.run {
                        try await session.setNewborn(!newborn.enabled)
                        dismiss()
                        app.show(newborn.enabled ? "Newborn mode is off" : "Newborn mode is on", feedback: .success)
                    }
                }
                .buttonStyle(.primary)
                if session.phase == .live {
                    Button("Notification settings") {
                        onNotifications()
                        dismiss()
                    }
                    .buttonStyle(.secondary)
                }
            }
        }
        .disabled(request.isBusy)
    }
}

struct RemoveSheet: View {
    @Environment(Session.self) private var session
    @Environment(\.dismiss) private var dismiss
    let member: Member
    @State private var request = FormRequest()

    var body: some View {
        SheetScaffold("Remove caregiver", closeTitle: "Cancel", isBusy: request.isBusy) {
            Text("Remove \(member.name) from every device and revoke their shortcut? Their past entries will stay in the log.")
                .foregroundStyle(Palette.muted)
            FormError(request)
            Button("Remove caregiver") {
                request.run {
                    try await session.revokeMember(member.id)
                    dismiss()
                }
            }
            .buttonStyle(.danger)
            .disabled(request.isBusy)
        }
    }
}

struct SignOutSheet: View {
    @Environment(Session.self) private var session
    @State private var request = FormRequest()

    var body: some View {
        SheetScaffold("Sign out", closeTitle: "Cancel", isBusy: request.isBusy) {
            Text("To reconnect, scan a QR code from another signed-in device or ask the owner for a new invitation. Owners can also recover access from the server.")
                .foregroundStyle(Palette.muted)
            FormError(request)
            Button("Sign out") { request.run { try await session.logout() } }
                .buttonStyle(.danger)
                .disabled(request.isBusy)
                .accessibilityIdentifier("signout-confirm")
        }
    }
}

struct BackupsSheet: View {
    @Environment(Session.self) private var session
    @State private var status: BackupStatus?
    @State private var isBackingUp = false
    @State private var request = FormRequest()

    var body: some View {
        SheetScaffold("Backups") {
            Text("Verified SQLite snapshots include all care records and photos so you can recover after a drive failure.")
                .foregroundStyle(Palette.muted)
            if let status { summary(status) }
            FormError(failure, attempt: request.failures)
            if status == nil && !failure.isEmpty { Button("Try again", icon: .refreshCw, action: load).buttonStyle(.secondary) }
            Button(isBackingUp ? "Backing up…" : "Back up now", action: backUp)
                .buttonStyle(.primary)
                .disabled(status == nil || request.isBusy)
            Text("Snapshots remove sign-in sessions, invitations, shortcut and Home Assistant tokens, and push keys. The database file is not encrypted — store copies on private, encrypted storage.")
                .type(.small).foregroundStyle(Palette.muted)
        }
        .task { load() }
    }

    private func summary(_ status: BackupStatus) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack(spacing: Spacing.icon) {
                Text(status.lastSuccessAt.map { "Last backup · " + Self.time($0) } ?? "No backup saved yet")
                    .type(.figtree(16, 650)).foregroundStyle(Palette.accent)
                    .frame(maxWidth: .infinity, alignment: .leading)
                IconButton("Refresh backup status", icon: .refreshCw, color: Palette.accent, action: load).disabled(request.isBusy)
            }
            Group {
                if status.lastSizeBytes != nil || status.snapshotCount > 0 {
                    let size = status.lastSizeBytes.map { $0.formatted(.byteCount(style: .memory)) + " · " } ?? ""
                    Text("\(size)\(status.snapshotCount) \(status.snapshotCount == 1 ? "daily copy" : "daily copies") kept")
                }
                Text(destination(status))
                Text(status.schedule.map { "Runs nightly at \($0) server time · keeps \(Format.plural(status.retentionDays, "day"))" }
                    ?? "Automatic nightly backups are off on this server.")
            }
            .type(.figtree(14.7)).foregroundStyle(Palette.muted)
        }
        .padding(.horizontal, 15)
        .padding(.vertical, 13)
        .background(Palette.soft, in: .rect(cornerRadius: Radius.button))
    }

    private func destination(_ status: BackupStatus) -> String {
        if !status.configured {
            "Saved on the same disk as the live journal. Mount a second disk or NAS with BACKUP_DIR for drive-failure recovery."
        } else if !status.destinationReady {
            "Configured backup folder is not mounted or writable."
        } else if status.separateDevice {
            "Saved to a separate disk or mount."
        } else {
            "Saved to BACKUP_DIR on the same disk as the live journal."
        }
    }

    private var failure: String {
        if !request.error.isEmpty { return request.error }
        guard let status, let error = status.lastError else { return "" }
        return error + (status.lastFailureAt.map { " (\(Self.time($0)))" } ?? "")
    }

    private static func time(_ ms: Milliseconds) -> String { Date(ms: ms).formatted(date: .abbreviated, time: .shortened) }

    private func load() {
        request.run { status = try await session.backupStatus() }
    }

    private func backUp() {
        request.run {
            isBackingUp = true
            defer { isBackingUp = false }
            do {
                status = try await session.runBackup()
            } catch {
                if let latest = try? await session.backupStatus() { status = latest }
                throw error
            }
        }
    }
}
