package com.handfree.app

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A separate, test-APK screen containing a real Android password field. Never shipped in the app. */
class ScreenFixtureActivity : Activity() {
    companion object {
        @Volatile var lastEditorAction: Int = -1
        @Volatile var scrollOffset: Int = 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lastEditorAction = -1
        scrollOffset = 0
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        val search = EditText(this).apply {
            hint = "Search fixture"
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                lastEditorAction = actionId
                actionId == EditorInfo.IME_ACTION_SEARCH
            }
            // Model an app that explicitly exposes and handles Enter on its focused editor.
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (host.isFocused) info.addAction(AccessibilityAction.ACTION_IME_ENTER)
                }

                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                    if (action != AccessibilityAction.ACTION_IME_ENTER.id || !host.isFocused) {
                        return super.performAccessibilityAction(host, action, args)
                    }
                    (host as EditText).onEditorAction(EditorInfo.IME_ACTION_SEARCH)
                    return true
                }
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 120, 60, 60)
            addView(TextView(this@ScreenFixtureActivity).apply { text = "Visible test screen"; textSize = 24f })
            addView(EditText(this@ScreenFixtureActivity).apply {
                id = View.generateViewId()
                hint = "Test password"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setText("MASK_THIS_PASSWORD")
                setSelectAllOnFocus(false)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 180))
            addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 150))
            val list = object : ScrollView(this@ScreenFixtureActivity) {
                override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(info)
                    info.isScrollable = false
                    info.removeAction(AccessibilityAction.ACTION_SCROLL_DOWN)
                    info.removeAction(AccessibilityAction.ACTION_SCROLL_UP)
                    info.removeAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
                    info.removeAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
                }
            }.apply {
                contentDescription = "Gesture-only list"
                setOnScrollChangeListener { _, _, y, _, _ -> scrollOffset = y }
                addView(LinearLayout(this@ScreenFixtureActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    repeat(24) { index ->
                        addView(TextView(this@ScreenFixtureActivity).apply {
                            text = "List item ${index + 1}"
                            minHeight = 160
                        })
                    }
                })
            }
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        search.requestFocus()
    }
}
