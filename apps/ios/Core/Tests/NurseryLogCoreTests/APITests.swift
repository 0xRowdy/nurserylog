import Foundation
import Network
import Testing
@testable import NurseryLogCore

@Suite struct APITests {
    @Test func addresses() {
        #expect(ServerAddress("https://Family.Example:443/")?.origin == "https://family.example")
        #expect(ServerAddress("http://localhost:80")?.origin == "http://localhost")
        #expect(ServerAddress("https://family.example:9443")?.host == "family.example:9443")
        #expect(ServerAddress(" Nas.tail1234.ts.net/\n")?.origin == "https://nas.tail1234.ts.net")
        #expect(ServerAddress("family.example:9443")?.origin == "https://family.example:9443")
        #expect(ServerAddress("HTTP://127.0.0.1:9190/")?.origin == "http://127.0.0.1:9190")
        #expect(ServerAddress("bücher.example")?.origin == "https://xn--bcher-kva.example")
        for text in [
            "", "https://", "sam@family.example", "family.example/app", "javascript:alert(1)", "http://family.example", "http://localhost.example", "http://127.0.0.1@family.example",
            "https://family.example:0", "https://family.example:65536", "https://family.example:99999999999999999999", "https://family.example/app", "https://family.example?x", "https://family.example#x", "ftp://family.example", "https://a b",
        ] { #expect(ServerAddress(text) == nil, "\(text)") }
        #expect(throws: DecodingError.self) { try JSONDecoder().decode(ServerAddress.self, from: Data(#""http://family.example""#.utf8)) }
    }

    @Test func pairingLinksMustMatchExactly() {
        let code = "ABCD-EFGH-JKLM-NP23"
        for text in [
            "https://family.example@other.example/#join=\(code)", "https://family.example/login/#join=\(code)", "HTTPS://family.example/#join=\(code)",
            "https://family.example:443/#join=\(code)", "https://family.example/#join=\(code)&join=\(code)", "https://family.example/#join=\(code) ",
            "https://family.example/#join=\(code)\n", "https://family.example/#demo", "family.example/#join=\(code)", " https://family.example/#join=\(code)",
        ] { #expect(readPairing(text) == nil, "\(text)") }
    }

    @Test func theCookieGoesOnlyToTheJournal() async throws {
        let transport = FakeTransport { _ in .init() }
        let client = APIClient(address: family, cookie: "__Secure-nl=secret", transport: transport)
        struct Done: Decodable {}
        for path in ["state", "status", "setup", "join"] { let _: Done = try await client.request(path) }
        let _: Done = try await client.request("entries/e1", "PUT", ["version": 1])
        let _: Done = try await client.request("logout", "POST")

        let requests = transport.requests
        #expect(requests.map { $0.url!.absoluteString } == [
            "https://family.example/api/nl/state", "https://family.example/api/status", "https://family.example/api/nl/setup",
            "https://family.example/api/nl/join", "https://family.example/api/nl/entries/e1", "https://family.example/api/nl/logout",
        ])
        #expect(requests.map { $0.value(forHTTPHeaderField: "Cookie") } == ["__Secure-nl=secret", nil, nil, nil, "__Secure-nl=secret", "__Secure-nl=secret"])
        #expect(requests.map { $0.value(forHTTPHeaderField: "Origin") } == [nil, nil, nil, nil, "https://family.example", "https://family.example"])
        #expect(requests[4].value(forHTTPHeaderField: "Content-Type") == "application/json")
        #expect(requests[4].httpBody == Data(#"{"version":1}"#.utf8))
        #expect(requests.allSatisfy { $0.timeoutInterval == 30 })
    }

    @Test func pairingKeepsOnlyTheSessionPair() async throws {
        let header = Box("__Secure-nl=a_B-9; Path=/api/nl/; HttpOnly; SameSite=Strict; Max-Age=31536000; Secure")
        let transport = FakeTransport { _ in .init(headers: ["Set-Cookie": header.value]) }
        let client = APIClient(address: family, transport: transport)
        #expect(try await client.pair(code: "C", name: "Sam", baby: nil) == "__Secure-nl=a_B-9")
        header.value = "proxy-nl-local=wrong; Path=/, x__Secure-nl=wrong, nl-local=xyz; Path=/api/nl/"
        let baby = Baby(name: "Riley", birthDate: "2026-01-01", units: .us)
        #expect(try await client.pair(code: "C", name: "Sam", baby: baby) == "nl-local=xyz")
        #expect(transport.requests.map { $0.url!.lastPathComponent } == ["join", "setup"])
        let bodies = try transport.requests.map { try JSONDecoder().decode(JSON.self, from: $0.httpBody!) }
        #expect(bodies[0] == .object(["code": .string("C"), "name": .string("Sam")]))
        #expect(bodies[1]["baby"] == .object(["name": .string("Riley"), "birthDate": .string("2026-01-01"), "units": .string("us")]))
        header.value = "proxy-nl-local=wrong; Path=/"
        await #expect(throws: RequestError.self) { try await client.pair(code: "C", name: "Sam", baby: nil) }
    }

