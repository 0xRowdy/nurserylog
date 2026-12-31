import XCTest

/// Audits the main screens with the demo family, which needs no server.
///
/// Two audit types are left out because their findings can't be told apart from intended behavior:
/// - `elementDetection` reports every label above a field. VoiceOver skips those because the field has the same name.
/// - `textClipped` predicts clipping at larger sizes, also at the largest one, and trips over rows that change their layout.
final class AccessibilityTests: NurseryLogTestCase {
    func testLightAppearance() throws {
        try auditMainScreens(for: [.contrast, .hitRegion, .sufficientElementDescription, .trait])
    }

    func testDarkAppearance() throws { try auditMainScreens(for: .contrast, "-nl-appearance", "dark") }

    func testLargestText() throws {
        try auditMainScreens(
            for: [.dynamicType, .hitRegion, .sufficientElementDescription, .trait],
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL")
    }

    private func auditMainScreens(for types: XCUIAccessibilityAuditType, _ arguments: String...) throws {
        // iOS 18 also objects to white titles on dark green and to rows that aren't buttons.
        guard #available(iOS 26, *) else { throw XCTSkip("The audits of iOS 18 are too unreliable.") }
        launch(arguments)
        app.find("welcome-connect")
        try audit("Welcome", for: types)
        app.tap("welcome-demo")
        app.find("quick-feed")
        try audit("Today", for: types)

        app.tap("quick-feed")
        app.find("entry-save")
        try audit("Feed form", for: types)
        app.tap("Cancel")
        app.waitUntilGone("entry-save")
        // The contrast audit measures the pale circles behind the picker's icons, not its dark labels.
        let pickerTypes = types.subtracting(.contrast)
        if !pickerTypes.isEmpty {
            app.tap("log-activity")
            app.find("pick-feed")
            try audit("Activity picker", for: pickerTypes)
            app.tap("Close")
            app.waitUntilGone("pick-feed")
        }

        app.open(.journal)
        app.find("entry-row")
        try audit("Journal", for: types)
        app.open(.trends)
        app.find("trends-metric")
        try audit("Trends", for: types)
        app.tap("insights-growth")
        app.find("Log growth")
        try audit("Growth", for: types)
        app.tap("insights-report")
        app.find("report-print")
        try audit("Report", for: types)
        app.open(.family)
        app.find("family-newborn")
        try audit("Family", for: types)
    }

    private func audit(_ screen: String, for types: XCUIAccessibilityAuditType) throws {
        try step(screen) {
            var isClean = true
            try app.performAccessibilityAudit(for: types) { issue in
                if !self.isAccepted(issue) { isClean = false }
                return true
            }
            // The system's glass settles a moment after a page appears, so a finding only counts when it is still there.
            if !isClean { try app.performAccessibilityAudit(for: types, isAccepted) }
        }
    }

    /// Accepted findings. Keep this list short, and say why each one is fine.
    private func isAccepted(_ issue: XCUIAccessibilityAuditIssue) -> Bool {
        guard let element = issue.element else { return false }
        // The system draws its bar buttons and date buttons.
        if ["Cancel", "Close"].contains(element.label) || issue.detailedDescription.contains("_UIDatePicker") { return true }
        switch issue.auditType {
        case .contrast:
            // The tab bar fades whatever scrolls behind it.
            let bar = app.tabBars.firstMatch
            return bar.exists && element.frame.maxY > bar.frame.minY - 60
        case .dynamicType:
            // The status line shares a bar with system buttons and the wordmark sits in the art, so both stop growing.
            return element.identifier == "status" || element.label == "NurseryLog"
        default:
            return false
        }
    }
}
