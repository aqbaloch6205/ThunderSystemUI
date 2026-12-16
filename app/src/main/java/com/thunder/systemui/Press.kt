package com.thunder.systemui

import android.view.MotionEvent
import android.view.View

/** Small press feedback shared by cards (same as Styles). */
@android.annotation.SuppressLint("ClickableViewAccessibility")
internal fun View.pressScale() {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        false
    }
}
