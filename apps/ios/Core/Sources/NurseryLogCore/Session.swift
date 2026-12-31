// Ported from src/session.ts, without importing.
import Foundation
import Observation

/// The signed-in journal, or the demo family. Views read its properties and call its methods.
@MainActor @Observable
public final class Session {
    public enum Phase: Sendable { case boot, welcome, live, demo }

    public private(set) var phase = Phase.boot
    /// Present while `phase` is `live` or `demo`.
    public private(set) var state: JournalState?
    /// Whether the last contact with the server worked. Always false in the demo.
    public private(set) var connected = false
    /// Why updates are paused or the first connection failed. Empty when all is well.
    public private(set) var error = ""
    /// The server of the current sign-in.
    public var address: ServerAddress? { credentials?.address }
    /// Changes with every sign-in. Store it beside whatever must not reach another one. Nil while signed out.
    public var signInID: String? { credentials?.fingerprint }

    /// A change to the stored sign-in that hasn't worked yet.
    public enum StorageIssue: Sendable {
        /// Signed in, but only until the app closes.
        case notSaved
        /// The same, while the sign-in it should replace is still stored.
        case notReplaced
        /// Signed out on screen, but the next launch could open the journal again.
        case notRemoved

        public var message: String {
            switch self {
            case .notSaved: "You’re signed in, but this device couldn’t save it. Try again before you close the app, or you’ll need a new code."
            case .notReplaced: StorageIssue.notSaved.message + " An earlier family on this device could open instead."
            case .notRemoved: "This device couldn’t remove your saved sign-in. The journal could open again the next time you start the app."
            }
        }
    }

    /// Show its message with a button for `retryStorage()`, in any phase.
    public var storageIssue: StorageIssue? {
        guard unsaved != nil else { return unremoved.isEmpty ? nil : .notRemoved }
        return stored == nil && unremoved.isEmpty ? .notSaved : .notReplaced
    }

    /// Runs after a sign-out, an expired sign-in (also one found by `boot`), a demo start, or pairing with another family.
    /// The journal is already gone. Close sheets, cancel reminders and forget the `UpdateDigest` here.
    @ObservationIgnored public var onReset: (() -> Void)?

    private var credentials: Credentials?
    private var unsaved: Credentials?
    /// Sign-ins that still have to leave the store. Nil stands for one that could not be read, so only an empty store proves it gone.
    private var unremoved: Set<Credentials?> = []
    /// What the store held when it could last be read or written. It is an older sign-in while `unsaved` waits to replace it.
    private var stored: Credentials?
    @ObservationIgnored private var demo: DemoFamily?
    // Every sign-in, sign-out and demo start gets a new generation. Work that began in an older one changes nothing.
    @ObservationIgnored private var generation = 0
    /// Whether the app is in the foreground. Nil until `resume` or `suspend` says so.
    @ObservationIgnored private var active: Bool?
    /// Those who wait for the `boot` in flight. Nil without one.
    @ObservationIgnored private var booting: [AsyncStream<Never>.Continuation]?
    /// Whether `boot` ended without an answer from the server.
    @ObservationIgnored private var stalled = false
    @ObservationIgnored private var streaming = false
    /// The last revision the live stream sent.
    @ObservationIgnored private var announced: Int?
    @ObservationIgnored private var follower: Task<Void, Never>?
    @ObservationIgnored private let photos = NSCache<NSString, NSData>()

    private let store: any CredentialStore
    private let transport: any Transport
    private let now: @Sendable () -> Milliseconds
    private let sleep: @Sendable (Duration) async throws -> Void

    private struct Done: Decodable {}
    private struct Switch: Encodable { let enabled: Bool }
    private struct Version: Encodable { let version: Int }

    public init(
        store: any CredentialStore = KeychainStore(), transport: any Transport = URLSessionTransport(),
        now: @escaping @Sendable () -> Milliseconds = { Date.now.ms },
        sleep: @escaping @Sendable (Duration) async throws -> Void = { try await Task.sleep(for: $0) }
    ) {
        self.store = store
        self.transport = transport
        self.now = now
        self.sleep = sleep
        photos.totalCostLimit = 32 << 20
    }

    // MARK: Signing in and out

