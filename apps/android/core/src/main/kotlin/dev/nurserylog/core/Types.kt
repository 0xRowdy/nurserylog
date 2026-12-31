package dev.nurserylog.core

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.json.JsonElement

// Constants are spelled like the JSON values, so `name` is also the wire value and the test tag.

@Serializable
enum class Kind(val label: String) {
    feed("Feed"),
    diaper("Diaper"),
    sleep("Sleep"),
    pump("Pump"),
    growth("Growth"),
    milestone("Milestone"),
    visit("Doctor visit"),
    vaccine("Vaccine"),
    medicine("Medicine"),
    temperature("Temperature"),
    note("Note"),
    tummy("Tummy time"),
}

val timedKinds = listOf(Kind.sleep, Kind.tummy, Kind.pump, Kind.feed)
val plannedKinds = listOf(Kind.visit, Kind.vaccine)

object EntryLimits {
    const val maxNote = 4000
    const val maxText = 200
    const val maxPhotoBytes = 3 * 1024 * 1024
    const val maxFeedIntervalMinutes = 1440
    const val plannedThresholdMs = 60_000L
    const val serverFutureSlackMs = 300_000L
}

// The choices below are open: a value that a newer server added keeps its name, so it can be shown and
// saved back unchanged. `entries` lists the ones to offer.

/** Anything but [us] is shown in metric units. */
@Serializable
@JvmInline
value class Units(val name: String) {
    override fun toString() = name

    companion object {
        val us = Units("us")
        val metric = Units("metric")
        val entries = listOf(us, metric)
    }
}

@Serializable
@JvmInline
value class FeedMethod(val name: String) {
    override fun toString() = name

    companion object {
        val nursing = FeedMethod("nursing")
        val bottle = FeedMethod("bottle")
        val solids = FeedMethod("solids")
        val entries = listOf(nursing, bottle, solids)
    }
}

@Serializable
@JvmInline
value class Side(val name: String) {
    override fun toString() = name

    companion object {
        val left = Side("left")
        val right = Side("right")
        val both = Side("both")
        val entries = listOf(left, right, both)
    }
}

@Serializable
@JvmInline
value class Milk(val name: String) {
    override fun toString() = name

    companion object {
        val breast = Milk("breast")
        val formula = Milk("formula")
        val mixed = Milk("mixed")
        val other = Milk("other")
        val entries = listOf(breast, formula, mixed, other)
    }
}

@Serializable
@JvmInline
value class DiaperType(val name: String) {
    override fun toString() = name

    companion object {
        val wet = DiaperType("wet")
        val dirty = DiaperType("dirty")
        val both = DiaperType("both")
        val dry = DiaperType("dry")
        val entries = listOf(wet, dirty, both, dry)
    }
}

@Serializable
@JvmInline
value class CountFrom(val name: String) {
    override fun toString() = name

    companion object {
        val start = CountFrom("start")
        val end = CountFrom("end")
        val entries = listOf(start, end)
    }
}

/** [birthDate] is YYYY-MM-DD. */
@Serializable
data class Baby(val name: String, val birthDate: String, val units: Units)

@Serializable
data class Member(val id: String, val name: String, val owner: Boolean, val revoked: Boolean = false)

@Serializable
data class FeedTiming(val from: CountFrom, val minutes: Int)

@Serializable
data class NewbornMode(val enabled: Boolean, val from: CountFrom, val minutes: Int)

@Serializable
data class Entry(
    val id: String,
    val kind: Kind,
    val start: Long,
    val end: Long? = null,
    val running: Boolean = false,
    val note: String? = null,
    val method: FeedMethod? = null,
    val nextFeed: FeedTiming? = null,
    val side: Side? = null,
    val milk: Milk? = null,
    val amountMl: Double? = null,
    val food: String? = null,
    val diaper: DiaperType? = null,
    val color: String? = null,
    val weightG: Double? = null,
    val lengthCm: Double? = null,
    val headCm: Double? = null,
    val title: String? = null,
    val dose: String? = null,
    val tempC: Double? = null,
    val author: String,
    val updatedBy: String,
    val version: Int,
    val hasPhoto: Boolean = false,
    /** Fields that a newer server added, to be sent back when the entry is edited. */
    @Transient val extra: Map<String, JsonElement> = emptyMap(),
)

sealed interface PhotoEdit {
    data object Keep : PhotoEdit
    data object Remove : PhotoEdit

    /** A JPEG that is already scaled down, stripped of metadata and within [EntryLimits.maxPhotoBytes]. */
    class Replace(val jpeg: ByteArray) : PhotoEdit
}

/** What a caregiver submits: `EntryInput` and `LogEntryInput` of the web app in one type. */
@Serializable
data class LogEntryInput(
    val id: String,
    val kind: Kind,
    val start: Long,
    val end: Long? = null,
    val running: Boolean = false,
    val note: String? = null,
    val method: FeedMethod? = null,
    val nextFeed: FeedTiming? = null,
    val side: Side? = null,
    val milk: Milk? = null,
    val amountMl: Double? = null,
    val food: String? = null,
    val diaper: DiaperType? = null,
    val color: String? = null,
    val weightG: Double? = null,
    val lengthCm: Double? = null,
    val headCm: Double? = null,
    val title: String? = null,
    val dose: String? = null,
    val tempC: Double? = null,
    @Transient val photo: PhotoEdit = PhotoEdit.Keep,
    val newbornEnabled: Boolean? = null,
    @Transient val extra: Map<String, JsonElement> = emptyMap(),
)

