package dev.nurserylog.app.ui.care

import android.text.format.DateUtils
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.InsightsPage
import dev.nurserylog.app.R
import dev.nurserylog.app.Tab
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.glide
import dev.nurserylog.app.theme.mix
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.ScreenScaffold
import dev.nurserylog.app.ui.components.EvenGrid
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.Panel
import dev.nurserylog.app.ui.components.QuickTile
import dev.nurserylog.app.ui.components.SectionHeading
import dev.nurserylog.app.ui.components.StatRow
import dev.nurserylog.app.ui.components.TextAction
import dev.nurserylog.app.ui.components.divided
import dev.nurserylog.core.CountFrom
import dev.nurserylog.core.DateFormats
import dev.nurserylog.core.Entry
import dev.nurserylog.core.EntryLimits
import dev.nurserylog.core.Kind
import dev.nurserylog.core.NewbornMode
import dev.nurserylog.core.SleepEstimate
import dev.nurserylog.core.State
import dev.nurserylog.core.Totals
import dev.nurserylog.core.Units
import dev.nurserylog.core.age
import dev.nurserylog.core.care
import dev.nurserylog.core.dailyTotals
import dev.nurserylog.core.dateKey
import dev.nurserylog.core.duration
import dev.nurserylog.core.elapsed
import dev.nurserylog.core.feedTiming
import dev.nurserylog.core.latestFeed
import dev.nurserylog.core.nextFeedAt
import dev.nurserylog.core.since
import dev.nurserylog.core.sleepEstimate
import dev.nurserylog.core.summary
import dev.nurserylog.core.volume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

private val handoff = listOf(Kind.feed, Kind.diaper, Kind.sleep)
private val quick = listOf(Kind.feed, Kind.diaper, Kind.sleep, Kind.pump, Kind.milestone)

private val lineTitle = Type.strong.copy(fontSize = Type.label.fontSize)
private val tileTitle = Type.strong.copy(fontSize = Type.small.fontSize)
private val tileDetail = Type.label.copy(fontSize = Type.small.fontSize)
private val tileTime = Type.small.copy(fontSize = Type.navigation.fontSize)

/** What the journal says about today, as of [now]. A long one takes a while to read, so create it in the background. */
internal class Day(val state: State, now: Long, val zone: ZoneId) {
    val newborn = state.newborn
    val feed = latestFeed(state.entries)
    private val split = state.entries.partition { it.start > now + EntryLimits.plannedThresholdMs }
    private val past = split.second
    val planned = split.first.takeLast(2).reversed()
    val recent = past.take(6)
    val active = past.filter { it.running }
    val latest = handoff.associateWith { kind -> active.find { it.kind == kind } ?: past.find { it.kind == kind } }
    val total = dailyTotals(past, now, now, now, zone).total
    val estimate = sleepEstimate(past, now, zone)
}

/** The time as of the current minute, or of the latest change to the journal when that is newer. */
@Composable
internal fun rememberNow(app: AppModel, state: State) = remember(state.entries, app.minute) { System.currentTimeMillis() }

/** [setupAlerts] opens the alert settings. Pass it while this phone would miss the newborn countdown. */
@Composable
fun TodayScreen(app: AppModel, state: State, setupAlerts: (() -> Unit)? = null) {
    val baby = state.baby
    val zone = LocalFormats.current.zone
    val now = rememberNow(app, state)
    val memory = app.care
    LaunchedEffect(memory, state, now, zone) { memory.day = withContext(Dispatchers.Default) { Day(state, now, zone) } }
    val day = memory.day
    val current = day?.state === state && day.zone == zone
    val fade = Modifier.fadeWhile(day != null && !current)
    val thumbnails = rememberThumbnails(app)
    val date = DateUtils.formatDateTime(
        LocalContext.current, app.minute, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_NO_YEAR,
    )
    val owner = baby.name + if (baby.name.endsWith("s", ignoreCase = true)) "’" else "’s"
    val age = age(baby.birthDate, now, zone).replace(' ', '\u00a0')

    ScreenScaffold(app, "$owner day", subtitle = "$date  ·  $age", showLog = true, logAvoids = setOf(QUICK, RECENT)) {
        if (day == null) return@ScreenScaffold
        item("handoff") {
            Panel(Modifier.gliding(this).then(fade)) {
                if (day.newborn.enabled) {
                    NextFeed(app, day.newborn, day.feed, current)
                    if (setupAlerts != null) TextAction(
                        "Set up feed alerts on this phone", setupAlerts,
                        Modifier.testTag("feed-alerts").fillMaxWidth().divided().padding(horizontal = 13.dp), icon = R.drawable.ic_bell,
                    )
                }
                EvenGrid(columns = 3, gap = 1.dp, modifier = Modifier.background(palette.line)) {
                    day.latest.forEach { (kind, entry) -> LastCare(app, kind, entry, baby.units, current) }
                }
                SleepHint(day.estimate) { app.showTrends() }
            }
        }
        itemsIndexed(day.active, key = { _, entry -> "timer-" + entry.id }) { i, entry ->
            val top = if (i == 0) 14.dp else Spacing.icon
            RunningTimer(app, entry, baby.units, current, Modifier.arriving(this).then(fade).padding(top = top))
        }
        item(QUICK) { QuickLog(app, Modifier.gliding(this)) }
        item(RECENT) {
            ListHeading("Recent activity", Modifier.gliding(this), top = 14.dp) {
                TextAction("See all", { app.tab = Tab.Journal }, trailingIcon = R.drawable.ic_chevron_right)
            }
        }
        if (day.recent.isEmpty()) item("empty") { EmptyLog(app, Modifier.gliding(this)) }
        items(day.recent, key = { it.id }) {
            EntryRow(app, state, it, thumbnails, Modifier.arriving(this).then(fade), showDate = true, enabled = current)
        }
        item("totals") { TodaySoFar(day.total, baby.units, Modifier.gliding(this).then(fade)) { app.showTrends() } }
        if (day.planned.isNotEmpty()) item("upcoming") {
            ListHeading("Coming up", Modifier.gliding(this), icon = R.drawable.ic_calendar_days)
        }
        items(day.planned, key = { it.id }) {
            EntryRow(app, state, it, thumbnails, Modifier.gliding(this).then(fade), showDate = true, enabled = current)
        }
    }
}

