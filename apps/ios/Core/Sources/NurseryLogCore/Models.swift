// Ported from shared/types.ts and shared/notifications.ts.
import Foundation

/// A Unix timestamp or a length of time, in milliseconds.
public typealias Milliseconds = Int

extension Date {
    public init(ms: Milliseconds) {
        self.init(timeIntervalSince1970: Double(ms) / 1000)
    }

    public var ms: Milliseconds { Int((timeIntervalSince1970 * 1000).rounded()) }
}

public enum Kind: String, Codable, CaseIterable, Sendable {
    case feed, diaper, sleep, pump, growth, milestone, visit, vaccine, medicine, temperature, note, tummy
}

public let timedKinds: [Kind] = [.sleep, .tummy, .pump, .feed]
public let plannedKinds: [Kind] = [.visit, .vaccine]

public enum EntryLimits {
    public static let maxNote = 4000
    public static let maxText = 200
    public static let maxFeedIntervalMinutes = 1440
    /// Entries further ahead than this count as planned.
    public static let plannedThresholdMs: Milliseconds = 60_000
    public static let serverFutureSlackMs: Milliseconds = 300_000
    public static let maxPhotoBytes = 3 * 1024 * 1024
    /// The start of 1900 and of 2100, in UTC.
    static let earliest: Milliseconds = -2_208_988_800_000
    static let latest: Milliseconds = 4_102_444_800_000
}

public enum Units: String, Codable, CaseIterable, Sendable {
    case us, metric
}

public struct Baby: Codable, Hashable, Sendable {
    public var name: String
    /// YYYY-MM-DD
    public var birthDate: String
    public var units: Units

    public init(name: String, birthDate: String, units: Units) {
        self.name = name
        self.birthDate = birthDate
        self.units = units
    }
}

/// Checks a profile before it is saved and returns it with a trimmed name. Throws a `UserError` for the form.
public func babyProfile(_ baby: Baby, now: Milliseconds) throws -> Baby {
    var utc = Calendar(identifier: .gregorian)
    utc.timeZone = .gmt
    // Birth dates may be ahead of UTC by the largest zone offset.
    guard let born = Format.startOfDate(baby.birthDate, utc), born >= EntryLimits.earliest, born <= now + 14 * 3_600_000 else {
        throw UserError("Enter a valid birth date.")
    }
    var baby = baby
    guard let name = try trimmed(baby.name, "a baby name", limit: 60) else { throw UserError("Enter a baby name.") }
    baby.name = name
    return baby
}

/// Trims text the way the server does. Returns nil when nothing is left.
func trimmed(_ text: String, _ label: String, limit: Int) throws -> String? {
    let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    // JavaScript counts UTF-16 units.
    guard text.utf16.count <= limit, !text.utf8.contains(0) else { throw UserError("Use up to \(limit) characters for \(label).") }
    return text.isEmpty ? nil : text
}

public struct Member: Decodable, Identifiable, Hashable, Sendable {
    public var id: String
    public var name: String
    public var owner: Bool
    public var revoked = false

    init(id: String, name: String, owner: Bool) {
        self.id = id
        self.name = name
        self.owner = owner
    }

    private enum CodingKeys: CodingKey { case id, name, owner, revoked }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        id = try values.decode(String.self, forKey: .id)
        name = try values.decode(String.self, forKey: .name)
        owner = try values.decode(Bool.self, forKey: .owner)
        revoked = try values.decodeIfPresent(Bool.self, forKey: .revoked) ?? false
    }
}

public struct FeedTiming: Codable, Hashable, Sendable {
    public struct Anchor: EntryOption {
        public static let start = Self(rawValue: "start"), end = Self(rawValue: "end")
        public static let allCases = [start, end]
        public let rawValue: String
        public init(rawValue: String) { self.rawValue = rawValue }
    }

    public var from: Anchor
    public var minutes: Int
    private var unknown: [String: JSONValue] = [:]

    public init(from: Anchor, minutes: Int) {
        self.from = from
        self.minutes = minutes
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: FieldKey.self)
        from = try values.decode(Anchor.self, forKey: "from")
        minutes = try values.decode(Int.self, forKey: "minutes")
        unknown = try values.others(than: ["from", "minutes"])
    }

    public func encode(to encoder: any Encoder) throws {
        var values = encoder.container(keyedBy: FieldKey.self)
        try values.encode(from, forKey: "from")
        try values.encode(minutes, forKey: "minutes")
        try values.encode(unknown)
    }
}

public struct NewbornMode: Codable, Hashable, Sendable {
    public var enabled: Bool
    public var from: FeedTiming.Anchor
    public var minutes: Int

    public init(enabled: Bool, from: FeedTiming.Anchor, minutes: Int) {
        self.enabled = enabled
        self.from = from
        self.minutes = minutes
    }
}

/// A choice on an entry. A newer server can send one that isn't in `allCases`, and it is kept as received.
/// These are structs, so a `switch` over them needs a `default`.
public protocol EntryOption: RawRepresentable<String>, Codable, CaseIterable, Hashable, Sendable {}