/** The entry as stored, ready to be sent back with changes. */
internal fun Entry.toInput() = LogEntryInput(
    id = id, kind = kind, start = start, end = end, running = running, note = note, method = method, nextFeed = nextFeed,
    side = side, milk = milk, amountMl = amountMl, food = food, diaper = diaper, color = color, weightG = weightG,
    lengthCm = lengthCm, headCm = headCm, title = title, dose = dose, tempC = tempC, extra = extra,
)

@Serializable
data class State(
    val baby: Baby,
    val newborn: NewbornMode,
    val me: Member,
    val members: List<Member>,
    /** Newest first. */
    @Serializable(KnownEntries::class) val entries: List<Entry>,
    val revision: Int,
)

/** Reads entries one by one and leaves out those of a kind that a newer server added. */
internal object KnownEntries : KSerializer<List<Entry>> by ListSerializer(Entry.serializer()) {
    override fun deserialize(decoder: Decoder): List<Entry> = decoder.decodeStructure(descriptor) {
        buildList {
            while (true) {
                val index = decodeElementIndex(descriptor)
                if (index == CompositeDecoder.DECODE_DONE) break
                decodeSerializableElement(descriptor, index, EntryOfKnownKind)?.let(::add)
            }
        }
    }
}

private object EntryOfKnownKind : DeserializationStrategy<Entry?> {
    private val entry = Entry.serializer()
    override val descriptor = entry.descriptor

    override fun deserialize(decoder: Decoder): Entry? {
        lateinit var fields: EntryFields
        val value = entry.deserialize(object : Decoder by decoder {
            override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder =
                EntryFields(decoder.beginStructure(EntryFields.map)).also { fields = it }
        })
        return if (!fields.knownKind) null else if (fields.extra.isEmpty()) value else value.copy(extra = fields.extra)
    }
}

/**
 * Reads the JSON object as a map, where every key is visible, and hands the known ones to the generated
 * deserializer of [Entry]. That way the unknown ones can be kept without building a tree for the rest.
 */
@OptIn(ExperimentalSerializationApi::class) // For nullable elements.
private class EntryFields(private val json: CompositeDecoder) : CompositeDecoder by json {
    var knownKind = true
        private set
    var extra = emptyMap<String, JsonElement>()
        private set

    /** Position of the current value in the map. */
    private var at = 0

    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
        while (true) {
            val keyAt = json.decodeElementIndex(map)
            if (keyAt == CompositeDecoder.DECODE_DONE) return keyAt
            val key = json.decodeStringElement(map, keyAt)
            at = json.decodeElementIndex(map)
            val index = descriptor.getElementIndex(key)
            // Once the kind is unknown, its details may be anything and are skipped like unknown fields.
            if (index != CompositeDecoder.UNKNOWN_NAME && (knownKind || !descriptor.isElementOptional(index))) return index
            val value = json.decodeSerializableElement(map, at, JsonElement.serializer())
            if (key !in requestOnly) extra = extra + (key to value)
        }
    }

    override fun <T> decodeSerializableElement(
        descriptor: SerialDescriptor, index: Int, deserializer: DeserializationStrategy<T>, previousValue: T?,
    ): T {
        if (index != kindIndex) return json.decodeSerializableElement(map, at, deserializer, previousValue)
        // An unknown kind would end decoding halfway through the entry, so a stand-in lets it finish first.
        val kind = kinds[json.decodeStringElement(map, at)]
        knownKind = kind != null
        @Suppress("UNCHECKED_CAST")
        return (kind ?: Kind.note) as T
    }

    override fun <T : Any> decodeNullableSerializableElement(
        descriptor: SerialDescriptor, index: Int, deserializer: DeserializationStrategy<T?>, previousValue: T?,
    ): T? = json.decodeNullableSerializableElement(map, at, deserializer, previousValue)

    override fun decodeStringElement(descriptor: SerialDescriptor, index: Int) = json.decodeStringElement(map, at)
    override fun decodeLongElement(descriptor: SerialDescriptor, index: Int) = json.decodeLongElement(map, at)
    override fun decodeIntElement(descriptor: SerialDescriptor, index: Int) = json.decodeIntElement(map, at)
    override fun decodeBooleanElement(descriptor: SerialDescriptor, index: Int) = json.decodeBooleanElement(map, at)
    override fun endStructure(descriptor: SerialDescriptor) = json.endStructure(map)

    companion object {
        val map = MapSerializer(String.serializer(), JsonElement.serializer()).descriptor
        private val kindIndex = Entry.serializer().descriptor.getElementIndex("kind")
        private val kinds = Kind.entries.associateBy { it.name }

        /** Parts of a request that would change something if they were sent back. */
        private val requestOnly = setOf("photo", "newbornEnabled")
    }
}

@Serializable
data class BackupStatus(
    val configured: Boolean,
    val separateDevice: Boolean,
    val destinationReady: Boolean,
    val schedule: String?,
    val retentionDays: Int,
    val running: Boolean,
    val lastAttemptAt: Long?,
    val lastSuccessAt: Long?,
    val lastFailureAt: Long?,
    val lastError: String?,
    val lastSizeBytes: Long?,
    val snapshotCount: Int,
)
