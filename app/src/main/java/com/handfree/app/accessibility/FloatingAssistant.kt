package com.handfree.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.handfree.app.R
import com.handfree.app.session.SessionPhase
import com.handfree.app.session.SessionState
import com.handfree.app.session.SessionStore
import com.handfree.app.session.VoiceSessionService
import com.handfree.app.session.caption
import kotlin.math.abs

/** Small Android accessibility overlay, independent of the activity and its navigation. */
class FloatingAssistant(private val service: AccessibilityService) {
    private val manager = service.getSystemService(WindowManager::class.java)
    private val blue = Color.rgb(50, 101, 219)
    private val ink = Color.rgb(23, 39, 70)
    private var root: LinearLayout? = null
    private var panel: LinearLayout? = null
    private var bubble: ImageButton? = null
    private var status: TextView? = null
    private var caption: TextView? = null
    private var approvalRow: LinearLayout? = null
    private var listeningControls: LinearLayout? = null
    private var approveButton: Button? = null
    private var declineButton: Button? = null
    private var expanded = false
    private var confirming = false
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.END; x = dp(10); y = dp(100) }

    fun render(state: SessionState) {
        if (!state.active) { close(); return }
        if (root == null) attach()
        status?.text = state.phase.label
        listeningControls?.visibility = if (state.phase == SessionPhase.Teaching) View.GONE else View.VISIBLE
        caption?.text = state.caption.ifBlank {
            state.events.lastOrNull()?.text ?: "আইকন টেনে সরান। নতুন নির্দেশ দিতে আবার শুনুন চাপুন।"
        }
        val needsApproval = state.confirmation != null
        if (needsApproval && !confirming) setExpanded(true)
        if (!needsApproval && confirming) setExpanded(false)
        if (!needsApproval || !confirming) caption?.scrollTo(0, 0)
        confirming = needsApproval
        approvalRow?.visibility = if (needsApproval) View.VISIBLE else View.GONE
        caption?.maxLines = if (needsApproval) 9 else 5
        caption?.movementMethod = if (needsApproval) ScrollingMovementMethod.getInstance() else null
        val approvalId = state.approvalId
        approveButton?.setOnClickListener { approvalId?.let { SessionStore.resolveApproval(it, true) } }
        declineButton?.setOnClickListener { approvalId?.let { SessionStore.resolveApproval(it, false) } }
        val color = when (state.phase) {
            SessionPhase.Speaking -> Color.rgb(115, 96, 200)
            SessionPhase.Paused -> Color.rgb(84, 100, 125)
            SessionPhase.Confirming -> Color.rgb(148, 91, 17)
            else -> blue
        }
        bubble?.background = rounded(color, 28)
        bubble?.contentDescription = "Hand Free ভাসমান আইকন · ${state.phase.label}"
    }

    fun setVisible(visible: Boolean) { root?.visibility = if (visible) View.VISIBLE else View.INVISIBLE }

    @SuppressLint("ClickableViewAccessibility")
    private fun attach() {
        val container = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        panel = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
            background = rounded(Color.WHITE, 20).apply { setStroke(dp(1), Color.rgb(204, 217, 245)) }
            elevation = dp(6).toFloat()
            visibility = if (expanded) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(268), LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
        }.also { controls ->
            status = TextView(service).apply { textSize = 14f; setTextColor(blue); setTypeface(typeface, android.graphics.Typeface.BOLD) }.also(controls::addView)
            caption = TextView(service).apply {
                textSize = 14f; setTextColor(ink); maxLines = 5
                setPadding(0, dp(10), 0, dp(8))
            }.also(controls::addView)
            controls.addView(LinearLayout(service).apply {
                listeningControls = this
                orientation = LinearLayout.HORIZONTAL
                addView(controlButton("আবার শুনুন") { SessionStore.requestListen() }, LinearLayout.LayoutParams(0, dp(48), 1f))
                addView(controlButton("বিরতি") { SessionStore.requestPause() }, LinearLayout.LayoutParams(0, dp(48), 1f))
            })
            approvalRow = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                visibility = View.GONE
                approveButton = controlButton("হ্যাঁ, করো") {}.also { addView(it, LinearLayout.LayoutParams(0, dp(48), 1f)) }
                declineButton = controlButton("বাতিল") {}.also { addView(it, LinearLayout.LayoutParams(0, dp(48), 1f)) }
            }.also(controls::addView)
            controls.addView(controlButton("সেশন থামান") {
                Demonstration.stop()
                SessionStore.finish()
                service.stopService(Intent(service, VoiceSessionService::class.java))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
            container.addView(controls)
        }
        bubble = ImageButton(service).apply {
            setImageResource(R.drawable.ic_notification)
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = rounded(blue, 28)
            elevation = dp(6).toFloat()
            minimumWidth = dp(56); minimumHeight = dp(56)
            setOnClickListener { setExpanded(!expanded) }
            var downX = 0f
            var downY = 0f
            var initialX = 0
            var initialY = 0
            var dragging = false
            val slop = ViewConfiguration.get(service).scaledTouchSlop
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY; initialX = params.x; initialY = params.y; dragging = false; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop) dragging = true
                        if (dragging) {
                            val metrics = service.resources.displayMetrics
                            params.x = (initialX + downX - event.rawX).toInt().coerceIn(0, (metrics.widthPixels - container.width).coerceAtLeast(0))
                            params.y = (initialY + event.rawY - downY).toInt().coerceIn(dp(24), (metrics.heightPixels - container.height - dp(24)).coerceAtLeast(dp(24)))
                            runCatching { manager.updateViewLayout(container, params) }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> { if (!dragging) view.performClick(); true }
                    MotionEvent.ACTION_CANCEL -> true
                    else -> false
                }
            }
        }.also { container.addView(it, LinearLayout.LayoutParams(dp(56), dp(56))) }
        runCatching { manager.addView(container, params) }.onSuccess { root = container }
    }

    private fun setExpanded(value: Boolean) {
        expanded = value
        panel?.visibility = if (value) View.VISIBLE else View.GONE
        root?.post {
            val container = root ?: return@post
            val metrics = service.resources.displayMetrics
            params.x = params.x.coerceAtMost((metrics.widthPixels - container.width).coerceAtLeast(0))
            params.y = params.y.coerceAtMost((metrics.heightPixels - container.height - dp(24)).coerceAtLeast(dp(24)))
            runCatching { manager.updateViewLayout(container, params) }
        }
    }

    private fun controlButton(label: String, action: () -> Unit) = Button(service).apply {
        text = label
        textSize = 13f
        setTextColor(blue)
        minHeight = dp(48)
        setOnClickListener { action() }
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).toInt()

    fun close() {
        root?.let { runCatching { manager.removeView(it) } }
        root = null; panel = null; bubble = null; caption = null; status = null; approvalRow = null
        approveButton = null; declineButton = null; listeningControls = null
        expanded = false; confirming = false
    }
}
