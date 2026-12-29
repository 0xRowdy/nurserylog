import XCTest

final class ConnectTests: NurseryLogTestCase {
    func testSettingUpAFamilyByAddressAndCode() throws {
        let code = try server.load(.new, codeFor: \.setup)
        launch()

        step("An address without a server") {
            app.openAddressPage()
            app.type("http://127.0.0.1:9199", into: "field-address")
            app.tap("connect-continue")
            app.find("form-error", containing: "Can’t reach your family server")
            app.enterAddress()
        }
        step("A wrong code keeps what was typed") {
            app.type("AAAA-BBBB-CCCC-DDDD", into: "field-code")
            app.type("Avery", into: "field-name")
            app.type("Robin\n", into: "field-baby")
            app.tap("field-birth")
            app.tap("connect-submit")
            app.find("form-error", containing: "This code is incorrect, expired, or already used.")
        }
        step("The right code opens the journal") {
            app.type(code + "\n", into: "field-code")
            app.tap("connect-submit")
            app.find("Robin’s day")
        }
        try step("The server knows the family") {
            app.open(.family)
            app.tap("family-link")
            try server.adopt(deviceCode: app.pairingCode())
            let state = try server.state()
            let today = Date.now.formatted(Date.ISO8601FormatStyle(timeZone: .current).year().month().day())
            XCTAssertEqual(state.baby, .init(name: "Robin", birthDate: today, units: "us"))
            XCTAssertEqual(state.me.name, "Avery")
            XCTAssertTrue(state.me.owner)
        }
    }

    /// The app once waited at launch until iOS had answered about notifications, which can take long on a busy phone.
    func testTheJournalOpensWhileNotificationsDontAnswer() throws {
        try signIn(to: .empty, ["-nl-notifications-stuck"])
    }

    func testJoiningLastsUntilSigningOutAndSpendsTheCode() throws {
        let code = try server.load(.empty, codeFor: \.caregiver)
        launch()
        app.connect()
        app.type(code, into: "field-code")
        app.type("Casey\n", into: "field-name")
        app.tap("connect-submit")
        app.find("status", containing: "Synced")
        XCTAssertEqual(try server.state().members.map(\.name), ["Sam", "Alex", "Casey"])

        try server.setOffline(true)
        relaunch()
        app.find("boot-retry")
        try server.setOffline(false)
        app.tap("boot-retry")
        app.find("status", containing: "Synced")

        app.open(.family)
        app.tap("family-signout")
        app.tap("signout-confirm")
        app.find("welcome-connect")

        relaunch()
        app.connect()
        app.type(code + "\n", into: "field-code")
        app.tap("connect-submit")
        app.find("form-error", containing: "This code is incorrect, expired, or already used.")
    }

    func testRemovalByTheOwnerClearsALinkedPhone() throws {
        try signIn(to: .family, as: \.partner)
        XCTAssertEqual(try server.state().members.map(\.name), ["Sam", "Alex"], "Linking a device adds no caregiver")
        app.open(.journal)
        app.find("entry-row")

        try server.removeCaregiver("Alex")
        app.find("welcome-connect")
        XCTAssertFalse(app.element("entry-row").exists)

        relaunch()
        app.find("welcome-connect")
    }

    func testDemoFamilyForgetsChangesWhenItCloses() {
        launch()
        app.tap("welcome-demo")
        app.find("status", containing: "Demo")
        app.tap("quick-diaper")
        app.tap("choice-dry")
        app.save()
        app.find("last-diaper", containing: "Dry")
        for tab in [XCUIApplication.Tab.journal, .trends, .family] {
            app.open(tab)
            app.find("demo-exit")
        }

        app.tap("demo-exit")
        app.tap("welcome-demo")
        app.find("last-diaper", containing: "Wet")
    }
}
