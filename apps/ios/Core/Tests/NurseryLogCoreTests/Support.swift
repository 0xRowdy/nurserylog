import Foundation
import Synchronization
@testable import NurseryLogCore

enum Fixture {
    static let folder = URL(filePath: #filePath).appending(path: "../../../../../contract/fixtures").standardized

    static func data(_ name: String) throws -> Data {
        try Data(contentsOf: folder.appending(path: name + ".json"))
    }

    static func load<T: Decodable>(_ name: String, as type: T.Type = T.self) throws -> T {
        try JSONDecoder().decode(T.self, from: data(name))
    }

    /// The Gregorian calendar in the zone the fixtures were made in.
    static let calendar: Calendar = {
        struct Constants: Decodable { let zone: String }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: try! load("constants", as: Constants.self).zone)!
        return calendar
    }()
}

typealias JSON = JSONValue

extension JSONValue {
    init(_ number: Double?) { self = number.map(JSON.number) ?? .null }

    /// What the server would receive.
    init(encoding value: some Encodable) throws {
        self = try JSONDecoder().decode(JSON.self, from: JSONEncoder().encode(value))
    }

    var double: Double? { if case .number(let value) = self { value } else { nil } }
    var int: Int { Int(double!) }
    var text: String { if case .string(let value) = self { value } else { "" } }
    var units: Units { Units(rawValue: text)! }
    subscript(key: String) -> JSON? { if case .object(let values) = self { values[key] } else { nil } }
}

func makeState(revision: Int = 1, units: Units = .metric, newborn: NewbornMode = defaultNewborn, entries: [Entry] = []) -> JournalState {
    let me = Member(id: "m1", name: "Sam", owner: true)
    return JournalState(
        baby: Baby(name: "Riley", birthDate: "2026-01-01", units: units), newborn: newborn, me: me,
        members: [me, Member(id: "m2", name: "Alex", owner: false)], entries: entries, revision: revision)
}

func makeEntry(
    _ kind: Kind, id: String = UUID().uuidString, start: Milliseconds, by author: String = "m1", version: Int = 1, hasPhoto: Bool = false,
    _ fill: (inout EntryFields) -> Void = { _ in }
) -> Entry {
    var fields = EntryFields(id: id, kind: kind, start: start)
    fill(&fields)
    return Entry(fields, author: author, updatedBy: author, version: version, hasPhoto: hasPhoto)
}

func stateJSON(revision: Int, name: String = "Riley") -> String {
    """
    {"baby":{"name":"\(name)","birthDate":"2026-01-01","units":"metric"},"newborn":{"enabled":false,"from":"start","minutes":120},
    "pushEnabled":false,"me":{"id":"m1","name":"Sam","owner":true},"members":[{"id":"m1","name":"Sam","owner":true}],
    "entries":[],"revision":\(revision)}
    """
}

let family = ServerAddress("https://family.example")!
let signedIn = Credentials(address: family, cookie: "__Secure-nl=secret")

final class FakeTransport: Transport {
    struct Reply {
        var status = 200
        var body = #"{"ok":true}"#
        var headers: [String: String] = [:]
    }

    typealias Events = AsyncThrowingStream<String, any Error>

    private let handler: @Sendable (URLRequest) async throws -> Reply
    private let sent = Mutex<[URLRequest]>([])
    private let opened = Mutex<[Events.Continuation]>([])
    private let closed = Mutex(0)

    init(_ handler: @escaping @Sendable (URLRequest) async throws -> Reply) { self.handler = handler }

    var requests: [URLRequest] { sent.withLock { $0 } }
    var streams: [Events.Continuation] { opened.withLock { $0 } }
    var closedStreams: Int { closed.withLock { $0 } }

    func data(for request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        sent.withLock { $0.append(request) }
        let reply = try await handler(request)
        return (Data(reply.body.utf8), HTTPURLResponse(url: request.url!, statusCode: reply.status, httpVersion: nil, headerFields: reply.headers)!)
    }

    func events(for request: URLRequest) -> Events {
        let (stream, continuation) = Events.makeStream()
        continuation.onTermination = { _ in self.closed.withLock { $0 += 1 } }
        opened.withLock { $0.append(continuation) }
        return stream
    }
}

/// A value a test changes while requests read it.
final class Box<Value: Sendable>: Sendable {
    private let storage: Mutex<Value>
    init(_ value: Value) { storage = Mutex(value) }
    var value: Value {
        get { storage.withLock { $0 } }
        set { storage.withLock { $0 = newValue } }
    }
}

/// Holds callers until the test opens it.
final class Gate: Sendable {
    private let stream: AsyncStream<Void>
    private let continuation: AsyncStream<Void>.Continuation
    init() { (stream, continuation) = AsyncStream.makeStream() }
    func open() { continuation.finish() }
    func wait() async { for await _ in stream {} }
}

@MainActor
func eventually(_ condition: () -> Bool) async -> Bool {
    let deadline = ContinuousClock.now + .seconds(5)
    while !condition() {
        if ContinuousClock.now > deadline { return false }
        try? await Task.sleep(for: .milliseconds(2))
    }
    return true
}

@Sendable func never(_: Duration) async throws { try await Task.sleep(for: .seconds(3600)) }

/// A store that fails on demand.
final class FaultyStore: CredentialStore {
    private let inner = InMemoryStore()
    /// What is really stored, whatever fails.
    var content: Credentials? { inner.load() }
    let failsToLoad = Box(false)
    let failsToSave = Box(false)
    let failsToClear = Box(false)
    let whenClearing = Box<@Sendable () -> Void>({})

    func load() throws -> Credentials? {
        if failsToLoad.value { throw UserError("The keychain is unavailable.") }
        return inner.load()
    }
    func save(_ credentials: Credentials) throws {
        if failsToSave.value { throw UserError("The keychain is unavailable.") }
        inner.save(credentials)
    }
    func clear(_ credentials: Credentials?) throws {
        whenClearing.value()
        // Like the keychain, it has to read what is stored before it can tell whether to remove it.
        if failsToClear.value || (failsToLoad.value && credentials != nil) { throw UserError("The keychain is unavailable.") }
        inner.clear(credentials)
    }
}
