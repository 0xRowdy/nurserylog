import XCTest

/// Drives `scripts/native/test-server.ts`: the family's journal, Alex (the other caregiver) and the network.
struct FamilyServer {
    /// Set by scripts/native/e2e.sh. The control port is one higher.
    private static let port = Int(ProcessInfo.processInfo.environment["NL_E2E_PORT"] ?? "") ?? 9190
    static let address = "http://127.0.0.1:\(port)"
    private static let control = "http://127.0.0.1:\(port + 1)"

    enum Scenario: String { case new, empty, family, newborn }

    /// One-time codes. `owner` signs in as Sam, `partner` as Alex and `caregiver` adds someone new.
    struct Codes: Decodable {
        struct Code: Decodable { let code: String }
        let setup, owner, partner, caregiver: Code?
    }
    typealias Role = KeyPath<Codes, Codes.Code?>

    private struct Failure: Decodable { let error: String }
    private struct Ignored: Decodable {}

    /// Replaces the family, also when the app server was stopped. Returns a one-time code to connect with.
    func load(_ scenario: Scenario, codeFor role: Role) throws -> String {
        let codes: Codes = try control("POST", "scenario", ["name": scenario.rawValue])
        return try XCTUnwrap(codes[keyPath: role]).code
    }

    func state() throws -> FamilyState { try control("GET", "state") }

    /// Alex logs an entry, or changes the one with the same id.
    func partnerSaves(_ entry: Entry) throws { let _: Ignored = try control("POST", "partner", ["entry": entry]) }

    func partnerFinishes(_ kind: String) throws { let _: Ignored = try control("POST", "partner/finish", ["kind": kind]) }

    func removeCaregiver(_ name: String) throws { let _: Ignored = try control("POST", "revoke", ["name": name]) }

    /// The next entry write is stored, but its answer never arrives.
    func loseNextReply() throws { let _: Ignored = try control("POST", "lose-reply") }

    func setOffline(_ offline: Bool) throws { let _: Ignored = try control("POST", "offline", ["offline": offline]) }

    /// Gives this client access to a family that was set up in the app.
    func adopt(deviceCode: String) throws { let _: Ignored = try control("POST", "adopt", ["code": deviceCode]) }

    /// Joins as another phone would, without the control port.
    func join(code: String, name: String) throws {
        let _: Ignored = try send("POST", Self.address + "/api/nl/join", ["code": code, "name": name])
    }

    private func control<T: Decodable>(_ method: String, _ path: String, _ body: some Encodable = String?.none) throws -> T {
        try send(method, Self.control + "/" + path, body)
    }

    private func send<T: Decodable>(_ method: String, _ url: String, _ body: some Encodable) throws -> T {
        var request = URLRequest(url: URL(string: url)!, timeoutInterval: 20)
        request.httpMethod = method
        request.setValue(Self.address, forHTTPHeaderField: "Origin")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if method != "GET" { request.httpBody = try JSONEncoder().encode(body) }

        let done = DispatchSemaphore(value: 0)
        nonisolated(unsafe) var reply: (data: Data?, response: URLResponse?, error: (any Error)?)
        // A new scenario replaces the app server, so a kept connection would be dead.
        let session = URLSession(configuration: .ephemeral)
        session.dataTask(with: request) { data, response, error in
            reply = (data, response, error)
            done.signal()
        }.resume()
        done.wait()
        session.finishTasksAndInvalidate()

        if let error = reply.error { throw error }
        let data = reply.data ?? Data()
        guard (reply.response as? HTTPURLResponse)?.statusCode == 200 else {
            let message = (try? JSONDecoder().decode(Failure.self, from: data))?.error ?? "no reason given"
            throw NSError(domain: "FamilyServer", code: 0, userInfo: [NSLocalizedDescriptionKey: "\(method) \(url): \(message)"])
        }
        return try JSONDecoder().decode(T.self, from: data)
    }
}

/// The journal as the owner's server stores it.
struct FamilyState: Decodable {
    struct Baby: Decodable, Equatable { let name, birthDate, units: String }
    struct Newborn: Decodable, Equatable { let enabled: Bool, from: String, minutes: Int }
    struct Member: Decodable { let name: String, owner: Bool }

    let baby: Baby
    let newborn: Newborn
    let me: Member
    let members: [Member]
    /// Newest first.
    let entries: [Entry]

    /// The entry of that kind. Fails when there are none or several.
    func only(_ kind: String, file: StaticString = #filePath, line: UInt = #line) throws -> Entry {
        let found = entries.filter { $0.kind == kind }
        XCTAssertEqual(found.count, 1, "Number of \(kind) entries", file: file, line: line)
        return try XCTUnwrap(found.first, file: file, line: line)
    }
}

/// An absent field stays nil, so comparing two entries also finds fields that a save made up.
struct Entry: Codable, Equatable {
    struct Schedule: Codable, Equatable { var from: String, minutes: Int }

    var id = UUID().uuidString.lowercased()
    var kind: String
    var start = Int(Date.now.timeIntervalSince1970 * 1000)
    var end: Int?
    var running: Bool?
    var note: String?
    var method: String?
    var nextFeed: Schedule?
    var side: String?
    var milk: String?
    var amountMl: Double?
    var diaper: String?
    var color: String?
    var weightG: Double?
    var lengthCm: Double?
    var title: String?
    var dose: String?
    var updatedBy: String?
    var version: Int?

    var date: Date { Date(timeIntervalSince1970: Double(start) / 1000) }
}
