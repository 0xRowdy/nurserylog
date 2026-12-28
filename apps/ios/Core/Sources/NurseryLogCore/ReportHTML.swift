// Ported from Report in src/Insights.tsx and the print rules in src/insights.css.
import Foundation

/// The pediatrician report as one HTML page for printing, with no scripts or outside resources.
/// Nil when the dates are invalid or the surrounding task is cancelled.
public func reportHTML(
    _ report: ReportData, baby: Baby, includeNotes: Bool, now: Milliseconds, _ calendar: Calendar, locale: Locale = .current
) -> String? {
    guard report.valid else { return nil }
    let units = baby.units
    let total = report.total
    let counts = totalsText(total, units)
    let fullDate = { Format.fullDate($0, calendar, locale: locale) }
    let time = { Format.time($0, calendar, locale: locale) }

    func dash(_ count: Int) -> String { count == 0 ? "—" : "\(count)" }
    func dash(ms: Milliseconds) -> String { ms == 0 ? "—" : Format.duration(ms) }

    func records(_ heading: String, _ entries: [Entry]) -> String {
        let rows = entries.map { entry in
            if Task.isCancelled { return "" }
            let (title, detail) = summary(entry, units)
            let text = entry.kind == .growth ? growthText(entry, units) : detail.isEmpty ? title : title + " · " + detail
            let note = entry.note.map { $0.isEmpty ? "" : "<p>\(escape($0))</p>" } ?? ""
            return "<div><span>\(escape(fullDate(entry.start) + " · " + time(entry.start)))</span><div><strong>\(escape(text))</strong>\(note)</div></div>"
        }
        let content = rows.isEmpty ? "<p class=\"muted\">None recorded in this period.</p>" : rows.joined(separator: "\n")
        return "<section class=\"records\"><h2>\(heading)</h2>\n\(content)</section>"
    }

    let careTotals = [
        ("Feeds", "\(total.feeds) total · \(counts.feeds)"),
        ("Nursing time", dash(ms: total.nursingMs)),
        ("Bottle intake", counts.bottles),
        ("Pumping", counts.pumpedMl + (total.pumpedMl > 0 ? " · " + counts.milk : "")),
        ("Diapers", "\(total.diapers) total · \(counts.diapers)"),
        ("Sleep", dash(ms: total.sleepMs)),
        ("Tummy time", dash(ms: total.tummyMs)),
    ].map { "<div><dt>\($0)</dt><dd>\(escape($1))</dd></div>" }.joined(separator: "\n")

    let headings = """
    <tr class="headings"><th scope="col">Date</th><th scope="col">Feeds</th><th scope="col">Bottle intake</th><th scope="col">Diapers</th>\
    <th scope="col">Wet</th><th scope="col">Dirty</th><th scope="col">Sleep</th></tr>
    """
    // The print formatter doesn't repeat a <thead> on every page, so the headings return every four weeks.
    let days = report.days.enumerated().map { index, day in
        if Task.isCancelled { return "" }
        let cells = [
            dash(day.feeds), day.bottleMl > 0 ? Format.volume(day.bottleMl, units) : "—", dash(day.diapers),
            dash(day.wet), dash(day.dirty), dash(ms: day.sleepMs),
        ].map { "<td>\(escape($0))</td>" }.joined()
        return (index % 28 == 0 ? headings + "\n" : "") + "<tr><th scope=\"row\">\(escape(Format.shortDate(day.date, calendar, locale: locale)))</th>\(cells)</tr>"
    }.joined(separator: "\n")

    let sections = [
        records("Growth", report.growth), records("Visits, vaccines and health", report.medical),
        includeNotes ? records("Other notes and milestones", report.notes) : "",
    ].joined(separator: "\n")
    if Task.isCancelled { return nil }

    return """
    <!doctype html>
    <html lang="en"><head><meta charset="utf-8">
    <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Pediatrician report</title>
    <style>\(styles)</style></head>
    <body><h1>Pediatrician report</h1>
    <div class="identity"><strong>\(escape(baby.name))</strong>
    <span>Born \(escape(Format.startOfDate(baby.birthDate, calendar).map(fullDate) ?? baby.birthDate))</span>
    <span>\(escape(fullDate(report.start) + " – " + fullDate(report.end)))</span></div>
    <p class="muted">Family log prepared \(escape("\(fullDate(now)) at \(time(now)) (\(calendar.timeZone.identifier))")).\
    \(report.active ? " Running timers are included through this time." : "")</p>
    <section><h2>Care totals</h2><dl>
    \(careTotals)</dl></section>
    <section><h2>Daily log</h2><table>
    <tbody>\(days)</tbody></table>
    <p class="muted">A dash means no value was logged. A mixed diaper counts once and appears under both wet and dirty. \
    Sessions count on their start date. Durations split at midnight.</p></section>
    \(sections)
    </body></html>
    """
}

// Works on scalars. A combining mark next to `<` makes one Character that is no longer equal to "<".
private func escape(_ text: String) -> String {
    var escaped = String.UnicodeScalarView()
    for scalar in text.unicodeScalars {
        switch scalar {
        case "&": escaped.append(contentsOf: "&amp;".unicodeScalars)
        case "<": escaped.append(contentsOf: "&lt;".unicodeScalars)
        case ">": escaped.append(contentsOf: "&gt;".unicodeScalars)
        case "\"": escaped.append(contentsOf: "&quot;".unicodeScalars)
        case "'": escaped.append(contentsOf: "&#39;".unicodeScalars)
        default: escaped.append(scalar)
        }
    }
    return String(escaped)
}

private let styles = """
:root{color-scheme:light}
body{margin:0;background:#fff;color:#111;font:10pt/1.25 sans-serif;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
h1,h2,p,dl,dd{margin:0}
h1{font-size:17pt;line-height:1.2;margin-bottom:.5rem}
h2{font-size:12pt;line-height:1.3;margin-bottom:.25rem;break-after:avoid}
p{line-height:1.5}
section{margin-top:.8rem}
.muted{color:#333;font-size:9pt;margin-top:.45rem}
.identity{display:flex;align-items:baseline;flex-wrap:wrap;gap:.5rem 1.25rem}
.identity strong{font-size:1.35rem}
.identity span:last-child{margin-left:auto;font-weight:700}
dl>div,.records>div{display:grid;grid-template-columns:27% minmax(0,1fr);gap:1rem;padding:.18rem .25rem;line-height:1.4;\
border-bottom:1px solid #ccc;break-inside:avoid}
dt{font-weight:700}
.records>div>span{color:#333}
.records>div p{white-space:pre-wrap}
table{width:100%;border-collapse:collapse;font-size:9.5pt}
tr{break-inside:avoid}
th,td{white-space:nowrap;padding:.18rem .25rem;border-bottom:1px solid #ccc;text-align:right}
th:first-child{text-align:left;padding-left:0}
.headings{break-after:avoid}
.headings th{color:#333}
"""
