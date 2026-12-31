import XCTest

/// Every test loads its own family and starts the app like a new install, so it works alone and in any order.
@MainActor
class NurseryLogTestCase: XCTestCase {
    lazy var app = XCUIApplication()
    let server = FamilyServer()
    /// Animations only cost time. Set this in a test that is about them.
    var animates = false

    override func setUp() async throws { continueAfterFailure = false }

    func launch(_ arguments: [String] = []) {
        app.launchArguments = ["-nl-reset"] + still + arguments
        app.launch()
    }

    /// Starts the app again with everything it stored.
    func relaunch() {
        app.launchArguments = still
        app.launch()
    }

    private var still: [String] { animates ? [] : ["-nl-still"] }

    /// Loads a family and signs in as Sam, the owner, or as Alex.
    func signIn(to scenario: FamilyServer.Scenario, as role: FamilyServer.Role = \.owner, _ arguments: [String] = []) throws {
        let code = try server.load(scenario, codeFor: role)
        launch(arguments)
        app.connect()
        app.type(code, into: "field-code")
        app.tap("connect-submit")
        app.find("status", containing: "Synced")
    }

    /// A named group of steps, for tests that reuse one sign-in.
    @discardableResult
    func step<Result>(_ name: String, _ body: @MainActor () throws -> Result) rethrows -> Result {
        try XCTContext.runActivity(named: name) { _ in try body() }
    }
}