private const val QUICK = "quick"
private const val RECENT = "recent"

/** A timer or an entry from the other phone moves everything below it, which nobody should have to chase. */
private fun Modifier.gliding(item: LazyItemScope, fadeIn: FiniteAnimationSpec<Float>? = null) =
    with(item) { animateItem(fadeInSpec = fadeIn, placementSpec = glide(), fadeOutSpec = null) }

/** For the newcomer itself. It shows once the others are out of its way. */
private fun Modifier.arriving(item: LazyItemScope) = gliding(item, fadeIn = tween(durationMillis = 140, delayMillis = 100))

private fun AppModel.showTrends() {
    insightsPage = InsightsPage.Trends
    tab = Tab.Trends
}

@Composable
private fun NextFeed(app: AppModel, mode: NewbornMode, feed: Entry?, enabled: Boolean) {
    val formats = LocalFormats.current
    val due = nextFeedAt(feedTiming(mode), feed?.care)
    val overdue by remember(app, due) { derivedStateOf { due != null && app.now >= due } }
    val title = if (overdue) "Feed due" else "Next feed"
    CompositionLocalProvider(LocalContentColor provides if (overdue) palette.diaper else palette.feed) {
        Row(
            Modifier
                .testTag("next-feed")
                .fillMaxWidth()
                .background(if (overdue) palette.diaperBg else palette.feedBg)
                .clickable(enabled, role = Role.Button) { if (feed == null) app.log(Kind.feed) else app.edit(feed) }
                .padding(13.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(R.drawable.ic_alarm_clock, size = 22.dp)
            // The countdown drops below the text when both no longer fit on a line.
            FlowRow(
                Modifier.weight(1f), Arrangement.SpaceBetween, Arrangement.spacedBy(Spacing.inset), Alignment.CenterVertically,
            ) {
                Column(Modifier.padding(end = Spacing.controls), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(if (due == null) title else "$title · ${formats.deadline(due, app.minute)}", style = lineTitle)
                    Text(
                        when {
                            feed == null -> "Log a feed to start the countdown"
                            due == null -> "Countdown starts when this feed ends"
                            mode.from == CountFrom.end && feed.end == null -> "${interval(mode.minutes)} from logged time"
                            else -> "${interval(mode.minutes)} from feed ${mode.from.name}"
                        },
                        style = Type.small,
                    )
                }
                if (due != null) Countdown(app, due, overdue)
            }
            Glyph(R.drawable.ic_chevron_right, size = 17.dp)
        }
    }
}

@Composable
private fun Countdown(app: AppModel, due: Long, overdue: Boolean) {
    if (overdue) {
        val late = app.live(due) { if (it - due < 60_000) "Due now" else duration(it - due) + " overdue" }
        Text(late, style = Type.subheading)
    } else {
        Clock(app.live(due) { elapsed(due - it + 999) }, app.live(due) { "in " + duration(due - it) }, Type.title)
    }
}

internal fun interval(minutes: Int) = duration(minutes * 60_000L)

/** The time, with its date when that isn't today. */
internal fun DateFormats.deadline(due: Long, now: Long) =
    if (dateKey(due, zone) == dateKey(now, zone)) time(due) else shortDate(due) + " · " + time(due)

@Composable
private fun LastCare(app: AppModel, kind: Kind, entry: Entry?, units: Units, enabled: Boolean) {
    val formats = LocalFormats.current
    val running = entry?.running == true
    Column(
        Modifier
            .testTag("last-$kind")
            .background(palette.paper)
            .clickable(enabled, role = Role.Button) { if (entry == null) app.log(kind) else app.edit(entry) }
            .padding(horizontal = 11.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            CompositionLocalProvider(LocalContentColor provides kind.tone.color) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    CareIcon(kind, size = 21.dp)
                    Text((if (running) "Active " else "Last ") + kind, style = tileTitle)
                }
            }
            when {
                entry == null -> Text("Log $kind", style = Type.elapsed)
                running -> Elapsed(app, entry.start, Type.elapsed)
                else -> Text(app.live(entry) { since(entry.end ?: entry.start, it) }, style = Type.elapsed)
            }
            Text(
                if (entry == null) "No entries yet"
                else lastDetail(entry, units).ifEmpty { (if (running) "Started " else "") + formats.time(entry.start) },
                style = tileDetail,
            )
        }
        if (entry != null && !running) Text(
            (if (entry.end == null) "" else "Ended ") + formats.time(entry.end ?: entry.start),
            Modifier.padding(top = 5.dp), style = tileTime, color = palette.muted,
        )
    }
}

