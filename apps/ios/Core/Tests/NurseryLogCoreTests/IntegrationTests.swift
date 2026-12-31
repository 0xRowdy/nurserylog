import Foundation
import Testing
@testable import NurseryLogCore

/// Runs against the production server code:
///   node scripts/native/test-server.ts --port 9290 --control 9291
///   NL_TEST_SERVER=http://127.0.0.1:9291 swift test
@MainActor
@Test(.enabled(if: ProcessInfo.processInfo.environment["NL_TEST_SERVER"] != nil), .timeLimit(.minutes(1)))
func aCaregiverUsesARealServer() async throws {
    let control = try #require(URL(string: ProcessInfo.processInfo.environment["NL_TEST_SERVER"]!))
    func command(_ path: String, _ body: String) async throws -> JSON {
        var request = URLRequest(url: control.appending(path: path))
        request.httpMethod = "POST"
        request.httpBody = Data(body.utf8)
        return try JSONDecoder().decode(JSON.self, from: await URLSession.shared.data(for: request).0)
    }

    // Join as Sam, the owner, with the link another device would show.
    let codes = try await command("scenario", #"{"name":"family"}"#)
    let scanned = try #require(readPairing(codes["owner"]?["link"]?.text ?? ""))
    let store = InMemoryStore()
    let session = Session(store: store)
    await session.boot()
    #expect(try await session.needsSetup(at: scanned.address) == false)
    try await session.connect(to: scanned.address, code: scanned.pairing.code, name: "")
    #expect(session.phase == .live && session.state?.me.name == "Sam")

    // Save with a photo, and send the same draft again.
    let jpeg = Data([255, 216, 255, 224, 0, 16, 74, 70, 73, 70, 0, 255, 217])
    var draft = EntryDraft(kind: .note, state: session.state!, now: Date.now.ms)
    draft.title = "First bath"
    draft.photo = .replace(jpeg)
    try await session.saveEntry(draft.makeInput(now: Date.now.ms))
    try await session.saveEntry(draft.makeInput(now: Date.now.ms))
    let saved = try #require(session.state?.entries.first { $0.id == draft.id })
    #expect(saved.version == 1 && saved.hasPhoto && saved.title == "First bath")
    #expect(try await session.photo(for: saved) == jpeg)

    // Edit it, keeping the photo.
    var edit = EntryDraft(kind: .note, entry: saved, state: session.state!, now: Date.now.ms)
    edit.note = "Loved it"
    try await session.saveEntry(edit.makeInput(now: Date.now.ms), previous: edit.previous)
    let edited = try #require(session.state?.entries.first { $0.id == draft.id })
    #expect(edited.version == 2 && edited.hasPhoto && edited.note == "Loved it")

    // The same form again is now stale, for saving and for deleting.
    await #expect(throws: RequestError(message: "Someone changed this entry. Reopen it before saving.", status: 409)) {
        try await session.saveEntry(edit.makeInput(now: Date.now.ms), previous: edit.previous)
    }
    await #expect(throws: RequestError(message: "This entry was changed or removed. Refresh before deleting.", status: 409)) {
        try await session.saveEntry(LogEntryInput(saved.fields), previous: saved, remove: true)
    }

    // Entries from shortcuts and other clients come back unchanged from a form nobody touched.
    let start = Date.now.ms - 600_000
    let records = [
        makeEntry(.feed, start: start) { $0.method = .bottle; $0.amountMl = 74; $0.running = true; $0.title = "Night bottle" },
        makeEntry(.pump, start: start) { $0.amountMl = 60; $0.title = "Freezer" },
        makeEntry(.diaper, start: start) { $0.diaper = .wet; $0.color = "Pale"; $0.title = "Before bath" },
        makeEntry(.growth, start: start) { $0.weightG = 2047 },
    ]
    for record in records {
        try await session.saveEntry(LogEntryInput(record.fields))
        let before = try #require(session.state?.entries.first { $0.id == record.id })
        #expect(before.fields == record.fields)
        let untouched = EntryDraft(kind: before.kind, entry: before, state: session.state!, now: Date.now.ms)
        try await session.saveEntry(untouched.makeInput(now: Date.now.ms), previous: untouched.previous)
        let after = try #require(session.state?.entries.first { $0.id == record.id })
        #expect(after.version == 2 && after.fields == before.fields)
    }

    // Another caregiver's entry arrives over the live stream.
    let digest = UpdateDigest(session.state!)
    let diaper = UUID().uuidString.lowercased()
    _ = try await command("partner", #"{"entry":{"id":"\#(diaper)","kind":"diaper","diaper":"wet"}}"#)
    #expect(await eventually { session.state?.entries.contains { $0.id == diaper } == true })
    #expect(session.connected)
    #expect(session.state?.memberName(session.state!.entries.first { $0.id == diaper }!.author) == "Alex")
    #expect(UpdateDigest(session.state!).hasUpdates(since: digest))

    // The rest of the family screen.
    try await session.setNewborn(true)
    #expect(session.state?.newborn.enabled == true)
    try await session.updateBaby(Baby(name: "Robin", birthDate: "2026-01-01", units: .metric))
    #expect(session.state?.baby.name == "Robin")
    let invite = try await session.invite(device: false)
    #expect(readPairing(pairingLink(scanned.address, Pairing(kind: .caregiver, code: invite.code))) != nil)
    #expect(try await session.backupStatus().schedule == nil)
    #expect(try await session.runBackup().lastSuccessAt != nil)
    let alex = try #require(session.state?.members.first { $0.name == "Alex" })
    try await session.revokeMember(alex.id)
    #expect(session.state?.members.first { $0.id == alex.id }?.revoked == true)
    try await session.saveEntry(LogEntryInput(edited.fields), previous: edited, remove: true)
    #expect(session.state?.entries.contains { $0.id == draft.id } == false)

    // Signing out ends the session on the server too.
    let credentials = try #require(store.load())
    try await session.logout()
    #expect(session.phase == .welcome && store.load() == nil)
    let old = APIClient(address: credentials.address, cookie: credentials.cookie, transport: URLSessionTransport())
    await #expect(throws: RequestError(message: "Pair this device to view your family journal.", status: 401)) {
        let _: JournalState = try await old.request("state")
    }
}