    @Test func errorsReadLikeTheWebApp() async {
        let reply = Box<FakeTransport.Reply?>(nil)
        let client = APIClient(address: family, transport: FakeTransport { _ in
            guard let reply = reply.value else { throw URLError(.notConnectedToInternet) }
            return reply
        })
        func failure() async -> RequestError? {
            do { let _: JournalState = try await client.request("state") } catch { return error as? RequestError }
            return nil
        }
        #expect(await failure() == RequestError(message: "Can’t reach your family server. Check your connection and try again.", status: 0))
        reply.value = .init(status: 409, body: #"{"error":"Someone changed this entry. Reopen it before saving."}"#)
        #expect(await failure() == RequestError(message: "Someone changed this entry. Reopen it before saving.", status: 409))
        let unfinished = "The server could not complete that request. Try again."
        for (status, body) in [(502, "<html>"), (302, ""), (500, "{}"), (200, "<html>")] {
            reply.value = .init(status: status, body: body)
            #expect(await failure() == RequestError(message: unfinished, status: status))
        }
        #expect(errorMessage(URLError(.badURL)) == "Something went wrong. Please try again.")
    }

    @Test func eventsParseByteByByte() {
        func parse(_ text: String) -> [String] {
            var parser = EventParser()
            return text.utf8.compactMap { parser.push($0) }
        }
        #expect(parse("data: 4\n\n: keepalive\n\ndata: 5\n\n") == ["4", "5"])
        #expect(parse("data:4\r\n\r\n") == ["4"])
        #expect(parse("event: update\nid: 1\ndata: a\ndata:  é\n\n") == ["a\n é"])
        #expect(parse("data: 4\n") == [])
        #expect(parse("\n\n\n") == [])
    }

    /// Answers each loopback connection with the bytes for its request, to test the real URLSession.
    private func serve(_ answer: @escaping @Sendable (String) -> String) async throws -> (listener: NWListener, address: ServerAddress) {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let listener = try NWListener(using: parameters)
        let queue = DispatchQueue(label: "test-server")
        listener.newConnectionHandler = { connection in
            connection.start(queue: queue)
            connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { data, _, _, _ in
                let reply = answer(String(decoding: data ?? Data(), as: UTF8.self))
                connection.send(content: Data(reply.utf8), contentContext: .finalMessage, completion: .contentProcessed { _ in connection.cancel() })
            }
        }
        let (states, continuation) = AsyncStream.makeStream(of: NWListener.State.self)
        listener.stateUpdateHandler = { continuation.yield($0) }
        listener.start(queue: queue)
        for await state in states where state == .ready { break }
        return (listener, ServerAddress("http://127.0.0.1:\(listener.port!.rawValue)")!)
    }

    @Test(.timeLimit(.minutes(1))) func theRealTransportStoresNoCookiesAndFollowsNoRedirects() async throws {
        let seen = Box<[String]>([])
        let (listener, address) = try await serve { request in
            seen.value.append(request)
            let extra = request.contains("/moved") ? "302 Found\r\nLocation: /api/nl/elsewhere" : "200 OK"
            return "HTTP/1.1 \(extra)\r\nSet-Cookie: nl-local=fresh; Path=/\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}"
        }
        defer { listener.cancel() }
        let transport = URLSessionTransport()
        let base = address.url
        let (_, first) = try await transport.data(for: URLRequest(url: base.appending(path: "one")))
        #expect(first.value(forHTTPHeaderField: "Set-Cookie") == "nl-local=fresh; Path=/")
        let (_, moved) = try await transport.data(for: URLRequest(url: base.appending(path: "moved")))
        #expect(moved.statusCode == 302)
        var own = URLRequest(url: base.appending(path: "two"))
        own.setValue("nl-local=mine", forHTTPHeaderField: "Cookie")
        _ = try await transport.data(for: own)
        #expect(seen.value.count == 3)
        #expect(seen.value.map { $0.contains("Cookie:") } == [false, false, true])
        #expect(seen.value.last?.contains("Cookie: nl-local=mine\r\n") == true)
    }

    @Test(.timeLimit(.minutes(1))) func theRealTransportStreamsEvents() async throws {
        let (listener, address) = try await serve { request in
            request.contains("/stream")
                ? "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\ndata: 7\n\n: keepalive\n\ndata: 8\n\n"
                : "HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        }
        defer { listener.cancel() }
        let transport = URLSessionTransport()
        var events: [String] = []
        for try await event in transport.events(for: URLRequest(url: address.url.appending(path: "stream"))) { events.append(event) }
        #expect(events == ["7", "8"])
        await #expect { for try await _ in transport.events(for: URLRequest(url: address.url.appending(path: "refused"))) {} } throws: {
            ($0 as? RequestError)?.status == 401
        }
    }

    @MainActor @Test func aReleasedTransportFreesItsSession() async {
        weak var session: URLSession?
        do {
            let transport = URLSessionTransport()
            session = transport.session
            #expect(session != nil)
        }
        #expect(await eventually { session == nil })
    }
}
