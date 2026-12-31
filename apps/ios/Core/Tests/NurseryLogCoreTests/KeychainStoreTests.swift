import Foundation
import Security
import Testing
@testable import NurseryLogCore

/// The store's own rules, on a keychain with one slot. `swift test` has no entitlement for the real one.
@Suite struct KeychainStoreTests {
    final class FakeKeychain: Sendable {
        let slot = Box<Data?>(nil)
        let calls = Box<[String]>([])
        let accessible = Box("")
        let failure = Box<OSStatus?>(nil)

        var store: KeychainStore {
            KeychainStore(keychain: .init(
                find: { [self] _, result in
                    guard let data = slot.value else { return errSecItemNotFound }
                    result?.pointee = data as CFData
                    return errSecSuccess
                },
                add: { [self] in write("add", $0) },
                update: { [self] in slot.value == nil ? errSecItemNotFound : write("update", $1) },
                delete: { [self] _ in
                    calls.value.append("delete")
                    if let status = failure.value { return status }
                    guard slot.value != nil else { return errSecItemNotFound }
                    slot.value = nil
                    return errSecSuccess
                }))
        }

        private func write(_ name: String, _ attributes: CFDictionary) -> OSStatus {
            calls.value.append(name)
            if let status = failure.value { return status }
            let attributes = attributes as! [CFString: Any]
            slot.value = attributes[kSecValueData] as? Data
            accessible.value = attributes[kSecAttrAccessible] as! String
            #expect(name == "update" || attributes[kSecAttrSynchronizable] as? Bool == false)
            return errSecSuccess
        }
    }

    let keychain = FakeKeychain()
    let other = Credentials(address: family, cookie: "nl-local=other")

    @Test func savingUpdatesInPlaceAndAddsWhenMissing() throws {
        try keychain.store.save(signedIn)
        #expect(try keychain.store.load() == signedIn)
        try keychain.store.save(other)
        #expect(try keychain.store.load() == other)
        #expect(keychain.calls.value == ["add", "update"])
        #expect(keychain.accessible.value == kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly as String)
        keychain.failure.value = errSecInteractionNotAllowed
        #expect(throws: UserError.self) { try keychain.store.save(signedIn) }
        #expect(try keychain.store.load() == other, "A failed save must not lose the stored sign-in")
    }

    @Test func clearingReportsFailureAndNotAMissingItem() throws {
        try keychain.store.clear()
        try keychain.store.save(signedIn)
        keychain.failure.value = errSecInteractionNotAllowed
        #expect(throws: UserError.self) { try keychain.store.clear() }
        keychain.failure.value = nil
        try keychain.store.clear()
        #expect(try keychain.store.load() == nil)
    }

    @Test func clearingLeavesAnotherSignInAlone() throws {
        for store in [keychain.store, InMemoryStore()] as [any CredentialStore] {
            try store.save(other)
            try store.clear(signedIn)
            #expect(try store.load() == other)
            try store.clear(other)
            #expect(try store.load() == nil)
        }
    }

    @Test func changesRunOneAtATime() async throws {
        // Without a lock, a clear that has just checked the old sign-in deletes the new one.
        let store = keychain.store
        for _ in 0..<200 {
            try store.save(signedIn)
            await withTaskGroup { group in
                group.addTask { try? store.clear(signedIn) }
                group.addTask { [other] in try? store.save(other) }
            }
            #expect(try store.load() == other)
        }
    }
}