public struct FeedMethod: EntryOption {
    public static let nursing = Self(rawValue: "nursing"), bottle = Self(rawValue: "bottle"), solids = Self(rawValue: "solids")
    public static let allCases = [nursing, bottle, solids]
    public let rawValue: String
    public init(rawValue: String) { self.rawValue = rawValue }
}

public struct Side: EntryOption {
    public static let left = Self(rawValue: "left"), right = Self(rawValue: "right"), both = Self(rawValue: "both")
    public static let allCases = [left, right, both]
    public let rawValue: String
    public init(rawValue: String) { self.rawValue = rawValue }
}

public struct Milk: EntryOption {
    public static let breast = Self(rawValue: "breast"), formula = Self(rawValue: "formula")
    public static let mixed = Self(rawValue: "mixed"), other = Self(rawValue: "other")
    public static let allCases = [breast, formula, mixed, other]
    public let rawValue: String
    public init(rawValue: String) { self.rawValue = rawValue }
}

public struct Diaper: EntryOption {
    public static let wet = Self(rawValue: "wet"), dirty = Self(rawValue: "dirty"), both = Self(rawValue: "both"), dry = Self(rawValue: "dry")
    public static let allCases = [wet, dirty, both, dry]
    public let rawValue: String
    public init(rawValue: String) { self.rawValue = rawValue }
}

enum JSONValue: Codable, Hashable, Sendable {
    case null, bool(Bool), number(Double), string(String), array([JSONValue]), object([String: JSONValue])

    init(from decoder: any Decoder) throws {
        let value = try decoder.singleValueContainer()
        if value.decodeNil() { self = .null }
        else if let bool = try? value.decode(Bool.self) { self = .bool(bool) }
        else if let number = try? value.decode(Double.self) { self = .number(number) }
        else if let string = try? value.decode(String.self) { self = .string(string) }
        else if let array = try? value.decode([JSONValue].self) { self = .array(array) }
        else { self = .object(try value.decode([String: JSONValue].self)) }
    }

    func encode(to encoder: any Encoder) throws {
        var value = encoder.singleValueContainer()
        switch self {
        case .null: try value.encodeNil()
        case .bool(let bool): try value.encode(bool)
        case .number(let number): try value.encode(number)
        case .string(let string): try value.encode(string)
        case .array(let array): try value.encode(array)
        case .object(let object): try value.encode(object)
        }
    }
}

private struct FieldKey: CodingKey, ExpressibleByStringLiteral {
    let stringValue: String
    var intValue: Int? { nil }

    init(stringValue: String) { self.stringValue = stringValue }
    init(stringLiteral value: String) { stringValue = value }
    init?(intValue: Int) { nil }
}

extension KeyedDecodingContainer<FieldKey> {
    fileprivate func others(than known: Set<String>) throws -> [String: JSONValue] {
        var others: [String: JSONValue] = [:]
        for key in allKeys where !known.contains(key.stringValue) { others[key.stringValue] = try decode(JSONValue.self, forKey: key) }
        return others
    }
}

extension KeyedEncodingContainer<FieldKey> {
    fileprivate mutating func encode(_ others: [String: JSONValue]) throws {
        for (key, value) in others { try encode(value, forKey: FieldKey(stringValue: key)) }
    }
}

/// The fields shared by saved entries and entries being written.
public struct EntryFields: Codable, Hashable, Sendable {
    public var id: String
    public var kind: Kind
    public var start: Milliseconds
    public var end: Milliseconds?
    public var running: Bool?
    public var note: String?
    public var method: FeedMethod?
    public var nextFeed: FeedTiming?
    public var side: Side?
    public var milk: Milk?
    public var amountMl: Double?
    public var food: String?
    public var diaper: Diaper?
    public var color: String?
    public var weightG: Double?
    public var lengthCm: Double?
    public var headCm: Double?
    public var title: String?
    public var dose: String?
    public var tempC: Double?
    /// Fields from a newer server. A write replaces the whole entry, so they go back with it.
    fileprivate(set) var unknown: [String: JSONValue] = [:]

    fileprivate enum CodingKeys: String, CodingKey, CaseIterable {
        case id, kind, start, end, running, note, method, nextFeed, side, milk, amountMl, food, diaper, color
        case weightG, lengthCm, headCm, title, dose, tempC
    }

    public init(id: String = UUID().uuidString.lowercased(), kind: Kind, start: Milliseconds) {
        self.id = id
        self.kind = kind
        self.start = start
    }

    public var isRunning: Bool { running == true }
}

/// A saved journal entry. Its fields read directly, such as `entry.amountMl`.
@dynamicMemberLookup
public struct Entry: Decodable, Identifiable, Hashable, Sendable {
    public var fields: EntryFields
    public var author: String
    public var updatedBy: String
    public var version: Int
    public var hasPhoto: Bool

    init(_ fields: EntryFields, author: String, updatedBy: String, version: Int, hasPhoto: Bool) {
        self.fields = fields
        self.author = author
        self.updatedBy = updatedBy
        self.version = version
        self.hasPhoto = hasPhoto
    }

