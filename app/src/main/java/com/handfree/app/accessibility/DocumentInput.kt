package com.handfree.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import com.handfree.app.agent.ActionPolicy
import com.handfree.app.agent.ActionResult
import com.handfree.app.agent.EditorStamp
import com.handfree.app.agent.ScreenNode
import com.handfree.app.agent.ScreenSnapshot
import com.handfree.app.session.SessionPhase
import com.handfree.app.session.SessionStore
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** No clipboard or keyboard replacement. Only inspected during an active screen-control session. */
@RequiresApi(33)
internal class DocumentInput(service: AccessibilityService) : InputMethod(service) {
    private var identity = 0L
    private var revision = 0L
    private var composing = false

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        identity = sequence.incrementAndGet()
        revision = 0
        composing = false
    }

    override fun onFinishInput() {
        identity = 0
        super.onFinishInput()
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        revision++
        composing = candidatesStart >= 0 && candidatesEnd > candidatesStart
    }

    fun stamp(app: String): EditorStamp? {
        val session = SessionStore.state.value
        if (!session.canUseScreen || session.phase == SessionPhase.Teaching || identity == 0L || !currentInputStarted || composing) return null
        val info = currentInputEditorInfo ?: return null
        if (info.packageName != app || info.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT ||
            info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE == 0 ||
            info.imeOptions and EditorInfo.IME_MASK_ACTION !in setOf(EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_UNSPECIFIED) ||
            protectedInput(info.inputType, info.hintText?.toString().orEmpty()) ||
            currentInputConnection == null) return null
        return EditorStamp(identity, revision)
    }

    /** Caller has consumed a local, single-use screen approval; commit once and verify without retyping. */
    suspend fun insert(screen: ScreenSnapshot, target: ScreenNode?, text: String, current: () -> Boolean): ActionResult {
        val refused = ActionResult(false, "Cursor unavailable or changed. Place a single cursor in Edit mode and call get_screen. No text sent.")
        val app = screen.packageName
        val expected = stamp(app) ?: return refused
        if (target == null && (app != ActionPolicy.GOOGLE_DOCS || screen.docsEditor != expected)) return refused
        val editor = currentInputEditorInfo ?: return refused
        val input = currentInputConnection ?: return refused
        val before = input.getSurroundingText(64, 64, 0) ?: return refused
        val cursor = before.selectionStart
        if (cursor != before.selectionEnd || cursor !in 0..before.text.length || !current()) return refused
        if (target != null && (before.offset < 0 || before.offset + cursor != target.selectionStart)) return refused
        val left = before.text.subSequence(0, cursor).toString()
        val right = before.text.subSequence(cursor, before.text.length).toString()
        if (left.endsWith(text)) return ActionResult(false, "The cursor already follows this text. Do not repeat it.")
        currentCoroutineContext().ensureActive()
        if (stamp(app) != expected || currentInputEditorInfo !== editor || !current()) return refused
        val uncertain = ActionResult(true, "Insertion dispatched, result unverified. Do not repeat. Ask the user to check the document.")
        try {
            input.commitText(text, 1, null)
            repeat(5) {
                delay(100)
                if (!current() || currentInputEditorInfo !== editor || identity != expected.identity || stamp(app) == null) return uncertain
                val after = input.getSurroundingText(64 + text.length, 64, 0) ?: return uncertain
                val at = after.selectionStart
                if (at !in 0..after.text.length || at != after.selectionEnd) return uncertain
                val prefix = after.text.subSequence(0, at).toString()
                val suffix = after.text.subSequence(at, after.text.length).toString()
                val moved = before.offset >= 0 && after.offset >= 0 && after.offset + at == before.offset + cursor + text.length
                if (moved && prefix.endsWith(left + text) && suffix.startsWith(right)) {
                    return ActionResult(true, "Insertion verified at the editor cursor.", insertionVerified = true)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: RuntimeException) { return uncertain }
        return uncertain
    }

    companion object { private val sequence = AtomicLong() }
}
