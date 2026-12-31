import NurseryLogCore
import SwiftUI
import UserNotifications

/// The Notifications sheet. Changes apply at once.
struct NotificationsView: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @State private var testSent = false
    @State private var test = FormRequest()

    var body: some View {
        @Bindable var alerts = app.alerts
        SheetScaffold("Notifications", closeTitle: "Done") {
            Group {
                Text("Get alerts here even when the app is closed. This phone schedules them itself. Alerts omit names, notes and photos.")
                Text("While the app is closed, another caregiver’s update, or a reminder it moves, can arrive late. Use a separate alarm for time-sensitive care.")
            }
            .foregroundStyle(Palette.muted)
            ToggleRow("Alerts on this phone", isOn: isOn).accessibilityIdentifier("alerts-switch")
            if alerts.preferences.enabled {
                if alerts.permission == .denied {
                    ErrorBanner("Notifications are blocked. Allow them for NurseryLog in Settings.")
                    SettingsButton(url: UIApplication.openNotificationSettingsURLString)
                } else if !alerts.problem.isEmpty {
                    ErrorBanner(alerts.problem)
                    RetryButton {
                        await alerts.turnOn()
                        return alerts.problem
                    }
                    .buttonStyle(.secondary)
                }
                ToggleRow("Other caregivers’ updates", isOn: $alerts.preferences.updates)
                reminders($alerts.preferences)
                if alerts.isActive {
                    if testSent { Text(Self.sent).foregroundStyle(Palette.muted) }
                    FormError(test)
                    Button("Send a test notification", action: sendTest)
                        .buttonStyle(.secondary)
                        .disabled(test.isBusy)
                        .accessibilityIdentifier("alerts-test")
                }
            }
        }
    }

    private static let sent = "Test sent. Check notifications on this device."

    private func sendTest() {
        testSent = false
        test.run {
            try await app.alerts.sendTest()
            testSent = true
            AccessibilityNotification.Announcement(Self.sent).post()
        }
    }

    private var isNewborn: Bool { session.state?.newborn.enabled == true }

    private var isOn: Binding<Bool> {
        Binding {
            app.alerts.preferences.enabled
        } set: { on in
            testSent = false
            if on { Task { await app.alerts.turnOn() } } else { app.alerts.preferences.enabled = false }
        }
    }

    private func reminders(_ preferences: Binding<Preferences>) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Hairline()
            VStack(alignment: .leading, spacing: Spacing.controls) {
                Text(isNewborn ? "Newborn mode" : "Optional reminders").type(.figtree(16, 650)).accessibilityAddTraits(.isHeader)
                Text(isNewborn
                    ? "Every phone with notifications on gets the shared feed reminder. Your personal feed interval resumes when newborn mode is off."
                    : "Get one alert after the latest feed or diaper change. Each timer resets with the next entry of that kind.")
                    .type(.figtree(15.2, lineHeight: 1.5)).foregroundStyle(Palette.muted)
                if !isNewborn { interval("After a feed", preferences.feed) }
                interval("After a diaper", preferences.diaper)
                if !isNewborn && !preferences.wrappedValue.updates && preferences.wrappedValue.feed == 0 && preferences.wrappedValue.diaper == 0 {
                    Text("This phone won’t get alerts until you choose one or newborn mode is on.")
                }
                if !app.alerts.refreshesInBackground {
                    Text("This phone doesn’t check for changes in the background, so updates by other caregivers wait until you open the app. Background App Refresh may be off in Settings.")
                        .type(.small).foregroundStyle(Palette.muted)
                }
            }
            .padding(.vertical, 15)
            Hairline()
        }
    }

    private func interval(_ title: String, _ minutes: Binding<Int>) -> some View {
        SelectRow(title, options: reminderMinutes.map { ($0, Format.reminderInterval($0)) }, selection: minutes)
    }
}

/// Opens this app's page in the Settings app.
struct SettingsButton: View {
    @Environment(\.openURL) private var openURL
    var url = UIApplication.openSettingsURLString

    var body: some View {
        Button("Open Settings") { openURL(URL(string: url)!) }.buttonStyle(.secondary)
    }
}