    // `photo` and `newbornEnabled` are instructions in a write. Sending back one that came with a response would carry it out.
    private static let knownKeys = Set(
        EntryFields.CodingKeys.allCases.map(\.rawValue) + ["author", "updatedBy", "version", "hasPhoto", "photo", "newbornEnabled"])

    public init(from decoder: any Decoder) throws {
        try self.init(from: decoder, decoder.container(keyedBy: FieldKey.self))
    }

    fileprivate init(from decoder: any Decoder, _ values: KeyedDecodingContainer<FieldKey>) throws {
        fields = try EntryFields(from: decoder)
        author = try values.decode(String.self, forKey: "author")
        updatedBy = try values.decode(String.self, forKey: "updatedBy")
        version = try values.decode(Int.self, forKey: "version")
        hasPhoto = try values.decode(Bool.self, forKey: "hasPhoto")
        fields.unknown = try values.others(than: Self.knownKeys)
    }

    public var id: String { fields.id }

    public subscript<T>(dynamicMember path: KeyPath<EntryFields, T>) -> T { fields[keyPath: path] }
}

public enum PhotoChange: Hashable, Sendable {
    case keep, remove
    /// JPEG bytes.
    case replace(Data)
}

/// What a caregiver submits. Absent fields are left out of the JSON.
@dynamicMemberLookup
public struct LogEntryInput: Encodable, Hashable, Sendable {
    public var fields: EntryFields
    public var photo: PhotoChange
    /// Set only when the caregiver switched newborn mode in the form.
    public var newbornEnabled: Bool?

    public init(_ fields: EntryFields, photo: PhotoChange = .keep, newbornEnabled: Bool? = nil) {
        self.fields = fields
        self.photo = photo
        self.newbornEnabled = newbornEnabled
    }

    public subscript<T>(dynamicMember path: KeyPath<EntryFields, T>) -> T { fields[keyPath: path] }

    private enum CodingKeys: CodingKey { case photo, newbornEnabled }

    public func encode(to encoder: any Encoder) throws {
        try fields.encode(to: encoder)
        var unknown = encoder.container(keyedBy: FieldKey.self)
        try unknown.encode(fields.unknown)
        var values = encoder.container(keyedBy: CodingKeys.self)
        try values.encodeIfPresent(newbornEnabled, forKey: .newbornEnabled)
        switch photo {
        case .keep: break
        case .remove: try values.encodeNil(forKey: .photo)
        case .replace(let jpeg): try values.encode("data:image/jpeg;base64," + jpeg.base64EncodedString(), forKey: .photo)
        }
    }
}

/// Everything the journal shows. TypeScript calls this `State`, which would hide SwiftUI's `@State`.
public struct JournalState: Decodable, Equatable, Sendable {
    public var baby: Baby
    public var newborn: NewbornMode
    public var me: Member
    public var members: [Member]
    /// Newest first.
    public var entries: [Entry]
    public var revision: Int

    /// The name to show for `entry.author` or `entry.updatedBy`.
    public func memberName(_ id: String) -> String? {
        members.first { $0.id == id }?.name
    }
}

extension JournalState {
    private enum CodingKeys: CodingKey { case baby, newborn, me, members, entries, revision }

    private struct KnownEntry: Decodable {
        let entry: Entry?

        init(from decoder: any Decoder) throws {
            let values = try decoder.container(keyedBy: FieldKey.self)
            entry = Kind(rawValue: try values.decode(String.self, forKey: "kind")) == nil ? nil : try Entry(from: decoder, values)
        }
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        baby = try values.decode(Baby.self, forKey: .baby)
        newborn = try values.decode(NewbornMode.self, forKey: .newborn)
        me = try values.decode(Member.self, forKey: .me)
        members = try values.decode([Member].self, forKey: .members)
        entries = try values.decode([KnownEntry].self, forKey: .entries).compactMap(\.entry)
        revision = try values.decode(Int.self, forKey: .revision)
    }
}

public struct BackupStatus: Decodable, Hashable, Sendable {
    public var configured: Bool
    public var separateDevice: Bool
    public var destinationReady: Bool
    /// HH:MM in server time, or nil when nightly backups are off.
    public var schedule: String?
    public var retentionDays: Int
    public var running: Bool
    public var lastAttemptAt: Milliseconds?
    public var lastSuccessAt: Milliseconds?
    public var lastFailureAt: Milliseconds?
    public var lastError: String?
    public var lastSizeBytes: Int?
    public var snapshotCount: Int
}

public struct Invite: Decodable, Hashable, Sendable {
    public var code: String
    public var expiresAt: Milliseconds
}

public let reminderMinutes = [0, 30, 60, 90, 120, 150, 180, 210, 240, 300, 360]

/// Alerts wanted on this device. Intervals are minutes from `reminderMinutes`, with 0 meaning off.
public struct Preferences: Codable, Hashable, Sendable {
    /// The device switch. Nothing is scheduled or posted while it is off.
    public var enabled: Bool
    public var updates: Bool
    public var feed: Int
    public var diaper: Int

    public init(enabled: Bool = false, updates: Bool = true, feed: Int = 0, diaper: Int = 0) {
        self.enabled = enabled
        self.updates = updates
        self.feed = feed
        self.diaper = diaper
    }
}
