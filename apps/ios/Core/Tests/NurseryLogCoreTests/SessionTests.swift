import Foundation
import Testing
@testable import NurseryLogCore

@MainActor @Suite(.timeLimit(.minutes(1))) struct SessionTests {
    let store = InMemoryStore()

    /// A signed-in session on a server whose journal is at `revision`.
    private func live(_ revision: Box<Int>, sleep: @escaping @Sendable (Duration) async throws -> Void = never) async -> (Session, FakeTransport) {
        store.save(signedIn)
        let transport = FakeTransport { request in
            request.url!.path().hasSuffix("/state") ? .init(body: stateJSON(revision: revision.value)) : .init()
        }
        let session = Session(store: store, transport: transport, sleep: sleep)
        await session.boot()
        #expect(await eventually { transport.streams.count == 1 })
        return (session, transport)
    }

    // The scenarios of tests/session.test.ts.

    @Test func liveSessionIgnoresStaleRevisionsRefreshesOnEventsAndExpires() async throws {
        store.save(signedIn)
        let revision = Box(2)
        let expired = Box(false)
        let transport = FakeTransport { request in
            if expired.value { return .init(status: 401, body: #"{"error":"Expired"}"#) }
            return request.url!.path().hasSuffix("/state") ? .init(body: stateJSON(revision: revision.value)) : .init()
        }
        let session = Session(store: store, transport: transport, sleep: never)
        var resets = 0
        session.onReset = { resets += 1 }

        #expect(await session.boot() == .live)
        #expect(session.connected && session.state?.revision == 2 && session.address == family)
        #expect(await eventually { transport.streams.count == 1 })

        revision.value = 1
        await session.refresh()
        #expect(session.state?.revision == 2)

        revision.value = 3
        transport.streams[0].yield("3")
        #expect(await eventually { session.state?.revision == 3 })
        let count = transport.requests.count
        transport.streams[0].yield("3")
        try await Task.sleep(for: .milliseconds(20))
        #expect(transport.requests.count == count)

        expired.value = true
        await #expect(throws: RequestError(message: "Expired", status: 401)) { try await session.invite(device: true) }
        #expect(session.phase == .welcome && session.state == nil && session.address == nil && session.error.isEmpty)
        #expect(await eventually { transport.closedStreams == 1 })
        #expect(resets == 1)
        #expect(store.load() == nil)
    }

    @Test func demoSharesTheNewbornScheduleTimerAndPhotoRules() async throws {
        let now = 1_773_144_000_000
        let session = Session(store: store, transport: FakeTransport { _ in throw URLError(.badURL) }, now: { now })
        session.startDemo(calendar: Fixture.calendar)
        #expect(session.phase == .demo && !session.connected)

        func fields(_ id: String, _ kind: Kind, _ start: Int, _ fill: (inout EntryFields) -> Void = { _ in }) -> LogEntryInput {
            var fields = EntryFields(id: id, kind: kind, start: start)
            fill(&fields)
            return LogEntryInput(fields)
        }
        try await session.saveEntry(fields("s1", .sleep, now - 60_000) { $0.running = true })
        await #expect(throws: UserError("This timer is already running.")) {
            try await session.saveEntry(fields("s2", .sleep, now) { $0.running = true })
        }

        var note = fields("n1", .note, now) { $0.note = "Smile" }
        note.photo = .replace(Data([1, 2, 3]))
        try await session.saveEntry(note)
        let saved = try #require(session.state?.entries.first { $0.id == "n1" })
        #expect(saved.hasPhoto && saved.version == 1 && saved.author == "1")
        #expect(try await session.photo(for: saved) == Data([1, 2, 3]))
        note.photo = .keep
        try await session.saveEntry(note, previous: saved)
        #expect(session.state?.entries.first { $0.id == "n1" }?.hasPhoto == true)
        try await session.saveEntry(note, previous: saved, remove: true)
        await #expect(throws: UserError("Photo not found.")) { try await session.photo(for: saved) }

        // Newborn mode backfills the prior feed, so deleting the newer feed restores its deadline.
        try await session.setNewborn(true)
        let original = try #require(session.state?.newborn)
        #expect(original.enabled)
        try await session.saveEntry(fields("f-new", .feed, now + 1000) {
            $0.method = .bottle
            $0.amountMl = 90
            $0.nextFeed = FeedTiming(from: .end, minutes: 45)
        })
        #expect(session.state?.newborn == NewbornMode(enabled: true, from: .end, minutes: 45))
        let created = try #require(session.state?.entries.first { $0.id == "f-new" })
        try await session.saveEntry(LogEntryInput(created.fields), previous: created, remove: true)
        #expect(session.state?.newborn == original)

        try await session.updateBaby(Baby(name: "Robin", birthDate: "2026-02-01", units: .metric))
        #expect(session.state?.baby.name == "Robin")
        try await session.logout()
        #expect(session.phase == .welcome && session.state == nil)
    }

    // MARK: Signing in

    @Test func bootWithoutASignInContactsNobody() async {
        let transport = FakeTransport { _ in .init() }
        #expect(await Session(store: store, transport: transport).boot() == .welcome)
        #expect(transport.requests.isEmpty)
    }

    @Test func bootKeepsTheSignInWhileTheServerIsAway() async {
        store.save(signedIn)
        let online = Box(false)
        let session = Session(store: store, transport: FakeTransport { _ in
            guard online.value else { throw URLError(.cannotConnectToHost) }
            return .init(body: stateJSON(revision: 1))
        }, sleep: never)
        #expect(await session.boot() == .boot)
        #expect(session.error == "Can’t reach your family server. Check your connection and try again.")
        #expect(store.load() == signedIn)
        online.value = true
        #expect(await session.boot() == .live)
        #expect(session.error.isEmpty)
        session.forgetServer()
        #expect(session.phase == .welcome && store.load() == nil)
    }

    @Test func bootForgetsASignInTheServerRefuses() async {
        store.save(signedIn)
        let session = Session(store: store, transport: FakeTransport { _ in .init(status: 401, body: "{}") })
        var resets = 0
        session.onReset = { resets += 1 }
        #expect(await session.boot() == .welcome)
        #expect(store.load() == nil && session.error.isEmpty && resets == 1)
    }

    @Test func aLockedDeviceIsNotASignOut() async {
        struct Locked: CredentialStore {
            func load() throws -> Credentials? { throw UserError("Unlock it and try again.") }
            func save(_: Credentials) {}
            func clear(_: Credentials?) { Issue.record("The sign-in must stay") }
        }
        let session = Session(store: Locked(), transport: FakeTransport { _ in .init() })
        #expect(await session.boot() == .boot)
        #expect(session.error == "Unlock it and try again.")
    }

    @Test func connectingStoresTheSessionWithItsOrigin() async throws {
        let stateStatus = Box(200)
        let transport = FakeTransport { request in
            switch request.url!.path() {
            case "/api/status": .init(body: #"{"setup":false}"#)
            case "/api/nl/join": .init(headers: ["Set-Cookie": "__Secure-nl=fresh; Path=/api/nl/"])
            default: .init(status: stateStatus.value, body: stateStatus.value == 200 ? stateJSON(revision: 5) : "{}")
            }
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        #expect(try await session.needsSetup(at: family) == false)
        try await session.connect(to: family, code: "C", name: "")
        #expect(session.phase == .live && session.state?.revision == 5)
        #expect(store.load() == Credentials(address: family, cookie: "__Secure-nl=fresh"))
        #expect(transport.requests.map { $0.value(forHTTPHeaderField: "Cookie") } == [nil, nil, "__Secure-nl=fresh"])

        // The code is spent, so a failed first load offers Retry and keeps the sign-in.
        session.forgetServer()
        stateStatus.value = 503
        try await session.connect(to: family, code: "C", name: "")
        #expect(session.phase == .boot && !session.error.isEmpty && store.load() != nil)
        stateStatus.value = 200
        #expect(await session.boot() == .live)
    }

    @Test func aWrongCodeStaysOnTheForm() async {
        let session = Session(store: store, transport: FakeTransport { _ in
            .init(status: 403, body: #"{"error":"This code is incorrect, expired, or already used."}"#)
        })
        await session.boot()
        await #expect(throws: RequestError(message: "This code is incorrect, expired, or already used.", status: 403)) {
            try await session.connect(to: family, code: "C", name: "Sam")
        }
        #expect(session.phase == .welcome && store.load() == nil)
    }

    @Test func aFailedSignOutStaysSignedIn() async throws {
        store.save(signedIn)
        let online = Box(true)
        let session = Session(store: store, transport: FakeTransport { request in
            guard online.value else { throw URLError(.notConnectedToInternet) }
            return request.url!.path().hasSuffix("/state") ? .init(body: stateJSON(revision: 1)) : .init()
        }, sleep: never)
        await session.boot()
        online.value = false
        await #expect(throws: RequestError.self) { try await session.logout() }
        #expect(session.phase == .live && store.load() != nil)
        online.value = true
        try await session.logout()
        #expect(session.phase == .welcome && store.load() == nil)
    }

    // MARK: Work that outlives its sign-in

    @Test(arguments: [200, 401]) func aLateReplyFromAnEarlierSignInChangesNothing(status: Int) async {
        store.save(signedIn)
        let gate = Gate()
        let slow = Box(false)
        let transport = FakeTransport { request in
            let cookie = request.value(forHTTPHeaderField: "Cookie")
            if request.url!.path().hasSuffix("/join") { return .init(headers: ["Set-Cookie": "nl-local=second"]) }
            if cookie == signedIn.cookie && slow.value {
                await gate.wait()
                return .init(status: status, body: stateJSON(revision: 99, name: "Old family"))
            }
            return .init(body: stateJSON(revision: 1, name: cookie == signedIn.cookie ? "Old family" : "New family"))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        slow.value = true
        let background = Task { await session.backgroundRefresh() }
        #expect(await eventually { transport.requests.count == 2 })
        session.forgetServer()
        try? await session.connect(to: family, code: "C", name: "Sam")
        #expect(session.state?.baby.name == "New family")
        var resets = 0
        session.onReset = { resets += 1 }
        gate.open()
        #expect(await background.value == nil)
        #expect(session.phase == .live && session.state?.baby.name == "New family" && session.state?.revision == 1)
        #expect(session.error.isEmpty && resets == 0)
        #expect(store.load()?.cookie == "nl-local=second")
    }

    @Test func aLatePairingDoesNotReplaceTheDemo() async throws {
        let gate = Gate()
        let transport = FakeTransport { _ in
            await gate.wait()
            return .init(headers: ["Set-Cookie": "nl-local=late"])
        }
        let session = Session(store: store, transport: transport)
        await session.boot()
        let pairing = Task { try await session.connect(to: family, code: "C", name: "Sam") }
        #expect(await eventually { transport.requests.count == 1 })
        session.startDemo()
        gate.open()
        await #expect(throws: CancellationError.self) { try await pairing.value }
        #expect(session.phase == .demo && store.load() == nil)
    }

    @Test(arguments: [false, true]) func theLatestPairingAttemptWins(firstAnswersFirst: Bool) async throws {
        let gates = ["A": Gate(), "B": Gate()]
        let transport = FakeTransport { request in
            guard request.url!.path().hasSuffix("/join") else {
                return .init(body: stateJSON(revision: 1, name: request.value(forHTTPHeaderField: "Cookie") == "nl-local=B" ? "B" : "A"))
            }
            let code = try JSONDecoder().decode(JSON.self, from: request.httpBody!)["code"]!.text
            await gates[code]!.wait()
            return .init(headers: ["Set-Cookie": "nl-local=" + code])
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        let first = Task { try await session.connect(to: family, code: "A", name: "Sam") }
        #expect(await eventually { transport.requests.count == 1 })
        let second = Task { try await session.connect(to: family, code: "B", name: "Sam") }
        #expect(await eventually { transport.requests.count == 2 })
        for code in firstAnswersFirst ? ["A", "B"] : ["B", "A"] {
            gates[code]!.open()
            try await Task.sleep(for: .milliseconds(20))
        }
        await #expect(throws: CancellationError.self) { try await first.value }
        try await second.value
        #expect(session.phase == .live && session.state?.baby.name == "B" && store.load()?.cookie == "nl-local=B")
        session.suspend()
    }

    /// Family A is open and its next `state` is slow. The reply comes after family B has been paired.
    @Test func pairingDetachesTheFamilyBefore() async throws {
        store.save(signedIn)
        let slow = Box(false)
        let gate = Gate(), join = Gate()
        let transport = FakeTransport { request in
            if request.url!.path().hasSuffix("/join") {
                await join.wait()
                return .init(headers: ["Set-Cookie": "nl-local=b"])
            }
            guard request.value(forHTTPHeaderField: "Cookie") == signedIn.cookie else { return .init(body: stateJSON(revision: 1, name: "B")) }
            if slow.value { await gate.wait() }
            return .init(body: stateJSON(revision: slow.value ? 99 : 1, name: "A"))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        #expect(await eventually { transport.streams.count == 1 })
        var seen: [Session.Phase] = []
        session.onReset = { seen.append(session.phase) }
        slow.value = true
        let pairing = Task { try await session.connect(to: family, code: "C", name: "Sam") }
        #expect(await eventually { transport.requests.count == 2 })
        #expect(session.phase == .welcome && session.state == nil && seen == [.welcome])
        // A's stream still has something to say while the code is being redeemed.
        transport.streams[0].yield("99")
        try await Task.sleep(for: .milliseconds(20))
        join.open()
        try await pairing.value
        gate.open()
        try await Task.sleep(for: .milliseconds(20))
        #expect(session.phase == .live && session.state?.baby.name == "B")
        #expect(transport.requests.count { $0.value(forHTTPHeaderField: "Cookie") == signedIn.cookie } == 1)
        session.suspend()
    }

    @Test func aFailedFirstLoadDoesNotLeaveTheOldJournalOpen() async throws {
        store.save(signedIn)
        let transport = FakeTransport { request in
            if request.url!.path().hasSuffix("/join") { return .init(headers: ["Set-Cookie": "nl-local=b"]) }
            guard request.value(forHTTPHeaderField: "Cookie") == signedIn.cookie else { return .init(status: 503, body: "{}") }
            return .init(body: stateJSON(revision: 1, name: "A"))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        try await session.connect(to: family, code: "C", name: "Sam")
        #expect(session.phase == .boot && session.state == nil && !session.error.isEmpty)
        await #expect(throws: UserError.self) { try await session.invite(device: true) }
    }

    /// Signs out and pairs again while `path` waits for its reply. `call` must not see the reply.
    private func repair(during path: String, _ call: @escaping @MainActor (Session) async throws -> Void) async throws {
        store.save(signedIn)
        let gate = Gate()
        let slow = Box(false)
        let transport = FakeTransport { request in
            let url = request.url!.path()
            if url.hasSuffix("/join") { return .init(headers: ["Set-Cookie": "nl-local=second"]) }
            if slow.value && url.hasSuffix(path) && request.value(forHTTPHeaderField: "Cookie") == signedIn.cookie { await gate.wait() }
            if url.hasSuffix("/state") { return .init(body: stateJSON(revision: 1)) }
            return .init(body: #"{"ok":true,"code":"C","expiresAt":1}"#)
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        slow.value = true
        let work = Task { try await call(session) }
        #expect(await eventually { transport.requests.contains { $0.url!.path().hasSuffix(path) && transport.requests.count >= 2 } })
        #expect(await eventually { transport.requests.last!.url!.path().hasSuffix(path) })
        session.forgetServer()
        try await session.connect(to: family, code: "C", name: "Sam")
        gate.open()
        await #expect(throws: CancellationError.self) { try await work.value }
        #expect(session.phase == .live && session.error.isEmpty)
        session.suspend()
    }

    @Test func aSaveWhoseRefreshOutlivesTheSignInFails() async throws {
        try await repair(during: "/state") { try await $0.saveEntry(LogEntryInput(EntryFields(kind: .note, start: 1))) }
    }

    @Test func aLateInviteIsThrownAway() async throws {
        try await repair(during: "/invites") { _ = try await $0.invite(device: false) }
    }

    @Test func aLatePhotoIsThrownAway() async throws {
        let entry = makeEntry(.note, id: "e1", start: 1, hasPhoto: true)
        try await repair(during: "/photo") { _ = try await $0.photo(for: entry) }
    }

    @Test func aCancelledRefreshChangesNothing() async {
        let gate = Gate()
        let slow = Box(false)
        store.save(signedIn)
        let transport = FakeTransport { _ in
            if slow.value { await gate.wait() }
            return .init(body: stateJSON(revision: slow.value ? 2 : 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        slow.value = true
        let background = Task { await session.backgroundRefresh() }
        #expect(await eventually { transport.requests.count == 2 })
        background.cancel()
        gate.open()
        #expect(await background.value == nil)
        #expect(session.state?.revision == 1 && session.error.isEmpty)
        session.suspend()
    }

    @Test func aStoppedFirstFetchIsRetriedInTheForeground() async {
        store.save(signedIn)
        let gate = Gate()
        let transport = FakeTransport { _ in
            await gate.wait()
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        let background = Task { await session.backgroundRefresh() }
        #expect(await eventually { transport.requests.count == 1 })
        background.cancel()
        gate.open()
        #expect(await background.value == nil)
        #expect(session.phase == .boot && session.error.isEmpty && store.load() == signedIn)
        session.resume()
        #expect(await eventually { session.phase == .live && transport.streams.count == 1 })

        // In the foreground there is nothing to wait for.
        let boot = Task { await session.boot() }
        boot.cancel()
        _ = await boot.value
        #expect(session.error.isEmpty)
        #expect(await eventually { session.phase == .live })
        session.suspend()
    }

    @Test(arguments: [false, true]) func aBackgroundRefreshWaitsForTheBootInFlight(cancelled: Bool) async {
        store.save(signedIn)
        let gate = Gate()
        let transport = FakeTransport { _ in
            await gate.wait()
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        let boot = Task { await session.boot() }
        #expect(await eventually { transport.requests.count == 1 })
        session.resume()
        let started = Box(false)
        let background = Task {
            started.value = true
            return await session.backgroundRefresh()
        }
        #expect(await eventually { started.value })
        if cancelled {
            background.cancel()
            #expect(await background.value == nil)
        }
        gate.open()
        #expect(await boot.value == .live)
        if !cancelled { #expect(await background.value?.revision == 1) }
        #expect(transport.requests.count == 1 && session.phase == .live)
        #expect(await eventually { transport.streams.count == 1 })
        session.suspend()
    }

    /// The error is on screen when the background task starts and is stopped.
    @Test func aStoppedBackgroundRefreshNeverStrandsTheForeground() async {
        store.save(signedIn)
        let gate = Box<Gate?>(nil)
        let transport = FakeTransport { _ in
            guard let gate = gate.value else { throw URLError(.timedOut) }
            await gate.wait()
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        session.resume()
        await session.boot()
        let answer = Gate()
        gate.value = answer
        let background = Task { await session.backgroundRefresh() }
        #expect(await eventually { transport.requests.count == 2 })
        background.cancel()
        answer.open()
        #expect(await background.value == nil)
        #expect(await eventually { session.phase == .live && transport.streams.count == 1 })
        session.suspend()
    }

    @Test func anyNumberOfBackgroundRefreshesCanWaitForABoot() async {
        store.save(signedIn)
        let gate = Gate()
        let transport = FakeTransport { _ in
            await gate.wait()
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        let boot = Task { await session.boot() }
        #expect(await eventually { transport.requests.count == 1 })
        let started = Box(0)
        let revisions = Box<[Int?]>([])
        let waiting = (0..<4).map { _ in
            Task {
                started.value += 1
                let state = await session.backgroundRefresh()
                revisions.value.append(state?.revision)
            }
        }
        #expect(await eventually { started.value == 4 })
        waiting[0].cancel()
        #expect(await eventually { revisions.value == [nil] })
        gate.open()
        #expect(await boot.value == .live)
        #expect(await eventually { revisions.value == [nil, 1, 1, 1] })
        #expect(transport.requests.count == 1)
        session.suspend()
    }

    @Test func aDemoStartedRightAfterComingBackStaysOpen() async {
        store.save(signedIn)
        let online = Box(false)
        let transport = FakeTransport { _ in
            guard online.value else { throw URLError(.timedOut) }
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        online.value = true
        session.resume()
        session.startDemo()
        // The main actor runs tasks in order, so the restart has had its turn after this one.
        await Task {}.value
        #expect(session.phase == .demo && session.state?.baby.name == "Riley")
        try? await Task.sleep(for: .milliseconds(20))
        #expect(session.phase == .demo && transport.requests.count == 1)
    }

    @Test func comingBackRetriesAFailedBoot() async {
        store.save(signedIn)
        let online = Box(false)
        let transport = FakeTransport { _ in
            guard online.value else { throw URLError(.notConnectedToInternet) }
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        #expect(session.phase == .boot && !session.error.isEmpty)
        online.value = true
        session.resume()
        #expect(await eventually { session.phase == .live })
        #expect(session.error.isEmpty)
        session.suspend()
    }

    // MARK: Storage that fails

    @Test func aSignInThatCannotBeSavedStaysInMemory() async throws {
        let store = FaultyStore()
        store.failsToSave.value = true
        let online = Box(false)
        let transport = FakeTransport { request in
            if request.url!.path().hasSuffix("/join") { return .init(headers: ["Set-Cookie": "nl-local=fresh"]) }
            guard online.value else { throw URLError(.timedOut) }
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        try await session.connect(to: family, code: "C", name: "Sam")
        #expect(session.phase == .boot && session.storageIssue == .notSaved)
        // Retry opens the journal from memory. The code is spent and never sent again.
        online.value = true
        #expect(await session.boot() == .live)
        #expect(session.storageIssue == .notSaved && store.content == nil)
        store.failsToSave.value = false
        session.retryStorage()
        #expect(session.storageIssue == nil && store.content?.cookie == "nl-local=fresh")
        #expect(transport.requests.count { $0.url!.path().hasSuffix("/join") } == 1)
        session.suspend()
    }

    @Test func aSignInThatCannotBeRemovedIsReportedAndStaysClosed() async throws {
        let store = FaultyStore()
        try store.save(signedIn)
        store.failsToClear.value = true
        let session = Session(store: store, transport: FakeTransport { _ in .init(body: stateJSON(revision: 1)) }, sleep: never)
        await session.boot()
        let phases = Box<[Session.Phase]>([])
        store.whenClearing.value = { MainActor.assumeIsolated { phases.value.append(session.phase) } }
        session.forgetServer()
        #expect(phases.value == [.welcome], "The journal leaves the screen before storage is asked")
        #expect(session.phase == .welcome && session.state == nil && session.storageIssue == .notRemoved)
        #expect(await session.boot() == .welcome)
        #expect(session.storageIssue == .notRemoved)
        store.failsToClear.value = false
        session.retryStorage()
        #expect(session.storageIssue == nil && store.content == nil)
    }

    /// Family A could not be removed, and then family B could not be saved.
    @Test func aBrokenStoreNeverMixesUpFamilies() async throws {
        let store = FaultyStore()
        try store.save(signedIn)
        store.failsToClear.value = true
        store.failsToSave.value = true
        let online = Box(true)
        let transport = FakeTransport { request in
            if request.url!.path().hasSuffix("/join") { return .init(headers: ["Set-Cookie": "nl-local=b"]) }
            guard online.value else { throw URLError(.timedOut) }
            return .init(body: stateJSON(revision: 1, name: request.value(forHTTPHeaderField: "Cookie") == signedIn.cookie ? "A" : "B"))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        session.forgetServer()
        online.value = false
        try await session.connect(to: family, code: "C", name: "Sam")
        #expect(session.phase == .boot && session.storageIssue == .notReplaced)
        online.value = true
        #expect(await session.boot() == .live)
        #expect(session.state?.baby.name == "B")
        // Signing out of B also removes what is left of A.
        store.failsToClear.value = false
        session.forgetServer()
        #expect(session.storageIssue == nil && store.content == nil)
    }

    /// Family A is stored. Family B takes its place on screen but could not be saved over it.
    @Test(arguments: [false, true]) func forgettingAnUnsavedFamilyRemovesTheOneItReplaced(afterAWrongCode: Bool) async throws {
        let store = FaultyStore()
        try store.save(signedIn)
        let wrong = Box(afterAWrongCode)
        let transport = FakeTransport { request in
            guard request.url!.path().hasSuffix("/join") else { return .init(body: stateJSON(revision: 1)) }
            return wrong.value ? .init(status: 403, body: "{}") : .init(headers: ["Set-Cookie": "nl-local=b"])
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        if afterAWrongCode {
            try? await session.connect(to: family, code: "X", name: "Sam")
            wrong.value = false
        }
        store.failsToSave.value = true
        try await session.connect(to: family, code: "C", name: "Sam")
        #expect(session.phase == .live && session.storageIssue == .notReplaced && store.content == signedIn)
        store.failsToClear.value = true
        session.forgetServer()
        #expect(session.storageIssue == .notRemoved)
        #expect(await session.boot() == .welcome)
        store.failsToClear.value = false
        session.retryStorage()
        #expect(session.storageIssue == nil && store.content == nil)
        #expect(await session.boot() == .welcome)
    }

    @Test func retryingARemovalLeavesANewerSignInAlone() async throws {
        let store = FaultyStore()
        try store.save(signedIn)
        let transport = FakeTransport { request in
            request.url!.path().hasSuffix("/join") ? .init(headers: ["Set-Cookie": "nl-local=new"]) : .init(body: stateJSON(revision: 1))
        }
        let first = Session(store: store, transport: transport, sleep: never)
        let second = Session(store: store, transport: transport, sleep: never)
        await first.boot()
        store.failsToClear.value = true
        first.forgetServer()
        #expect(first.storageIssue == .notRemoved)
        try await second.connect(to: family, code: "C", name: "Sam")
        store.failsToClear.value = false
        first.retryStorage()
        #expect(first.storageIssue == nil && store.content?.cookie == "nl-local=new")
        second.suspend()
    }

    @Test func retryingASaveLeavesANewerSignInAlone() async throws {
        let store = FaultyStore()
        try store.save(signedIn)
        let transport = FakeTransport { request in
            guard request.url!.path().hasSuffix("/join") else { return .init(body: stateJSON(revision: 1)) }
            return .init(headers: ["Set-Cookie": "nl-local=" + (try JSONDecoder().decode(JSON.self, from: request.httpBody!)["code"]!.text)])
        }
        let first = Session(store: store, transport: transport, sleep: never)
        let second = Session(store: store, transport: transport, sleep: never)
        await first.boot()
        store.failsToSave.value = true
        try await first.connect(to: family, code: "B", name: "Sam")
        store.failsToSave.value = false
        try await second.connect(to: family, code: "C", name: "Sam")
        first.retryStorage()
        #expect(first.storageIssue == .notReplaced && store.content?.cookie == "nl-local=C")
        first.forgetServer()
        #expect(first.storageIssue == nil && store.content?.cookie == "nl-local=C")

        // Nothing newer is in the way once the other sign-in is gone.
        store.failsToSave.value = true
        try await first.connect(to: family, code: "D", name: "Sam")
        store.failsToSave.value = false
        second.forgetServer()
        first.retryStorage()
        #expect(first.storageIssue == nil && store.content?.cookie == "nl-local=D")
        first.suspend()
    }

    /// Boot read family A. The store can't be read any more when family B is paired.
    @Test func whatBootReadIsRememberedThroughReadFailures() async throws {
        for forgets in [false, true] {
            let store = FaultyStore()
            try store.save(signedIn)
            let session = Session(store: store, transport: pairing(), sleep: never)
            await session.boot()
            store.failsToLoad.value = true
            try await session.connect(to: family, code: "B", name: "Sam")
            #expect(session.phase == .live && session.storageIssue == .notReplaced && store.content == signedIn)
            if forgets {
                session.forgetServer()
                #expect(session.storageIssue == .notRemoved)
            }
            store.failsToLoad.value = false
            session.retryStorage()
            #expect(session.storageIssue == nil && store.content?.cookie == (forgets ? nil : "nl-local=B"))
            session.suspend()
        }
    }

    /// A transport on which the code is also the new cookie.
    private func pairing() -> FakeTransport {
        FakeTransport { request in
            guard request.url!.path().hasSuffix("/join") else { return .init(body: stateJSON(revision: 1)) }
            return .init(headers: ["Set-Cookie": "nl-local=" + (try JSONDecoder().decode(JSON.self, from: request.httpBody!)["code"]!.text)])
        }
    }

    /// A session that was told to forget a sign-in it could neither read nor remove.
    private func forgetful(_ store: FaultyStore) async throws -> Session {
        try store.save(signedIn)
        store.failsToLoad.value = true
        store.failsToClear.value = true
        let session = Session(store: store, transport: pairing(), sleep: never)
        #expect(await session.boot() == .boot)
        session.forgetServer()
        #expect(session.phase == .welcome && session.storageIssue == .notRemoved)
        return session
    }

    @Test func aSignInThatCannotBeReadCanStillBeForgotten() async throws {
        let store = FaultyStore()
        try store.save(signedIn)
        store.failsToLoad.value = true
        let session = Session(store: store, transport: pairing(), sleep: never)
        await session.boot()
        session.forgetServer()
        #expect(session.phase == .welcome && session.storageIssue == nil && store.content == nil)
    }

    @Test func anUnreadSignInNeverCostsANewerOne() async throws {
        let store = FaultyStore()
        let first = try await forgetful(store)
        try await first.connect(to: family, code: "B", name: "Sam")
        store.failsToLoad.value = false
        store.failsToClear.value = false
        let second = Session(store: store, transport: pairing(), sleep: never)
        try await second.connect(to: family, code: "C", name: "Sam")
        #expect(store.content?.cookie == "nl-local=C")
        first.retryStorage()
        #expect(first.storageIssue == .notReplaced && store.content?.cookie == "nl-local=C")
        first.forgetServer()
        first.retryStorage()
        #expect(first.storageIssue == .notRemoved && store.content?.cookie == "nl-local=C")
        // An empty store proves that nothing is left to remove.
        second.forgetServer()
        first.retryStorage()
        #expect(first.storageIssue == nil && store.content == nil)
    }

    @Test func anUnreadSignInStaysClosedUntilAnotherReplacesIt() async throws {
        let store = FaultyStore()
        let session = try await forgetful(store)
        store.failsToLoad.value = false
        store.failsToClear.value = false
        #expect(await session.boot() == .welcome)
        #expect(session.storageIssue == .notRemoved)
        try await session.connect(to: family, code: "B", name: "Sam")
        #expect(session.phase == .live && session.storageIssue == nil && store.content?.cookie == "nl-local=B")
        session.suspend()
    }

    @Test func aRefusedStreamEndsTheSessionAtOnce() async throws {
        let store = FaultyStore()
        try store.save(signedIn)
        store.failsToClear.value = true
        let transport = FakeTransport { _ in .init(body: stateJSON(revision: 1)) }
        let session = Session(store: store, transport: transport, sleep: never)
        var resets = 0
        session.onReset = { resets += 1 }
        await session.boot()
        #expect(await eventually { transport.streams.count == 1 })
        transport.streams[0].finish(throwing: RequestError(message: "Pair this device to view your family journal.", status: 401))
        #expect(await eventually { session.phase == .welcome })
        #expect(session.state == nil && resets == 1 && session.storageIssue == .notRemoved)
        #expect(transport.requests.count == 1)
    }

    @Test func eachSignInHasItsOwnID() async throws {
        store.save(signedIn)
        let session = Session(store: store, transport: FakeTransport { _ in .init() }, now: { 1_793_647_230_000 })
        #expect(session.signInID == nil)
        await session.boot()
        let first = try #require(session.signInID)
        #expect(!first.contains(signedIn.cookie) && first.count == 32)
        let other = Credentials(address: signedIn.address, cookie: signedIn.cookie + "x")
        #expect(other.fingerprint != first && signedIn.fingerprint == first)
    }

    @Test func signingOutClosesTheJournalBeforeTellingTheApp() async throws {
        let (session, _) = await live(Box(1))
        var seen: [Bool] = []
        session.onReset = { seen.append(session.state == nil && session.phase != .live && session.phase != .demo) }
        try await session.logout()
        session.startDemo()
        seen = []
        try await session.logout()
        #expect(seen == [true])
        await session.boot()
        store.save(signedIn)
        await session.boot()
        seen = []
        try await session.logout()
        #expect(seen == [true])
    }

    @Test func theDemoChecksTheProfile() async throws {
        let session = Session(store: store, transport: FakeTransport { _ in .init() }, now: { 1_793_647_230_000 })
        session.startDemo(calendar: Fixture.calendar)
        await #expect(throws: UserError("Enter a baby name.")) { try await session.updateBaby(Baby(name: " ", birthDate: "2026-09-20", units: .us)) }
        await #expect(throws: UserError("Enter a valid birth date.")) { try await session.updateBaby(Baby(name: "Robin", birthDate: "2027-01-01", units: .us)) }
        #expect(session.state?.baby.name == "Riley")
    }

    @Test func aLateBackgroundLaunchReportsNothing() async {
        store.save(signedIn)
        let gate = Gate()
        let transport = FakeTransport { _ in
            await gate.wait()
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport)
        let background = Task { await session.backgroundRefresh() }
        #expect(await eventually { transport.requests.count == 1 })
        session.forgetServer()
        gate.open()
        #expect(await background.value == nil)
        #expect(session.phase == .welcome && session.state == nil && store.load() == nil)
    }

    // MARK: Live updates

    @Test func aBrokenStreamRefreshesAndReconnectsMoreSlowly() async {
        let delays = Box<[Duration]>([])
        let revision = Box(1)
        let (session, transport) = await live(revision) { duration in
            if duration == .seconds(20) { try await never(duration) }
            delays.value.append(duration)
        }
        revision.value = 2
        for attempt in 1...5 {
            // The server sends a revision on every connect, so that alone doesn't make a connection good.
            transport.streams[attempt - 1].yield("2")
            transport.streams[attempt - 1].finish(throwing: URLError(.networkConnectionLost))
            #expect(await eventually { transport.streams.count == attempt + 1 })
        }
        #expect(delays.value == [1, 2, 4, 8, 16].map { .seconds($0) })
        #expect(session.state?.revision == 2 && session.connected)
        session.suspend()
    }

    @Test func aSteadyStreamReconnectsQuickly() async {
        store.save(signedIn)
        let delays = Box<[Duration]>([])
        let time = Box(0)
        let transport = FakeTransport { _ in .init(body: stateJSON(revision: 1)) }
        let session = Session(store: store, transport: transport, now: { time.value }, sleep: { duration in
            if duration == .seconds(20) { try await never(duration) }
            delays.value.append(duration)
        })
        await session.boot()
        for (attempt, uptime) in [0, 19_999, 20_000, 0].enumerated() {
            #expect(await eventually { transport.streams.count == attempt + 1 })
            transport.streams[attempt].yield("0")
            #expect(await eventually { transport.requests.count { $0.url!.path().hasSuffix("/state") } == 2 + 2 * attempt })
            time.value += uptime
            transport.streams[attempt].finish()
        }
        #expect(await eventually { delays.value.count == 4 })
        #expect(delays.value == [1, 2, 1, 2].map { .seconds($0) })
        session.suspend()
    }

    /// Each connection ends right after its first event, while the fetch that event caused takes 21 seconds.
    @Test func aSlowFetchDoesNotMakeAConnectionLookSteady() async {
        store.save(signedIn)
        let delays = Box<[Duration]>([])
        let time = Box(0)
        let gate = Box<Gate?>(nil)
        let transport = FakeTransport { _ in
            await gate.value?.wait()
            return .init(body: stateJSON(revision: 1))
        }
        let session = Session(store: store, transport: transport, now: { time.value }, sleep: { duration in
            if duration == .seconds(20) { try await never(duration) }
            delays.value.append(duration)
        })
        await session.boot()
        for attempt in 0..<4 {
            #expect(await eventually { transport.streams.count == attempt + 1 })
            let fetch = Gate()
            gate.value = fetch
            let sent = transport.requests.count
            transport.streams[attempt].yield("2")
            transport.streams[attempt].finish()
            #expect(await eventually { transport.requests.count > sent && !session.connected })
            time.value += 21_000
            fetch.open()
            #expect(await eventually { delays.value.count == attempt + 1 })
        }
        #expect(delays.value == [1, 2, 4, 8].map { .seconds($0) })
        session.suspend()
    }

    @Test func aBurstOfAnnouncementsNeedsOneFetch() async {
        store.save(signedIn)
        let gate = Gate()
        let slow = Box(false)
        let transport = FakeTransport { _ in
            if slow.value { await gate.wait() }
            return .init(body: stateJSON(revision: slow.value ? 50 : 1))
        }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        #expect(await eventually { transport.streams.count == 1 })
        slow.value = true
        for announced in 2...50 { transport.streams[0].yield("\(announced)") }
        transport.streams[0].finish()
        // Everything has been read once the end is noticed.
        #expect(await eventually { !session.connected })
        gate.open()
        #expect(await eventually { session.state?.revision == 50 })
        try? await Task.sleep(for: .milliseconds(20))
        #expect(transport.requests.count == 3, "The first load, one for the burst and one for the lost connection")
        session.suspend()
    }

    /// The stream stays open and says nothing more, so only the clock can fetch what is missing.
    @Test(arguments: ["fails", "is old"]) func anAnnouncedChangeIsFetchedUntilItArrives(reply: String) async {
        store.save(signedIn)
        let ticks = AsyncStream.makeStream(of: Void.self)
        let iterator = Box(ticks.stream)
        let healthy = Box(true)
        let revision = Box(1)
        let transport = FakeTransport { _ in
            if !healthy.value && reply == "fails" { throw URLError(.timedOut) }
            return .init(body: stateJSON(revision: healthy.value ? revision.value : 1))
        }
        let session = Session(store: store, transport: transport, sleep: { _ in for await _ in iterator.value { return } })
        await session.boot()
        #expect(await eventually { transport.streams.count == 1 })
        healthy.value = false
        revision.value = 2
        transport.streams[0].yield("2")
        #expect(await eventually { transport.requests.count == 2 })
        ticks.continuation.yield()
        #expect(await eventually { transport.requests.count == 3 })
        #expect(session.state?.revision == 1)
        healthy.value = true
        ticks.continuation.yield()
        #expect(await eventually { session.state?.revision == 2 && session.connected })
        // Caught up, so the clock has nothing left to do.
        ticks.continuation.yield()
        try? await Task.sleep(for: .milliseconds(20))
        #expect(transport.requests.count == 4)
        session.suspend()
    }

    @Test func anEqualRevisionKeepsTheStateAndRedrawsNothing() async {
        store.save(signedIn)
        let name = Box("Riley")
        let transport = FakeTransport { _ in .init(body: stateJSON(revision: 1, name: name.value)) }
        let session = Session(store: store, transport: transport, sleep: never)
        await session.boot()
        name.value = "A copy that is not worth comparing"
        let changed = Box(false)
        withObservationTracking {
            _ = (session.state, session.connected, session.error, session.phase)
        } onChange: { changed.value = true }
        await session.refresh()
        #expect(transport.requests.count == 2 && session.state?.baby.name == "Riley")
        #expect(!changed.value)
        session.suspend()
    }

    @Test func aSilentStreamFallsBackToRefreshing() async {
        let ticks = AsyncStream.makeStream(of: Void.self)
        let iterator = Box(ticks.stream)
        let revision = Box(1)
        let (session, _) = await live(revision) { _ in for await _ in iterator.value { return } }
        revision.value = 2
        ticks.continuation.yield()
        #expect(await eventually { session.state?.revision == 2 })
        session.suspend()
    }

    @Test func theBackgroundClosesTheStreamAndReturningRefreshes() async {
        let revision = Box(1)
        let (session, transport) = await live(revision)
        session.suspend()
        #expect(await eventually { transport.closedStreams == 1 })
        #expect(session.phase == .live && session.error.isEmpty)
        revision.value = 2
        #expect(await session.backgroundRefresh()?.revision == 2)
        #expect(transport.streams.count == 1)
        revision.value = 3
        session.resume()
        #expect(await eventually { transport.streams.count == 2 && session.state?.revision == 3 })
        session.suspend()
    }

    @Test func aBackgroundLaunchOpensNoStream() async throws {
        store.save(signedIn)
        let transport = FakeTransport { _ in .init(body: stateJSON(revision: 1)) }
        let session = Session(store: store, transport: transport, sleep: never)
        #expect(await session.backgroundRefresh()?.revision == 1)
        try await Task.sleep(for: .milliseconds(20))
        #expect(transport.streams.isEmpty)
        session.resume()
        #expect(await eventually { transport.streams.count == 1 })
        session.suspend()
    }

    @Test func anUnreachableServerPausesUpdates() async {
        store.save(signedIn)
        let online = Box(true)
        let session = Session(store: store, transport: FakeTransport { _ in
            guard online.value else { throw URLError(.notConnectedToInternet) }
            return .init(body: stateJSON(revision: 1))
        }, sleep: never)
        await session.boot()
        online.value = false
        await session.refresh()
        #expect(!session.connected && !session.error.isEmpty && session.state != nil)
        #expect(await session.backgroundRefresh() == nil)
        online.value = true
        await session.refresh()
        #expect(session.connected && session.error.isEmpty)
        session.suspend()
    }

    // MARK: Journal

    @Test func writesUseTheVersionTheFormOpenedWith() async throws {
        let (session, transport) = await live(Box(1))
        let entry = makeEntry(.note, id: "e1", start: 5, version: 3) { $0.note = "Hello" }
        try await session.saveEntry(LogEntryInput(entry.fields))
        try await session.saveEntry(LogEntryInput(entry.fields, photo: .remove), previous: entry)
        try await session.saveEntry(LogEntryInput(entry.fields), previous: entry, remove: true)
        let writes = transport.requests.filter { $0.httpMethod != "GET" }
        #expect(writes.map { $0.httpMethod! + " " + $0.url!.path() } == [
            "POST /api/nl/entries", "PUT /api/nl/entries/e1", "DELETE /api/nl/entries/e1",
        ])
        let fields: [String: JSON] = ["id": .string("e1"), "kind": .string("note"), "start": .number(5), "note": .string("Hello")]
        let bodies = try writes.map { try JSONDecoder().decode(JSON.self, from: $0.httpBody!) }
        #expect(bodies == [
            .object(fields), .object(fields.merging(["version": .number(3), "photo": .null]) { $1 }), .object(["version": .number(3)]),
        ])
        session.suspend()
    }

    @Test func photosAreCachedPerVersionUntilSignOut() async throws {
        let (session, transport) = await live(Box(1))
        func fetches() -> Int { transport.requests.count { $0.url!.path().hasSuffix("/photo") } }
        var entry = makeEntry(.note, id: "e1", start: 5, hasPhoto: true)
        for _ in 0..<3 { _ = try await session.photo(for: entry) }
        #expect(fetches() == 1)
        #expect(transport.requests.last?.url?.path() == "/api/nl/entries/e1/photo")
        entry.version = 2
        _ = try await session.photo(for: entry)
        #expect(fetches() == 2)
        await session.boot()
        _ = try await session.photo(for: entry)
        #expect(fetches() == 3)
        session.suspend()
    }
}
