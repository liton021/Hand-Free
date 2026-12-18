package com.handfree.app

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** A separate, test-APK screen containing a real Android password field. Never shipped in the app. */
class ScreenFixtureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 140, 60, 60)
            isFocusableInTouchMode = true
            addView(TextView(this@ScreenFixtureActivity).apply { text = "Visible test screen"; textSize = 24f })
            addView(EditText(this@ScreenFixtureActivity).apply {
                id = View.generateViewId()
                hint = "Test password"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setText("MASK_THIS_PASSWORD")
                setSelectAllOnFocus(false)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 180))
            requestFocus()
        })
    }
}
