// Ported from shared/pairing.ts. Native apps have no page origin, so they learn it from the link.
import Foundation

/// The exact origin of a family server: https, or http on loopback only.
public struct ServerAddress: Codable, Hashable, Sendable {
    /// Scheme, host and any unusual port, exactly as the server expects them in `Origin`.
    public let origin: String

    /// Reads a typed or scanned address. The scheme may be left out. Returns nil for anything but a plain server address.
    public init?(_ text: String) {
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let url = text.contains("://") ? text : "https://" + text
        guard let parts = URLComponents(string: url), let scheme = parts.scheme?.lowercased(),
              let host = parts.encodedHost?.lowercased(), !host.isEmpty, !host.contains("%"),
              parts.user == nil, parts.password == nil, parts.query == nil, parts.fragment == nil,
              parts.path.isEmpty || parts.path == "/",
              // A port too large for an Int reads as nil, so ask whether one was typed.
              parts.rangeOfPort == nil || 1...65_535 ~= parts.port ?? 0,
              scheme == "https" || (scheme == "http" && ["127.0.0.1", "localhost"].contains(host))
        else { return nil }
        let port = parts.port.flatMap { $0 == (scheme == "https" ? 443 : 80) ? nil : ":\($0)" } ?? ""
        origin = scheme + "://" + host + port
    }

    public init(from decoder: any Decoder) throws {
        let container = try decoder.singleValueContainer()
        guard let address = ServerAddress(try container.decode(String.self)) else {
            throw DecodingError.dataCorruptedError(in: container, debugDescription: "Not a server address")
        }
        self = address
    }

    public func encode(to encoder: any Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(origin)
    }

    public var url: URL { URL(string: origin)! }

    /// What to show before connecting, such as `family.example:9443`.
    public var host: String { String(origin.drop { $0 != "/" }.dropFirst(2)) }
}

public struct Pairing: Hashable, Sendable {
    public enum Kind: String, Sendable { case setup, caregiver, device, join }

    public var kind: Kind
    public var code: String

    public init(kind: Kind, code: String) {
        self.kind = kind
        self.code = code
    }
}

/// A pairing link together with the server it points to. Ask before connecting.
public struct ScannedPairing: Hashable, Sendable {
    public var address: ServerAddress
    public var pairing: Pairing
}

/// The secret stays in the fragment, out of HTTP requests, proxy logs and referrers.
public func pairingLink(_ address: ServerAddress, _ pairing: Pairing) -> String {
    let action = pairing.kind == .setup ? "setup" : "join"
    let hint = pairing.kind == .device || pairing.kind == .caregiver ? "&as=" + pairing.kind.rawValue : ""
    return address.origin + "/#" + action + "=" + pairing.code + hint
}

/// Reads a scanned or pasted link. Anything but an exact link from a family server is refused.
public func readPairing(_ text: String) -> ScannedPairing? {
    guard let hash = text.range(of: "/#"), let address = ServerAddress(String(text[..<hash.lowerBound])),
          text.hasPrefix(address.origin + "/#"),
          let match = text[hash.upperBound...].wholeMatch(
            of: /(setup|join)=([A-HJ-NP-Z2-9]{4}(?:-[A-HJ-NP-Z2-9]{4}){3})(?:&as=(caregiver|device))?/)
    else { return nil }
    let (_, action, code, hint) = match.output
    if action == "setup" && hint != nil { return nil }
    let kind = Pairing.Kind(rawValue: String(hint ?? action))!
    return ScannedPairing(address: address, pairing: Pairing(kind: kind, code: String(code)))
}
