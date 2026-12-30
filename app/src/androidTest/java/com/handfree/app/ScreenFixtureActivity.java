package com.handfree.app;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.MotionEvent;
import android.widget.SeekBar;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Runs in the test APK's own process, where only Android framework classes are needed. */
public class ScreenFixtureActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(60, 120, 60, 60);
        screen.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        TextView status = new TextView(this);
        status.setText("Visible test screen");
        screen.addView(status);

        if (getIntent().getBooleanExtra("document", false)) {
            EditText body = new EditText(this);
            body.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            body.setImeOptions(EditorInfo.IME_ACTION_NONE);
            body.setText("Start | end");
            body.setMinLines(3);
            body.setShowSoftInputOnFocus(false);
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                // Simulate an editor which accepts keyboard input but refuses whole-field replacement.
                body.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
                        if (action == AccessibilityNodeInfo.ACTION_SET_TEXT) return false;
                        return super.performAccessibilityAction(host, action, args);
                    }
                });
            }
            screen.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
            setContentView(screen);
            body.requestFocus();
            body.setSelection(6);
            return;
        }

        if (getIntent().getBooleanExtra("precision", false)) {
            status.setText("Canvas ready");
            Button battery = new Button(this);
            battery.setText("Battery");
            battery.setAllCaps(false);
            battery.setOnClickListener(v -> status.setText("Battery saver"));
            screen.addView(battery);
            SeekBar level = new SeekBar(this);
            level.setMax(100);
            level.setProgress(15);
            level.setContentDescription("Level");
            screen.addView(level, new LinearLayout.LayoutParams(-1, 160));
            View canvas = new View(this) {
                private float start, span;
                private boolean pinch;
                @Override public boolean onTouchEvent(MotionEvent event) {
                    int action = event.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        start = event.getX();
                        pinch = false;
                    } else if (event.getPointerCount() == 2) {
                        float width = Math.abs(event.getX(0) - event.getX(1));
                        if (!pinch) { pinch = true; span = width; }
                        if (Math.abs(width - span) > 35) status.setText(width > span ? "Zoomed in" : "Zoomed out");
                    } else if (action == MotionEvent.ACTION_UP && !pinch && event.getX() > start + 30) {
                        status.setText("Dragged right");
                    }
                    return true;
                }
            };
            canvas.setBackgroundColor(0xffd9e6fe);
            canvas.setContentDescription("Precision canvas");
            canvas.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            screen.addView(canvas, new LinearLayout.LayoutParams(-1, 0, 1f));
            setContentView(screen);
            return;
        }

        EditText password = new EditText(this);
        password.setHint("Test password");
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setText("MASK_THIS_PASSWORD");
        screen.addView(password, new LinearLayout.LayoutParams(-1, 130));

        EditText otp = new EditText(this);
        otp.setHint("Verification code (OTP)");
        otp.setInputType(InputType.TYPE_CLASS_NUMBER);
        otp.setText("864275");
        screen.addView(otp, new LinearLayout.LayoutParams(-1, 130));

        EditText search = new EditText(this);
        search.setHint("Search fixture");
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setShowSoftInputOnFocus(false);
        search.setOnEditorActionListener((field, actionId, event) -> {
            status.setText("Editor action: " + actionId);
            return true;
        });
        // Deliberately model an app that exposes ACTION_IME_ENTER on its focused editor.
        search.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (host.isFocused()) {
                    info.addAction(AccessibilityAction.ACTION_IME_ENTER);
                }
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == AccessibilityAction.ACTION_IME_ENTER.getId() && host.isFocused()) {
                    search.onEditorAction(search.getImeOptions());
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
        screen.addView(search, new LinearLayout.LayoutParams(-1, 130));

        Button send = new Button(this);
        send.setText("Send message");
        send.setOnClickListener(view -> status.setText("Message sent in fixture"));
        screen.addView(send);

        ScrollView list = new ScrollView(this) {
            @Override
            public void fling(int velocityY) {
                // Make the observed post-gesture screen stationary when the drag ends.
            }

            @Override
            public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setScrollable(false);
                info.removeAction(AccessibilityAction.ACTION_SCROLL_DOWN);
                info.removeAction(AccessibilityAction.ACTION_SCROLL_UP);
                info.removeAction(AccessibilityAction.ACTION_SCROLL_FORWARD);
                info.removeAction(AccessibilityAction.ACTION_SCROLL_BACKWARD);
            }
        };
        list.setContentDescription("Gesture-only list");
        list.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (oldY == 0 && y > 0) {
                status.setText("List scrolled");
            }
        });
        LinearLayout items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        for (int i = 1; i <= 24; i++) {
            TextView row = new TextView(this);
            row.setText("List item " + i);
            row.setMinHeight(160);
            items.addView(row);
        }
        list.addView(items);
        screen.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(screen);
        search.requestFocus();
    }
}
