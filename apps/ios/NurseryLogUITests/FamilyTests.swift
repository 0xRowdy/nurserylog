import XCTest

final class FamilyTests: NurseryLogTestCase {
    func testFamilySettings() throws {
        try signIn(to: .empty)
        app.open(.family)

        try step("Another caregiver joins with the code on the invitation") {
            app.tap("family-invite")
            try server.join(code: app.pairingCode(), name: "Emery")
            app.closeSheet()
            app.find(containing: "Emery")
            XCTAssertEqual(try server.state().members.map(\.name), ["Sam", "Alex", "Emery"])
        }
        try step("The baby’s profile") {
            app.tap("family-profile")
            app.type("Robin", into: "field-baby")
            app.choose("Metric · ml, kg, °C", from: "Family units")
            app.tap("Save profile")
            app.waitUntilGone("Save profile")
            app.find("Robin")
            let baby = try server.state().baby
            XCTAssertEqual(baby.name, "Robin")
            XCTAssertEqual(baby.units, "metric")
        }
        try step("Newborn mode") {
            app.tap("family-newborn")
            app.tap("Turn on newborn mode")
            app.waitUntilGone("Turn on newborn mode")
            app.find("family-newborn", containing: "On")
            XCTAssertTrue(try server.state().newborn.enabled)
        }
        step("Alerts stay off until someone asks for them") {
            app.tap("family-notifications")
            XCTAssertEqual(app.find("alerts-switch").value as? String, "0")
            XCTAssertFalse(app.element("alerts-test").exists)
        }
    }
}
