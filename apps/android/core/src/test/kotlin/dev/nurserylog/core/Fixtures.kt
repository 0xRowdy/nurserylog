package dev.nurserylog.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun fixture(name: String): JsonObject =
    json.parseToJsonElement(File(System.getProperty("nurserylog.fixtures"), "$name.json").readText()).jsonObject

val constants = fixture("constants")
val zone: ZoneId = ZoneId.of(constants.text("zone"))

fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

/** Null when the key is absent or JSON null. */
internal inline fun <reified T> JsonObject.read(key: String): T? =
    get(key).takeUnless { it == null || it is JsonNull }?.let { json.decodeFromJsonElement<T>(it) }

/** A comparable value: every number is a Double. */
fun JsonElement.plain(): Any? = when (this) {
    JsonNull -> null
    is JsonObject -> mapValues { it.value.plain() }
    is JsonArray -> map { it.plain() }
    is JsonPrimitive -> if (isString) content else booleanOrNull ?: double
}

val sampleState: State = json.decodeFromJsonElement(fixture("state"))

private fun pattern(text: String): (Long) -> String {
    val formatter = DateTimeFormatter.ofPattern(text, Locale.US).withZone(zone)
    return { formatter.format(Instant.ofEpochMilli(it)) }
}
val formats = DateFormats(zone, time = pattern("h:mm a"), shortDate = pattern("MMM d"), fullDate = pattern("MMM d, y"))

fun entry(kind: Kind, start: Long, id: String = "e1", by: String = "m1", version: Int = 1) =
    Entry(id = id, kind = kind, start = start, author = by, updatedBy = by, version = version)
