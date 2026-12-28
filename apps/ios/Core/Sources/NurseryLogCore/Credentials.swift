import CryptoKit
import Foundation
import Security

/// A sign-in: the session cookie and the one origin it belongs to. Never log it.
public struct Credentials: Codable, Hashable, Sendable {
    public let address: ServerAddress
    let cookie: String

    /// Tells sign-ins apart without revealing anything about them.
    var fingerprint: String {
        SHA256.hash(data: Data("\(address.origin)\n\(cookie)".utf8)).prefix(16).map { String(format: "%02x", $0) }.joined()
    }
}

/// Where the sign-in outlives the app. Each call finishes before the next one starts.
public protocol CredentialStore: Sendable {
    /// Returns nil when signed out. Throws when the device can't be read yet, which is not a sign-out.
    func load() throws -> Credentials?
    func save(_ credentials: Credentials) throws
    /// Removes these credentials and leaves any others alone. Nil removes whatever is stored. Finding nothing to remove is a success.
    func clear(_ credentials: Credentials?) throws
}

/// Keeps the sign-in on this device only, readable after the first unlock so background refresh works.
/// Keychain items outlive the app, so a reinstalled app is still signed in.
public struct KeychainStore: CredentialStore {
    /// The Security functions. Tests replace them, because a command-line test can't use the real keychain.
    struct Keychain: Sendable {
        var find: @Sendable (CFDictionary, UnsafeMutablePointer<CFTypeRef?>?) -> OSStatus = { SecItemCopyMatching($0, $1) }
        var add: @Sendable (CFDictionary) -> OSStatus = { SecItemAdd($0, nil) }
        var update: @Sendable (CFDictionary, CFDictionary) -> OSStatus = { SecItemUpdate($0, $1) }
        var delete: @Sendable (CFDictionary) -> OSStatus = { SecItemDelete($0) }
    }

    private static let lock = NSRecursiveLock()
    private let service: String
    private let keychain: Keychain

    public init(service: String = "dev.nurserylog.app") { self.init(service: service, keychain: Keychain()) }

    init(service: String = "test", keychain: Keychain) {
        self.service = service
        self.keychain = keychain
    }

    private var item: [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: service, kSecAttrAccount: "session",
         kSecAttrSynchronizable: false, kSecUseDataProtectionKeychain: true]
    }

    public func load() throws -> Credentials? {
        try Self.lock.withLock {
            var result: CFTypeRef?
            let query = item.merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 }
            switch keychain.find(query as CFDictionary, &result) {
            case errSecSuccess: return (result as? Data).flatMap { try? JSONDecoder().decode(Credentials.self, from: $0) }
            case errSecItemNotFound: return nil
            default: throw UserError("Couldn’t read your sign-in on this device. Unlock it and try again.")
            }
        }
    }

    public func save(_ credentials: Credentials) throws {
        let values: [CFString: Any] = [
            kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly, kSecValueData: try JSONEncoder().encode(credentials),
        ]
        try Self.lock.withLock {
            // Updating in place never leaves a moment without a stored sign-in.
            var status = keychain.update(item as CFDictionary, values as CFDictionary)
            if status == errSecItemNotFound { status = keychain.add(item.merging(values) { $1 } as CFDictionary) }
            guard status == errSecSuccess else { throw UserError("Couldn’t save your sign-in on this device.") }
        }
    }

    public func clear(_ credentials: Credentials? = nil) throws {
        try Self.lock.withLock {
            if let credentials, let stored = try load(), stored != credentials { return }
            guard [errSecSuccess, errSecItemNotFound].contains(keychain.delete(item as CFDictionary)) else {
                throw UserError("Couldn’t remove your sign-in from this device.")
            }
        }
    }
}

/// Forgets the sign-in when the app closes. For previews and tests.
public final class InMemoryStore: CredentialStore, @unchecked Sendable {
    private let lock = NSLock()
    private var stored: Credentials?

    public init() {}

    public func load() -> Credentials? { lock.withLock { stored } }
    public func save(_ credentials: Credentials) { lock.withLock { stored = credentials } }
    public func clear(_ credentials: Credentials? = nil) {
        lock.withLock { if credentials == nil || credentials == stored { stored = nil } }
    }
}
