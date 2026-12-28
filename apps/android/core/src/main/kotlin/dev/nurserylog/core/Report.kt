package dev.nurserylog.core

fun growthText(entry: Entry, units: Units): String = join(
    entry.weightG?.let { "Weight " + weight(it, units) },
    entry.lengthCm?.let { "Length " + length(it, units) },
    entry.headCm?.let { "Head circumference " + length(it, units) },
)

/** Descriptions of [Totals], named after the values they explain. */
data class TotalsText(
    val feeds: String,
    val bottleMl: String,
    val diapers: String,
    val sleepMs: String,
    val pumpedMl: String,
    val tummyMs: String,
    val bottles: String,
    val milk: String,
)

fun totalsText(day: Totals, units: Units) = TotalsText(
    feeds = "${day.nursing} nursing · ${plural(day.bottles, "bottle")} · ${day.solids} solids",
    bottleMl = plural(day.bottles, "bottle"),
    diapers = "${day.wet} wet · ${day.dirty} dirty · ${day.dry} dry",
    sleepMs = duration(day.sleepMs),
    pumpedMl = plural(day.pumps, "session"),
    tummyMs = duration(day.tummyMs),
    bottles = if (day.bottleMl > 0) volume(day.bottleMl, units) else "—",
    milk = if (day.pumpedMl > 0) volume(day.pumpedMl, units) else "—",
)

/** The report's care totals as label and value, for the screen and the printed page. */
fun careTotals(total: Totals, units: Units): List<Pair<String, String>> {
    val counts = totalsText(total, units)
    return listOf(
        "Feeds" to "${total.feeds} total · ${counts.feeds}",
        "Nursing time" to timeOrDash(total.nursingMs),
        "Bottle intake" to counts.bottles,
        "Pumping" to counts.pumpedMl + if (total.pumpedMl > 0) " · ${counts.milk}" else "",
        "Diapers" to "${total.diapers} total · ${counts.diapers}",
        "Sleep" to timeOrDash(total.sleepMs),
        "Tummy time" to timeOrDash(total.tummyMs),
    )
}

private fun timeOrDash(ms: Long) = if (ms > 0) duration(ms) else "—"
private fun countOrDash(n: Int) = if (n > 0) "$n" else "—"

/** The pediatrician report as a page that needs no network, scripts or fonts. */
fun reportHtml(baby: Baby, report: ReportData, includeNotes: Boolean, now: Long, formats: DateFormats): String {
    val units = baby.units
    val born = startOfDate(baby.birthDate, formats.zone)?.let(formats.fullDate) ?: baby.birthDate
    val prepared = "Family log prepared ${formats.fullDate(now)} at ${formats.time(now)} (${formats.zone.id})." +
        if (report.active) " Running timers are included through this time." else ""
    val totals = careTotals(report.total, units).joinToString("") { (label, value) ->
        "<div><dt>${escape(label)}</dt><dd>${escape(value)}</dd></div>"
    }
    val days = report.days.joinToString("") { (date, day) ->
        val cells = listOf(
            countOrDash(day.feeds), totalsText(day, units).bottles, countOrDash(day.diapers),
            countOrDash(day.wet), countOrDash(day.dirty), timeOrDash(day.sleepMs),
        )
        "<tr><th scope=\"row\">${escape(formats.shortDate(date))}</th>${cells.joinToString("") { "<td>${escape(it)}</td>" }}</tr>"
    }
    fun records(heading: String, records: List<Entry>): String {
        val rows = records.joinToString("") { entry ->
            val (title, detail) = summary(entry, units)
            val text = if (entry.kind == Kind.growth) growthText(entry, units) else join(title, detail)
            val note = if (entry.note.isNullOrEmpty()) "" else "<p>${escape(entry.note)}</p>"
            "<div><span>${escape(formats.fullDate(entry.start))} · ${escape(formats.time(entry.start))}</span>" +
                "<div><strong>${escape(text)}</strong>$note</div></div>"
        }
        return "<section class=\"records\"><h2>${escape(heading)}</h2>" +
            rows.ifEmpty { "<p class=\"muted\">None recorded in this period.</p>" } + "</section>"
    }
    return """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
<title>Pediatrician report</title>
<style>$style</style>
</head>
<body>
<h1>Pediatrician report</h1>
<div class="identity"><strong>${escape(baby.name)}</strong><span>Born ${escape(born)}</span><span>${escape(formats.fullDate(report.start))} – ${escape(formats.fullDate(report.end))}</span></div>
<p class="muted">${escape(prepared)}</p>
<section><h2>Care totals</h2><dl>$totals</dl></section>
<section><h2>Daily log</h2>
<table>
<thead><tr><th scope="col">Date</th><th scope="col">Feeds</th><th scope="col">Bottle intake</th><th scope="col">Diapers</th><th scope="col">Wet</th><th scope="col">Dirty</th><th scope="col">Sleep</th></tr></thead>
<tbody>$days</tbody>
</table>
<p class="muted">A dash means no value was logged. A mixed diaper counts once and appears under both wet and dirty. Sessions count on their start date. Durations split at midnight.</p>
</section>
${records("Growth", report.growth)}
${records("Visits, vaccines and health", report.medical)}
${if (includeNotes) records("Other notes and milestones", report.notes) else ""}
</body>
</html>
"""
}

internal fun escape(text: String) = text
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

// The print rules of src/insights.css.
private const val style = """
@page { margin: 14mm; }
body { margin: 0; color: #111; background: #fff; font: 10pt/1.25 sans-serif; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
h1 { margin: 0 0 0.5rem; font-size: 17pt; }
h2 { margin: 0 0 0.25rem; font-size: 12pt; line-height: 1.3; break-after: avoid; }
p { margin: 0; line-height: 1.5; }
section { margin-top: 0.8rem; }
dl, dd { margin: 0; }
dt { font-weight: 700; }
.muted { margin-top: 0.45rem; color: #333; font-size: 9pt; }
.identity { display: flex; align-items: baseline; flex-wrap: wrap; gap: 0.5rem 1.25rem; }
.identity strong { font-size: 1.35rem; }
.identity span:last-child { margin-left: auto; font-weight: 700; }
dl > div, .records > div { display: grid; grid-template-columns: 27% minmax(0, 1fr); gap: 1rem; padding: 0.18rem 0.25rem; line-height: 1.4; border-bottom: 1px solid #ccc; break-inside: avoid; }
.records > div > span { color: #333; }
.records div p { white-space: pre-wrap; }
table { width: 100%; border-collapse: collapse; font-size: 9.5pt; }
tr { break-inside: avoid; }
th, td { padding: 0.18rem 0.25rem; border-bottom: 1px solid #ccc; text-align: right; white-space: nowrap; }
th:first-child { padding-left: 0; text-align: left; }
thead th { color: #333; }
"""
