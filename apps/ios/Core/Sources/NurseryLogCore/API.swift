// Ported from src/api.ts.
import Foundation

public struct RequestError: LocalizedError, Equatable, Sendable {
    public let message: String
    /// The HTTP status, or 0 when the server could not be reached.
    public let status: Int

    public var errorDescription: String? { message }
}

/// A problem found on the device, worded for the caregiver.
public struct UserError: LocalizedError, Equatable, Sendable {
    public let message: String

    public init(_ message: String) { self.message = message }

    public var errorDescription: String? { message }
}

/// The text to show for any error. TypeScript calls this `message`.
public func errorMessage(_ error: any Error) -> String {
    switch error {
    case let error as RequestError: error.message
    case let error as UserError: error.message
    default: "Something went wrong. Please try again."
    }
}

/// Moves bytes. Tests replace it with a fake.
public protocol Transport: Sendable {
    func data(for request: URLRequest) async throws -> (Data, HTTPURLResponse)
    /// The data of each server-sent event. Throws a `RequestError` with the status when the server refuses the stream.
    func events(for request: URLRequest) -> AsyncThrowingStream<String, any Error>
}

/// Talks to one server. The cookie goes only to that origin's `/api/nl/`, never with a pairing or status request.
struct APIClient: Sendable {
    let address: ServerAddress
    let cookie: String?
    let transport: any Transport

    private struct Failure: Decodable { let error: String? }

    init(address: ServerAddress, cookie: String? = nil, transport: any Transport) {
        self.address = address
        self.cookie = cookie
        self.transport = transport
    }

    init(_ credentials: Credentials, _ transport: any Transport) {
        self.init(address: credentials.address, cookie: credentials.cookie, transport: transport)
    }

    func request<T: Decodable & Sendable>(_ path: String, _ method: String = "GET", _ body: (any Encodable & Sendable)? = nil) async throws -> T {
        try decode(try await send(path, method, body))
    }

    func photo(_ id: String) async throws -> Data {
        try await send("entries/\(id)/photo", "GET", nil).0
    }

    func events() -> AsyncThrowingStream<String, any Error> {
        var request = URLRequest(url: address.url.appending(path: "api/nl/stream"))
        request.setValue(cookie, forHTTPHeaderField: "Cookie")
        // The server sends a keepalive every 20 seconds.
        request.timeoutInterval = 45
        return transport.events(for: request)
    }

    /// Redeems a one-time code and returns the session cookie, exactly as received.
    func pair(code: String, name: String, baby: Baby?) async throws -> String {
        struct Request: Encodable { let code, name: String, baby: Baby? }
        let (_, response) = try await send(baby == nil ? "join" : "setup", "POST", Request(code: code, name: name, baby: baby))
        guard let header = response.value(forHTTPHeaderField: "Set-Cookie"),
              // A proxy can add cookies of its own, joined by commas.
              let match = header.firstMatch(of: /(?:^|,\s*)((?:__Secure-nl|nl-local)=[^;,\s]+)/) else { throw Self.unfinished(response) }
        return String(match.output.1)
    }

    private func send(_ path: String, _ method: String, _ body: (any Encodable & Sendable)?) async throws -> (Data, HTTPURLResponse) {
        var request = URLRequest(url: address.url.appending(path: path == "status" ? "api/status" : "api/nl/" + path))
        request.httpMethod = method
        request.timeoutInterval = 30
        if !["status", "setup", "join"].contains(path) { request.setValue(cookie, forHTTPHeaderField: "Cookie") }
        if method != "GET" {
            request.setValue(address.origin, forHTTPHeaderField: "Origin")
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try body.map { try JSONEncoder().encode($0) }
        }
        let data: Data
        let response: HTTPURLResponse
        do {
            (data, response) = try await transport.data(for: request)
        } catch {
            try Task.checkCancellation()
            throw RequestError(message: "Can’t reach your family server. Check your connection and try again.", status: 0)
        }
        guard (200..<300).contains(response.statusCode) else {
            guard let message = try? JSONDecoder().decode(Failure.self, from: data).error, !message.isEmpty else { throw Self.unfinished(response) }
            throw RequestError(message: message, status: response.statusCode)
        }
        return (data, response)
    }

    private func decode<T: Decodable>(_ reply: (Data, HTTPURLResponse)) throws -> T {
        do { return try JSONDecoder().decode(T.self, from: reply.0) } catch { throw Self.unfinished(reply.1) }
    }

    fileprivate static func unfinished(_ response: HTTPURLResponse) -> RequestError {
        RequestError(message: "The server could not complete that request. Try again.", status: response.statusCode)
    }
}

/// The real transport. It keeps nothing on disk, stores no cookies and follows no redirects.
public final class URLSessionTransport: Transport {
    let session: URLSession

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(
            _ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest
        ) async -> URLRequest? { nil }
    }

    public init() {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.httpCookieAcceptPolicy = .never
        configuration.urlCache = nil
        configuration.urlCredentialStorage = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        session = URLSession(configuration: configuration, delegate: NoRedirects(), delegateQueue: nil)
    }

    // A URLSession keeps its delegate and itself alive until it is invalidated.
    deinit { session.finishTasksAndInvalidate() }

    public func data(for request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let (data, response) = try await session.data(for: request)
        guard let response = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        return (data, response)
    }

    public func events(for request: URLRequest) -> AsyncThrowingStream<String, any Error> {
        AsyncThrowingStream { [session] continuation in
            let reader = Task {
                do {
                    let (bytes, response) = try await session.bytes(for: request)
                    defer { bytes.task.cancel() }
                    guard let response = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
                    guard response.statusCode == 200 else { throw APIClient.unfinished(response) }
                    var parser = EventParser()
                    for try await byte in bytes {
                        if let event = parser.push(byte) { continuation.yield(event) }
                    }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in reader.cancel() }
        }
    }
}

/// Reads server-sent events one byte at a time and returns the data of each finished event.
/// `AsyncBytes.lines` can't do this, because it skips the blank line that ends an event.
struct EventParser {
    private var line: [UInt8] = []
    private var data: [String] = []

    mutating func push(_ byte: UInt8) -> String? {
        guard byte == UInt8(ascii: "\n") else {
            line.append(byte)
            return nil
        }
        if line.last == UInt8(ascii: "\r") { line.removeLast() }
        let text = String(decoding: line, as: UTF8.self)
        line.removeAll(keepingCapacity: true)
        if text.isEmpty {
            defer { data = [] }
            return data.isEmpty ? nil : data.joined(separator: "\n")
        }
        if text.hasPrefix("data:") {
            let value = text.dropFirst(5)
            data.append(String(value.hasPrefix(" ") ? value.dropFirst() : value))
        }
        return nil
    }
}
