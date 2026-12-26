package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** The quick reply box: a focusable window of its own, because the island's windows never take the keyboard. */
@SuppressLint("StaticFieldLeak", "ViewConstructor")
internal object LandReply {
    private var box: LinearLayout? = null

    fun open(app: Context, who: String, message: String, action: Notification.Action, sent: () -> Unit) {
        close()
        val input = action.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: return
        val ctx = ContextThemeWrapper(app, android.R.style.Theme_DeviceDefault)
        val d = ctx.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = r * d }

        val field = EditText(ctx).apply {
            hint = input.label ?: "Reply"
            setTextColor(Color.WHITE); setHintTextColor(0x80FFFFFF.toInt())
            textSize = 15f; maxLines = 4
            background = round(0x1FFFFFFF, 20)
            setPadding(px(14), px(10), px(14), px(10))
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setRawInputType(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES)
        }
        fun send() {
            val words = field.text.toString().trim()
            if (words.isEmpty()) return
            try {
                val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                val results = Bundle().apply { putCharSequence(input.resultKey, words) }
                RemoteInput.addResultsToIntent(action.remoteInputs, fill, results)
                action.actionIntent.send(app, 0, fill)
                sent()
                close()
            } catch (t: PendingIntent.CanceledException) {
                Log.w("Thunderland", "reply", t)
                field.error = "Could not send"
            }
        }
        field.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { send(); true } else false }

        val root = object : LinearLayout(ctx) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) close(); return true }
                return super.dispatchKeyEvent(e)
            }
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent): Boolean {
                // a touch outside closes it, but never throws away typed words
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE && field.text.isEmpty()) close()
                return true
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = round(Color.BLACK, 30)
            setPadding(px(16), px(14), px(16), px(14))
        }
        fun words(s: String, size: Float, color: Int, lines: Int) = TextView(ctx).apply {
            text = s; textSize = size; setTextColor(color); maxLines = lines
            setPadding(px(4), 0, px(4), px(4))
        }
        root.addView(words(who, 15f, Color.WHITE, 1))
        root.addView(words(message, 13f, 0xB3FFFFFF.toInt(), 3))
        val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(6), 0, 0) }
        row.addView(field, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(ctx).apply {
            text = "Send"; textSize = 15f; setTextColor(Color.WHITE)
            background = round(0xFF2F7BFF.toInt(), 20)
            setPadding(px(16), px(10), px(16), px(10))
            setOnClickListener { send() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = px(8) })
        root.addView(row)

        val screen = ctx.resources.displayMetrics.widthPixels
        val lp = WindowManager.LayoutParams(minOf(screen - px(12), px(400)), WindowManager.LayoutParams.WRAP_CONTENT, 2020,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = px(40)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            title = "ThunderlandReply"
        }
        try {
            ctx.getSystemService(WindowManager::class.java).addView(root, lp)
            box = root
            field.requestFocus()
            field.postDelayed({ ctx.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }, 200L)
        } catch (t: Throwable) { Log.w("Thunderland", "reply window", t) }
    }

    fun close() {
        val v = box ?: return
        box = null
        try { v.context.getSystemService(WindowManager::class.java).removeViewImmediate(v) } catch (_: Throwable) {}
    }
}