    /// Opens the stored sign-in, or Welcome without one. Stays in `boot` with `error` set when the server can't be reached.
    @discardableResult
    public func boot() async -> Phase {
        detach(to: .boot)
        let at = generation
        booting = []
        defer { if generation == at { endBoot() } }
        retryStorage()
        let credentials: Credentials?
        do {
            if unsaved == nil && unremoved.isEmpty { stored = try store.load() }
            // A stored sign-in that should be gone must not open the journal again.
            credentials = unsaved ?? (unremoved.isEmpty ? stored : nil)
        } catch {
            stall(error)
            return phase
        }
        if let credentials { try? await open(credentials) } else { phase = .welcome }
        return phase
    }

    /// Asks a server whether it still needs its first caregiver. Sends no code and no cookie.
    public func needsSetup(at address: ServerAddress) async throws -> Bool {
        struct Status: Decodable { let setup: Bool }
        let status: Status = try await APIClient(address: address, transport: transport).request("status")
        return status.setup
    }

    /// Redeems a code and opens the journal. Pass `baby` to set up a new server, and nil to join.
    /// Once the code is spent this no longer throws for a failed first load. It moves to `boot`, where Retry works without a code.
    public func connect(to address: ServerAddress, code: String, name: String, baby: Baby? = nil) async throws {
        let baby = try baby.map { try babyProfile($0, now: now()) }
        let wasOpen = state != nil
        detach(to: .welcome)
        if wasOpen { onReset?() }
        let at = generation
        let cookie = try await APIClient(address: address, transport: transport).pair(code: code, name: name, baby: baby)
        guard generation == at else { throw CancellationError() }
        let credentials = Credentials(address: address, cookie: cookie)
        // Know what this one replaces. If it can't be saved, signing out has to remove both.
        do { stored = try store.load() } catch {}
        unsaved = credentials
        retryStorage()
        do {
            try await open(credentials)
        } catch {
            guard generation == at, phase == .boot else { throw error }
        }
    }

    private func open(_ credentials: Credentials) async throws {
        self.credentials = credentials
        let at = generation
        do {
            let next: JournalState = try await APIClient(credentials, transport).request("state")
            guard generation == at, !Task.isCancelled else { throw CancellationError() }
            state = next
            connected = true
            phase = .live
            if active != false { follow(refreshing: false) }
        } catch {
            guard generation == at else { throw CancellationError() }
            if (error as? RequestError)?.status == 401 { signOut() } else { stall(error) }
            throw error
        }
    }

    /// Stays in `boot` until Retry or `resume`. A stopped task is not a failure: it shows no error, and starts over at once in the foreground.
    private func stall(_ error: any Error) {
        phase = .boot
        stalled = true
        if !(error is CancellationError) {
            self.error = errorMessage(error)
        } else if active != false {
            restart()
        }
    }

    private func endBoot() {
        booting?.forEach { $0.finish() }
        booting = nil
    }

    private func restart() {
        stalled = false
        let at = generation
        // A demo or another sign-in can start before this task runs.
        Task { if generation == at { await boot() } }
    }

    public func startDemo(calendar: Calendar = .current) {
        detach(to: .demo)
        demo = DemoFamily(now: now(), calendar)
        state = demo?.state
        onReset?()
    }

    /// Signs out, or leaves the demo. Throws and stays signed in when the server can't be reached.
    public func logout() async throws {
        if demo != nil {
            detach(to: .boot)
            onReset?()
            await boot()
        } else {
            let _: Done = try await request("logout", "POST")
            signOut()
        }
    }

    /// Forgets the sign-in without telling the server, for a server that no longer answers. Check `storageIssue` afterwards.
    public func forgetServer() { signOut() }

    /// Tries again to save or remove the stored sign-in. A code is never sent twice, and a newer sign-in from elsewhere stays.
    public func retryStorage() {
        if let unsaved {
            do {
                let current = try store.load()
                guard current == nil || current == unsaved || current == stored || unremoved.contains(current) else { return }
                try store.save(unsaved)
            } catch { return }
            stored = unsaved
            self.unsaved = nil
            // Saving replaced whatever could not be removed.
            unremoved = []
        } else if !unremoved.isEmpty {
            removeFromStore()
        }
    }

