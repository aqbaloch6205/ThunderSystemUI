package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.content.Context
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import com.thunder.systemui.SignalArt
import com.thunder.systemui.StatusKeys

/**
 * Replaces the ROM's own (Compose) stacked dual SIM icon with the picked signal style. It sits next to the ComposeView
 * inside the same status bar slot, so SystemUI still decides when the slot is shown. With Stock picked and stacking off
 * the ROM's icon stays.
 */
@SuppressLint("ViewConstructor")
internal class StackedIconView private constructor(ctx: Context, private val original: View) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var style = 0
    private var dimEmpty = true
    private var color = 0xFFFFFFFF.toInt()
    private val callbacks = ArrayList<Pair<TelephonyManager, TelephonyCallback>>()

    private val settings = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val subsChanged = object : SubscriptionManager.OnSubscriptionsChangedListener() {
        override fun onSubscriptionsChanged() {
            listen()
            refresh()
        }
    }
    // the status bar tint is not passed to us: follow the clock, which is tinted with the other icons
    private val tintWatch = ViewTreeObserver.OnPreDrawListener {
        val c = clockColor()
        if (c != color) {
            color = c
            invalidate()
        }
        true
    }

    private fun clockColor(): Int {
        val id = resources.getIdentifier("clock", "id", "com.android.systemui")
        return (if (id != 0) rootView.findViewById<View>(id) as? TextView else null)?.currentTextColor ?: 0xFFFFFFFF.toInt()
    }

    private fun int(key: String, def: Int): Int =
        try { Settings.System.getInt(context.contentResolver, key, def) } catch (_: Throwable) { def }

    private fun refresh() {
        style = int(StatusKeys.SIGNAL_STYLE, SignalArt.THUNDER_SIGNAL)
        dimEmpty = int(StatusKeys.DIM_EMPTY, 1) != 0
        val wanted = style in 1 until SignalArt.count(true) || int(StatusKeys.DUAL_STACK, 0) != 0
        val ours = wanted && DualSim.subs(context).size >= 2
        // OEM look on: the data SIM's own icon draws type + arrows + both SIMs (OemSignalDrawable), so this extra icon and the ROM's stay hidden
        val oem = ours && Oem.enabled(context)
        visibility = if (ours && !oem) VISIBLE else GONE
        original.visibility = if (ours) GONE else VISIBLE
        invalidate()
    }

    private fun stopListening() {
        for ((tm, cb) in callbacks) try { tm.unregisterTelephonyCallback(cb) } catch (_: Throwable) {}
        callbacks.clear()
    }

    @SuppressLint("MissingPermission") // SystemUI holds READ_PHONE_STATE
    private fun listen() {
        stopListening()
        val base = context.getSystemService(TelephonyManager::class.java) ?: return
        for (id in DualSim.subs(context).take(2)) {
            try {
                val tm = base.createForSubscriptionId(id)
                val cb = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
                    override fun onSignalStrengthsChanged(signalStrength: SignalStrength) = invalidate()
                }
                tm.registerTelephonyCallback(context.mainExecutor, cb)
                callbacks.add(tm to cb)
            } catch (_: Throwable) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        for (k in listOf(StatusKeys.SIGNAL_STYLE, StatusKeys.DIM_EMPTY, StatusKeys.DUAL_STACK, StatusKeys.SMALL_TYPE)) {
            context.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, settings)
        }
        try {
            context.getSystemService(SubscriptionManager::class.java)?.addOnSubscriptionsChangedListener(context.mainExecutor, subsChanged)
        } catch (_: Throwable) {
        }
        viewTreeObserver.addOnPreDrawListener(tintWatch)
        listen()
        refresh()
    }

    override fun onDetachedFromWindow() {
        context.contentResolver.unregisterContentObserver(settings)
        try {
            context.getSystemService(SubscriptionManager::class.java)?.removeOnSubscriptionsChangedListener(subsChanged)
        } catch (_: Throwable) {
        }
        viewTreeObserver.removeOnPreDrawListener(tintWatch)
        stopListening()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension((SignalArt.BOX_W * d).toInt(), resolveSize((SignalArt.BOX_H * d).toInt(), heightMeasureSpec))
    }

    override fun onDraw(c: Canvas) {
        val iconH = SignalArt.BOX_H * resources.displayMetrics.density
        val (one, two) = DualSim.levels(context)
        c.save()
        c.translate(0f, (height - iconH) / 2f)
        SignalArt.drawStacked(c, style, one, two, width.toFloat(), iconH, color, dimEmpty, paint)
        c.restore()
    }

    companion object {
        /** [compose] is the ComposeView of the ROM's stacked icon; called once per status bar. */
        fun install(compose: View) {
            compose.post {
                val parent = compose.parent as? ViewGroup ?: return@post
                if ((0 until parent.childCount).any { parent.getChildAt(it) is StackedIconView }) return@post
                parent.addView(
                    StackedIconView(parent.context, compose), parent.indexOfChild(compose) + 1,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
            }
        }
    }
}
