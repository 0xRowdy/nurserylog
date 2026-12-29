package dev.nurserylog.app.ui.care

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.Edit
import dev.nurserylog.core.EntryDraft
import dev.nurserylog.core.LogEntryInput
import dev.nurserylog.core.NewbornMode
import dev.nurserylog.core.PhotoEdit
import dev.nurserylog.core.State
import dev.nurserylog.core.message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * One open form: core's [draft], the text being typed and the request it is waiting for. It outlives a
 * rotation. Nothing in it can change while it is [busy].
 */
@Stable
internal class EntryForm(private val app: AppModel, state: State, edit: Edit) {
    private var opened by mutableStateOf(EntryDraft.of(state, edit.kind, System.currentTimeMillis(), edit.entry))
    val previous get() = opened.previous

    /** Everything but the text fields, which are in [filled]. */
    var draft by mutableStateOf(opened)

    val interval = TextFieldState(opened.interval)

    /** The interval is typed. Only picking one from the list ends that, not a number that happens to be in it. */
    var customInterval by mutableStateOf(opened.interval !in offeredIntervals)

    val amount = TextFieldState(opened.amount)
    val food = TextFieldState(opened.food)
    val color = TextFieldState(opened.color)
    val lb = TextFieldState(opened.lb)
    val oz = TextFieldState(opened.oz)
    val kg = TextFieldState(opened.kg)
    val length = TextFieldState(opened.length)
    val head = TextFieldState(opened.head)
    val temp = TextFieldState(opened.temp)
    val title = TextFieldState(opened.title)
    val dose = TextFieldState(opened.dose)
    val note = TextFieldState(opened.note)

    /** Someone moved the family's newborn mode while this form was open. */
    var newbornMoved by mutableStateOf(false)
        private set

    /** Saving or deleting. */
    var busy by mutableStateOf(false)
        private set
    private var photoJob by mutableStateOf<Job?>(null)

    /** A photo is being made ready. The form can be used and closed meanwhile, but not saved. */
    val preparing get() = photoJob != null

    var error by mutableStateOf("")
        private set

    /** The [error] can be solved in this app's Settings. */
    var needsSettings by mutableStateOf(false)
        private set

    /** Tells two failures with the same message apart. */
    var attempt by mutableIntStateOf(0)
        private set
    var deleting by mutableStateOf(false)

    val filled
        get() = draft.copy(
            interval = interval.value, amount = amount.value, food = food.value, color = color.value, lb = lb.value, oz = oz.value,
            kg = kg.value, length = length.value, head = head.value, temp = temp.value, title = title.value, dose = dose.value,
            note = note.value,
        )
    val changed get() = preparing || !filled.saysTheSameAs(opened)

    private class Sent(val draft: EntryDraft, val stop: Boolean, val input: LogEntryInput)

    private var sent by mutableStateOf<Sent?>(null)

    /**
     * What the last attempt sent, while the form still says the same. It is sent again as it was, because
     * the server may have it already and accepts only an exact repetition.
     */
    private val resend get() = sent?.takeIf { it.draft.saysTheSameAs(filled) }
    val isRepeat get() = resend != null

    /**
     * Until the person chooses otherwise here, saving leaves the family's newborn mode as it is by then.
     * The form shows that mode, so it never promises a countdown that won't come, or hides one that will.
     */
    fun follow(newborn: NewbornMode) {
        if (busy) return
        val repeat = resend
        // What is sent again keeps its schedule, so the form keeps showing that one.
        val family = if (repeat?.input?.nextFeed == null) newborn else draft.family.copy(enabled = newborn.enabled)
        if (draft.family == family) return
        if (draft.newbornChoice == null && draft.family.enabled != family.enabled) newbornMoved = true

        val ownTiming = previous?.nextFeed != null || draft.countFrom != opened.countFrom || interval.value != opened.interval
        fun EntryDraft.following() =
            if (ownTiming) copy(family = family) else copy(family = family, countFrom = family.from, interval = "${family.minutes}")
        draft = draft.following()
        opened = opened.following()
        if (!ownTiming) {
            interval.setTextAndPlaceCursorAtEnd(opened.interval)
            customInterval = opened.interval !in offeredIntervals
        }
        sent = repeat?.let { Sent(filled, it.stop, it.input) }
    }

    fun save(stop: Boolean = false) {
        if (preparing) return
        work {
            val input = resend?.takeIf { it.stop == stop }?.input ?: filled.toInput(System.currentTimeMillis(), stop)
            sent = Sent(filled, stop, input)
            app.save(input, previous)
        }
    }

    fun delete() = work { previous?.let { app.delete(it) } }

    /** Attaches what [prepare] returns, unless [cancelPhoto] comes first. */
    fun attach(prepare: suspend () -> ByteArray) {
        if (busy) return
        cancelPhoto()
        begin()
        val job = app.viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val photo = PhotoEdit.Replace(prepare())
                ensureActive()
                draft = draft.copy(photo = photo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                error = message(e)
            }
            photoJob = null
        }
        photoJob = job
        job.start()
    }

    /** Lets go at once, even of a provider that never answers. */
    fun cancelPhoto() {
        photoJob?.cancel()
        photoJob = null
    }

    fun fail(reason: String, inSettings: Boolean = false) {
        begin()
        error = reason
        needsSettings = inSettings
    }

    private fun begin() {
        error = ""
        needsSettings = false
        attempt++
    }

    /** After a save or a delete the form stays busy, because it is already leaving. */
    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        begin()
        app.viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = message(e)
                busy = false
            }
        }
    }

    private val TextFieldState.value get() = text.toString()
}
