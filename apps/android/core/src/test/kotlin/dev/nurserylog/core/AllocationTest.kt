package dev.nurserylog.core

import com.sun.management.ThreadMXBean
import kotlinx.serialization.builtins.ListSerializer
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/** Large journals are read and marked often, so these hold the memory each pass may use. Unlike time, it is repeatable. */
class AllocationTest {
    private val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private var result: Any? = null

    private val state = sampleState.copy(entries = List(20_000) { index ->
        sampleState.entries[index % sampleState.entries.size].copy(id = "00000000-0000-4000-8000-%012d".format(index), updatedBy = "m${1 + index % 2}")
    })

    private fun allocated(work: () -> Any?): Long {
        fun total() = threads.currentThreadAllocatedBytes
        repeat(3) { result = work() }
        val before = total()
        result = work()
        return total() - before
    }

    @Test
    fun `skipping unknown kinds costs about as much as reading a plain list`() {
        val entries = ListSerializer(Entry.serializer())
        val text = json.encodeToString(entries, state.entries)
        val plain = allocated { json.decodeFromString(entries, text) }
        val skipping = allocated { json.decodeFromString(KnownEntries, text) }
        assertTrue(skipping < plain * 1.3, "$skipping bytes against $plain")
    }

    @Test
    fun `marks and reminders do not copy the journal`() {
        val perEntry = allocated { journalMark(state) } / (state.entries.size / 2)
        assertTrue(perEntry < 600, "$perEntry bytes for each marked entry")
        val plan = allocated { reminderPlan(state, Preferences(enabled = true, feed = 60, diaper = 60), 1_793_647_230_000) }
        assertTrue(plan < 4_000, "$plan bytes for a plan")
    }
}
