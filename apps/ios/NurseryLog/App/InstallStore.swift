import Foundation
import NurseryLogCore

/// The Keychain outlives the app, so a marker file says that the stored sign-in belongs to this install.
/// Nothing is saved before the marker exists. A sign-in without one is always from an earlier install and safe to remove.
struct InstallStore: CredentialStore {
    static let marker = URL.applicationSupportDirectory.appending(path: "installed")

    private let keychain = KeychainStore()

    func load() throws -> Credentials? {
        if try isMarked() { return try keychain.load() }
        try keychain.clear(nil)
        // Saving tries again when this fails.
        try? mark()
        return nil
    }

    func save(_ credentials: Credentials) throws {
        if try !isMarked() {
            try keychain.clear(nil)
            try mark()
        }
        try keychain.save(credentials)
    }

    func clear(_ credentials: Credentials?) throws { try keychain.clear(credentials) }

    private func mark() throws {
        try FileManager.default.createDirectory(at: .applicationSupportDirectory, withIntermediateDirectories: true)
        try Data().write(to: Self.marker)
    }

    /// Throws when the file can't be checked, which is not the same as a new install.
    private func isMarked() throws -> Bool {
        do {
            return try Self.marker.checkResourceIsReachable()
        } catch CocoaError.fileReadNoSuchFile {
            return false
        } catch {
            throw UserError("Couldn’t read your sign-in on this device. Unlock it and try again.")
        }
    }
}
