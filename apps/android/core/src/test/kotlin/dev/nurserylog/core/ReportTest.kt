package dev.nurserylog.core

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ReportTest {
    private val now = 1_793_647_230_000
    private val baby = sampleState.baby

    private fun html(entries: List<Entry>, includeNotes: Boolean = true, baby: Baby = this.baby): String {
        val bounds = reportBounds(entries, baby, now, zone)
        return reportHtml(baby, buildReport(entries, baby, bounds.defaultFrom, bounds.today, now, zone)!!, includeNotes, now, formats)
    }

    @Test
    fun `the page carries the same sections and words as the web report`() {
        val page = html(sampleState.entries)
        for (text in listOf(
            "<strong>Riley</strong><span>Born Sep 20, 2026</span><span>Oct 27, 2026 – Nov 2, 2026</span>",
            "Family log prepared Nov 2, 2026 at 2:20 PM (America/New_York). Running timers are included through this time.",
            "<dt>Feeds</dt><dd>6 total · 2 nursing · 3 bottles · 1 solids</dd>",
            "<dt>Pumping</dt><dd>2 sessions · 2.98 fl oz</dd>",
            "<dt>Tummy time</dt><dd>—</dd>",
            "<th scope=\"row\">Nov 2</th><td>6</td><td>9.07 fl oz</td><td>2</td><td>1</td><td>1</td>",
            "<th scope=\"row\">Oct 27</th><td>—</td><td>—</td>",
            "Weight 9 lb 14.4 oz · Length 21.65 in · Head circumference 14.57 in",
            "Vitamin D · 1 drop",
            "<h2>Other notes and milestones</h2>",
            "<p>Fresh bottles</p>",
        )) assertContains(page, text)
    }

    @Test
    fun `dates read exactly as the phone writes them`() {
        // Day periods such as this one come from patterns that java.time cannot read on older phones.
        val phone = DateFormats(zone, time = { "下午2:20" }, shortDate = { "11月2日" }, fullDate = { "2026年11月2日" })
        val report = buildReport(sampleState.entries, baby, "2026-11-02", "2026-11-02", now, zone)!!
        val page = reportHtml(baby, report, includeNotes = true, now, phone)
        assertContains(page, "Family log prepared 2026年11月2日 at 下午2:20 (America/New_York).")
        assertContains(page, "<th scope=\"row\">11月2日</th>")
    }

    @Test
    fun `other notes are left out unless asked for`() {
        val page = html(sampleState.entries, includeNotes = false)
        assertFalse("Other notes" in page)
        assertFalse("Fresh bottles" in page)
        assertContains(html(emptyList()), "None recorded in this period.")
    }

    @Test
    fun `family text cannot become markup`() {
        val attack = "</strong><script>alert('x')</script>&\"\n  next line"
        val entries = listOf(
            entry(Kind.note, now, id = "n").copy(title = attack, note = attack),
            entry(Kind.medicine, now, id = "m").copy(title = attack, dose = attack),
        )
        val page = html(entries, baby = baby.copy(name = attack))
        assertFalse("<script" in page)
        val escaped = "&lt;/strong&gt;&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;&amp;&quot;\n  next line"
        assertEquals(6, page.split(escaped).size)
        assertFalse("http" in page.replace("http-equiv", ""))
    }
}
