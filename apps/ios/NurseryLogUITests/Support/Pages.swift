import XCTest

/// `name` is an identifier from "Identifiers for tests" in apps/SPEC.md, or the exact label of a control without one.
extension XCUIApplication {
    enum Tab: String { case today, journal, trends, family }

    func element(_ name: String, containing text: String = "") -> XCUIElement {
        var predicate = NSPredicate(format: "identifier == %@ OR label == %@", name, name)
        if !text.isEmpty {
            let contains = NSPredicate(format: "label CONTAINS %@ OR value CONTAINS %@", text, text)
            predicate = NSCompoundPredicate(andPredicateWithSubpredicates: [predicate, contains])
        }
        return descendants(matching: .any).matching(predicate).firstMatch
    }

    /// Waits until the element is there. With `text`, its label or value has to contain it.
    @discardableResult
    func find(_ name: String, containing text: String = "", file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        let element = element(name, containing: text)
        if !wait(until: { element.exists }) {
            let found = self.element(name)
            let actual = found.exists ? "“\(found.label)” with value “\(found.value ?? "")”" : "nothing"
            XCTFail("Expected \(name) \(text.isEmpty ? "" : "containing “\(text)” ")but found \(actual)", file: file, line: line)
        }
        return element
    }

    /// Waits for any element whose label contains the text.
    func find(containing text: String, file: StaticString = #filePath, line: UInt = #line) {
        let element = descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        XCTAssertTrue(wait(until: { element.exists }), "Nothing says “\(text)”", file: file, line: line)
    }

    func waitUntilGone(_ name: String, file: StaticString = #filePath, line: UInt = #line) {
        let element = element(name)
        XCTAssertTrue(wait(until: { !element.exists }), "\(name) is still there", file: file, line: line)
    }

    func tap(_ name: String, file: StaticString = #filePath, line: UInt = #line) {
        find(name, file: file, line: line).tap()
    }

    /// Taps until `next` shows. A tap on a sheet that is still moving can miss, and its frames already say where it will end up.
    func tap(_ name: String, toShow next: String, file: StaticString = #filePath, line: UInt = #line) {
        let control = find(name, file: file, line: line), shown = element(next)
        let shows = wait {
            if control.exists { control.tap() }
            return shown.waitForExistence(timeout: 1)
        }
        XCTAssertTrue(shows, "\(name) didn’t show \(next)", file: file, line: line)
    }

    /// Replaces what the field holds.
    func type(_ text: String, into name: String, file: StaticString = #filePath, line: UInt = #line) {
        let field = find(name, file: file, line: line)
        let isFocused = NSPredicate(format: "hasKeyboardFocus == true")
        // A tap on a sheet that is still moving can miss.
        let focuses = wait {
            field.tap()
            return isFocused.evaluate(with: field)
        }
        XCTAssertTrue(focuses, "\(name) didn’t get the keyboard", file: file, line: line)
        let old = field.value as? String ?? ""
        if !old.isEmpty && old != field.placeholderValue {
            // Puts the cursor behind the last character.
            field.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.8)).tap()
            field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: old.count))
        }
        field.typeText(text)
    }

    /// Picks an option from a menu.
    func choose(_ option: String, from menu: String, file: StaticString = #filePath, line: UInt = #line) {
        tap(menu, file: file, line: line)
        let choice = buttons[option].firstMatch
        // A long menu makes its options as it scrolls.
        for _ in 0..<4 where !wait(upTo: 1, until: { choice.exists }) { collectionViews.firstMatch.swipeUp() }
        choice.tap()
        find(menu, containing: option, file: file, line: line)
    }

    /// Picks a day of this or the previous month in the open calendar.
    func pickDay(_ day: Date, file: StaticString = #filePath, line: UInt = #line) {
        func button(_ day: Date) -> XCUIElement {
            let label = day.formatted(.dateTime.weekday(.wide).month(.wide).day())
            return buttons.matching(NSPredicate(format: "label ENDSWITH %@", label)).firstMatch
        }
        XCTAssertTrue(wait { button(.now).exists }, "No calendar is open", file: file, line: line)
        if !Calendar.current.isDate(day, equalTo: .now, toGranularity: .month) {
            tap("Previous Month", file: file, line: line)
            // A tap is lost while the months slide.
            XCTAssertTrue(wait { !button(.now).exists }, "The calendar didn’t turn", file: file, line: line)
        }
        button(day).tap()
    }

    /// Scrolls the page by a few points.
    func nudgeUp() {
        let start = coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6))
        // The first ten points only start the drag.
        let end = start.withOffset(CGVector(dx: 0, dy: -18))
        start.press(forDuration: 0.05, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.1)
    }

    /// iOS 18 doesn't expose the identifiers of tabs, so their titles also match.
    func open(_ tab: Tab, file: StaticString = #filePath, line: UInt = #line) {
        let predicate = NSPredicate(format: "identifier == %@ OR label == %@", "tab-" + tab.rawValue, tab.rawValue.capitalized)
        let button = buttons.matching(predicate).firstMatch
        // The keyboard can cover the tabs. A tap would then do nothing.
        XCTAssertTrue(wait { button.isHittable }, "Something covers the \(tab) tab", file: file, line: line)
        button.tap()
    }

    /// From Welcome to the form that asks for the code.
    func connect() {
        openAddressPage()
        enterAddress()
    }

    func openAddressPage() {
        leavePage(by: "welcome-connect")
        leavePage(by: "connect-manual")
    }

    func enterAddress() {
        type(FamilyServer.address, into: "field-address")
        leavePage(by: "connect-continue")
    }

    /// Waits until the page is gone, because XCTest can hang for a minute when it touches one that is still sliding.
    private func leavePage(by name: String) {
        tap(name)
        waitUntilGone(name)
    }

    /// Turns alerts on in Family. The system asks for permission only once per install.
    func turnOnAlerts() {
        open(.family)
        tap("family-notifications")
        tap("alerts-switch")
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"]
        // The system ignores a tap on a question that has only just appeared.
        let isOn = wait {
            if allow.exists { allow.tap() }
            return element("alerts-test").exists
        }
        XCTAssertTrue(isOn, "Alerts didn’t turn on")
        tap("Done")
        waitUntilGone("alerts-test")
    }

    /// The code on the open invitation.
    func pairingCode() -> String {
        tap("Can’t scan? Use a code or link")
        return find("pairing-code").value as? String ?? ""
    }

    /// A tap misses while the sheet is still growing with its content, so this tries again like a person would.
    func closeSheet(file: StaticString = #filePath, line: UInt = #line) {
        let close = find("Close", file: file, line: line)
        for _ in 1...3 {
            close.tap()
            if close.waitForNonExistence(timeout: 2) { return }
        }
        XCTFail("The sheet didn’t close", file: file, line: line)
    }

    /// Saves the open entry form, which closes once the server has answered.
    func save(file: StaticString = #filePath, line: UInt = #line) {
        tap("entry-save", file: file, line: line)
        waitUntilGone("entry-save", file: file, line: line)
    }

    /// XCTest's own waits first look after a full second, which would double the time these tests take.
    private func wait(upTo seconds: TimeInterval = 15, until condition: () -> Bool) -> Bool {
        let deadline = Date.now.addingTimeInterval(seconds)
        while !condition() {
            if Date.now > deadline { return false }
            RunLoop.current.run(until: .now.addingTimeInterval(0.1))
        }
        return true
    }
}