private fun lastDetail(entry: Entry, units: Units): String {
    val (title, detail) = summary(entry, units)
    if (entry.kind != Kind.feed) return detail
    return listOf(title, detail.substringBefore(" · ")).filter { it.isNotEmpty() }.joinToString(" · ").replace(" fl oz", " fl oz")
}

@Composable
private fun SleepHint(estimate: SleepEstimate, onClick: () -> Unit) {
    val formats = LocalFormats.current
    CompositionLocalProvider(LocalContentColor provides palette.sleep) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(palette.sleepBg.mix(.65f, palette.paper))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(13.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(R.drawable.ic_cloud_moon, size = 24.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val range = listOfNotNull(estimate.time, estimate.end).joinToString(" – ", transform = formats.time)
                Text(if (range.isEmpty()) estimate.label else "${estimate.label} · $range", style = lineTitle)
                Text(estimate.detail, style = Type.small, color = palette.muted)
            }
            Glyph(R.drawable.ic_chevron_right, size = 17.dp)
        }
    }
}

@Composable
private fun RunningTimer(app: AppModel, entry: Entry, units: Units, enabled: Boolean, modifier: Modifier) {
    CompositionLocalProvider(LocalContentColor provides palette.white) {
        FlowRow(
            modifier
                .testTag("timer-${entry.kind}")
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.button))
                .background(palette.sky)
                .clickable(enabled, role = Role.Button) { app.edit(entry) }
                .heightIn(min = 48.dp)
                .padding(12.dp),
            Arrangement.SpaceBetween, Arrangement.spacedBy(Spacing.icon), Alignment.CenterVertically,
        ) {
            // The time drops below the name before a word has to break.
            FlowRow(
                Modifier.padding(end = Spacing.controls),
                horizontalArrangement = Arrangement.spacedBy(Spacing.inset), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.inset), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(R.drawable.ic_timer)
                    Text(summary(entry, units).title + " ·", style = lineTitle)
                }
                Elapsed(app, entry.start, lineTitle)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(R.drawable.ic_square, size = 13.dp)
                Text("Finish", style = lineTitle)
            }
        }
    }
}

@Composable
private fun QuickLog(app: AppModel, modifier: Modifier) = Column(modifier) {
    SectionHeading("Quick log", Modifier.padding(top = 18.dp))
    EvenGrid(columns = 3, gap = 9.dp, modifier = Modifier.padding(top = 7.dp)) {
        quick.forEach { kind -> QuickTile(kind.label, kind.icon, { app.log(kind) }, Modifier.testTag("quick-$kind"), kind.tone) }
        QuickTile("More", R.drawable.ic_plus, { app.picker = true }, Modifier.testTag("quick-more"))
    }
}

@Composable
private fun TodaySoFar(total: Totals, units: Units, modifier: Modifier, onTrends: () -> Unit) = Column(modifier) {
    ListHeading("Today so far")
    StatRow("Feeds", "${total.feeds}")
    StatRow("Bottle milk", volume(total.bottleMl, units))
    StatRow("Nursing", duration(total.nursingMs))
    StatRow("Diapers", "${total.diapers}")
    StatRow("Sleep", duration(total.sleepMs))
    StatRow("Pumped", volume(total.pumpedMl, units))
    StatRow("Tummy time", duration(total.tummyMs))
    TextAction("View trends", onTrends, Modifier.padding(top = 7.dp), trailingIcon = R.drawable.ic_chevron_right)
}

/** A section title over the line that starts its list. */
@Composable
private fun ListHeading(
    text: String, modifier: Modifier = Modifier, icon: Int? = null, top: Dp = Spacing.section, action: @Composable () -> Unit = {},
) {
    Row(
        modifier.padding(top = top).divided().padding(bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Glyph(it, size = 19.dp) }
        SectionHeading(text, action = action)
    }
}