    // Each sign-in is removed only if it is the one in the store, so a newer one from elsewhere stays.
    private func removeFromStore() {
        unremoved = unremoved.filter { target in
            do {
                guard let target else { return try store.load() != nil }
                try store.clear(target)
                return false
            } catch { return true }
        }
        if unremoved.isEmpty { stored = nil }
    }

    private func signOut() {
        let leaving = credentials
        detach(to: .welcome)
        onReset?()
        unsaved = nil
        // `stored` differs from the current sign-in when that one could not be saved over it.
        unremoved.formUnion([leaving, stored].filter { $0 != nil })
        if unremoved.isEmpty {
            do {
                unremoved = try store.load().map { [$0] } ?? []
            } catch {
                // Only here, where the caregiver asks for it, may a sign-in go without being read.
                unremoved = (try? store.clear(nil)) == nil ? [nil] : []
            }
        }
        removeFromStore()
    }

    private func detach(to next: Phase) {
        generation += 1
        follower?.cancel()
        follower = nil
        endBoot()
        stalled = false
        credentials = nil
        demo = nil
        photos.removeAllObjects()
        phase = next
        state = nil
        connected = false
        error = ""
    }

    // MARK: Live updates

    /// Closes the live stream. Call it when the app enters the background.
    public func suspend() {
        active = false
        follower?.cancel()
        follower = nil
    }

    /// Refreshes and reopens the live stream, or starts a `boot` that failed or was stopped again.
    /// Call it when the app becomes active or the network returns.
    public func resume() {
        active = true
        retryStorage()
        if phase == .live {
            follow(refreshing: true)
        } else if stalled {
            restart()
        }
    }

    public func refresh() async { await reload() }

    /// Fetches the journal for a background task, without a live stream.
    /// Returns nil unless the fetch worked and the sign-in is still current, so nil means schedule and post nothing.
    public func backgroundRefresh() async -> JournalState? {
        if phase == .boot {
            var at = generation
            if booting != nil {
                // Wait for the boot in flight. Starting another one would throw its answer away.
                let (done, end) = AsyncStream.makeStream(of: Never.self)
                booting?.append(end)
                for await _ in done {}
            } else {
                // A launch in the background has no scene to say so.
                active = active ?? false
                at += 1
                await boot()
            }
            return phase == .live && generation == at && !Task.isCancelled ? state : nil
        }
        return await reload() ? state : nil
    }

    @discardableResult
    private func reload() async -> Bool {
        guard phase == .live else { return false }
        let at = generation
        do {
            let next: JournalState = try await request("state")
            // A slow, older response never replaces newer entries, and an equal one would only redraw them.
            if let state, next.revision > state.revision { self.state = next }
            connected = true
            error = ""
            return true
        } catch {
            if generation == at && !(error is CancellationError) {
                connected = false
                self.error = errorMessage(error)
            }
            return false
        }
    }

    private func follow(refreshing: Bool) {
        follower?.cancel()
        streaming = false
        announced = nil
        // Holds one signal at most, so announcements that arrive during a fetch need one more request, not one each.
        let (changes, signal) = AsyncStream.makeStream(of: Void.self, bufferingPolicy: .bufferingNewest(1))
        follower = Task {
            async let first: Void = refreshing ? refresh() : ()
            async let stream: Void = readStream(signal)
            async let fetches: Void = fetch(changes)
            async let fallback: Void = catchUp()
            _ = await (first, stream, fetches, fallback)
        }
    }

    private func fetch(_ changes: AsyncStream<Void>) async {
        for await _ in changes where announced != state?.revision { await refresh() }
    }

    // Never waits for a fetch while the stream is open. Otherwise it would notice the end late and take the connection for a steady one.
    private func readStream(_ changed: AsyncStream<Void>.Continuation) async {
        var delay = 1
        while !Task.isCancelled, let credentials {
            var opened: Milliseconds?
            do {
                for try await event in APIClient(credentials, transport).events() {
                    if Task.isCancelled { return }
                    opened = opened ?? now()
                    streaming = true
                    announced = Int(event)
                    if announced == state?.revision {
                        connected = true
                        error = ""
                    } else {
                        changed.yield()
                    }
                }
            } catch let error as RequestError where error.status == 401 {
                if !Task.isCancelled { signOut() }
                return
            } catch {}
            if Task.isCancelled { return }
            // The server sends a revision on every connect, so only time tells a steady connection from one that keeps dropping.
            if let opened, now() - opened >= 20_000 { delay = 1 }
            streaming = false
            connected = false
            await refresh()
            try? await sleep(.seconds(delay))
            delay = min(delay * 2, 20)
        }
    }

    // Catches up while a proxy holds the stream back, after a failed refresh, and until an announced change has arrived.
    private func catchUp() async {
        while (try? await sleep(.seconds(20))) != nil, !Task.isCancelled {
            if !streaming || !connected || announced ?? 0 > state?.revision ?? 0 { await refresh() }
        }
    }

    // MARK: Journal

    /// Creates an entry, or changes or removes `previous`. Pass the entry the form opened with, so a newer version is refused.
    public func saveEntry(_ input: LogEntryInput, previous: Entry? = nil, remove: Bool = false) async throws {
        if demo != nil {
            if remove { demo?.remove(input.id) } else { try demo?.save(input, previous: previous) }
            state = demo?.state
            return
        }
        struct Update: Encodable {
            let input: LogEntryInput
            let version: Version

            func encode(to encoder: any Encoder) throws {
                try input.encode(to: encoder)
                try version.encode(to: encoder)
            }
        }
        let path = "entries/" + input.id
        switch previous {
        case let previous? where remove: try await change(path, "DELETE", Version(version: previous.version))
        case let previous?: try await change(path, "PUT", Update(input: input, version: Version(version: previous.version)))
        case nil: try await change("entries", "POST", input)
        }
    }

    /// The JPEG of an entry whose `hasPhoto` is true.
    public func photo(for entry: Entry) async throws -> Data {
        if let demo {
            guard let photo = demo.photos[entry.id] else { throw UserError("Photo not found.") }
            return photo
        }
        let key = "\(entry.id) \(entry.version)" as NSString
        if let photo = photos.object(forKey: key) { return photo as Data }
        let photo = try await authorized { try await $0.photo(entry.id) }
        photos.setObject(photo as NSData, forKey: key, cost: photo.count)
        return photo
    }

    // MARK: Family

    public func updateBaby(_ baby: Baby) async throws {
        let baby = try babyProfile(baby, now: now())
        if demo != nil {
            demo?.updateBaby(baby)
            state = demo?.state
            return
        }
        try await change("baby", "PUT", baby)
    }

    public func setNewborn(_ enabled: Bool) async throws {
        if demo != nil {
            demo?.setNewborn(enabled)
            state = demo?.state
            return
        }
        try await change("newborn", "PUT", Switch(enabled: enabled))
    }

    /// Creates a one-time code for another device of this caregiver, or for a new caregiver.
    public func invite(device: Bool) async throws -> Invite {
        struct Request: Encodable { let device: Bool }
        return try await request("invites", "POST", Request(device: device))
    }

    public func revokeMember(_ id: String) async throws {
        try await change("members/" + id, "DELETE")
    }

    public func backupStatus() async throws -> BackupStatus { try await request("backups") }

    /// Backs up now. After an error, `backupStatus()` tells what went wrong.
    public func runBackup() async throws -> BackupStatus { try await request("backups", "POST") }

    // MARK: Requests

    /// Sends a change and shows its result. Throws when the sign-in ended before both were done.
    private func change(_ path: String, _ method: String, _ body: (any Encodable & Sendable)? = nil) async throws {
        let at = generation
        let _: Done = try await request(path, method, body)
        await refresh()
        guard generation == at, !Task.isCancelled else { throw CancellationError() }
    }

    private func request<T: Decodable & Sendable>(
        _ path: String, _ method: String = "GET", _ body: (any Encodable & Sendable)? = nil
    ) async throws -> T {
        try await authorized { try await $0.request(path, method, body) }
    }

    /// Runs a request for the current sign-in. A reply that arrives after a sign-out or a cancellation is thrown away.
    private func authorized<T: Sendable>(_ call: @Sendable (APIClient) async throws -> T) async throws -> T {
        guard phase == .live, let credentials else { throw UserError("Connect to your family server first.") }
        let at = generation
        do {
            let reply = try await call(APIClient(credentials, transport))
            guard generation == at, !Task.isCancelled else { throw CancellationError() }
            return reply
        } catch {
            guard generation == at else { throw CancellationError() }
            if (error as? RequestError)?.status == 401 { signOut() }
            throw error
        }
    }
}
