package com.thunder.systemui.hook

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.thunder.systemui.BarLayout
import java.util.WeakHashMap

/**
 * Size and position of the status bar halves (see BarLayout). SystemUI's PhoneStatusBarView (home) and
 * KeyguardStatusBarView (lock screen) call ThunderHooks.statusBar(view) once they are inflated; this finds the two
 * halves by their place in the layout and scales / moves them. A half that is left at the defaults is never touched,
 * so SystemUI's own animations keep working until the person changes something.
 */
internal object BarTuner {
    private val seen = WeakHashMap<View, Boolean>()
    private val touched = WeakHashMap<View, Boolean>()
    private val watched = WeakHashMap<View, Boolean>()
    @Volatile private var cfg = BarLayout()

    fun install(root: View) {
        synchronized(seen) { if (seen.put(root, true) != null) return }
        val lock = root.javaClass.name.contains("Keyguard")
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = apply(root, lock)
        }
        fun register() {
            root.context.contentResolver.registerContentObserver(Settings.System.getUriFor(BarLayout.KEY), false, observer)
            apply(root, lock)
        }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = register()
            override fun onViewDetachedFromWindow(v: View) {
                try { root.context.contentResolver.unregisterContentObserver(observer) } catch (_: Throwable) {}
            }
        })
        // the halves get their size after the first layout, and SystemUI lays the bar out again at times
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> apply(root, lock, reload = false) }
        if (root.isAttachedToWindow) register() else apply(root, lock)
    }

    private fun apply(root: View, lock: Boolean, reload: Boolean = true) {
        try {
            if (reload) cfg = BarLayout.load(root.context.contentResolver)
            val (start, end) = halves(root, lock)
            attach(start, lock, false)
            attach(end, lock, true)
        } catch (_: Throwable) {}
    }

    private fun attach(v: View?, lock: Boolean, end: Boolean) {
        v ?: return
        place(v, lock, end)
        synchronized(watched) {
            if (watched.put(v, true) != null) return
        }
        v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ -> place(view, lock, end) }
    }

    private fun place(v: View, lock: Boolean, end: Boolean) {
        val c = cfg
        if (c.isDefault(lock, end)) {
            if (synchronized(touched) { touched.remove(v) } != null) {
                v.scaleX = 1f; v.scaleY = 1f; v.translationX = 0f; v.translationY = 0f
            }
            return
        }
        synchronized(touched) { touched[v] = true }
        val d = v.resources.displayMetrics.density
        val rtl = v.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val rightEdge = end != rtl // the half that sits on the physical right
        v.pivotX = if (rightEdge) v.width.toFloat() else 0f
        v.pivotY = v.height / 2f
        val s = c.get(lock, end, 0) / 100f
        v.scaleX = s
        v.scaleY = s
        v.translationX = c.get(lock, end, 1) * d
        v.translationY = c.get(lock, end, 2) * d
    }

    /** (start half, end half) of the bar: clock side and icon side. */
    private fun halves(root: View, lock: Boolean): Pair<View?, View?> {
        if (root !is ViewGroup) return null to null
        if (lock) {
            // keyguard_status_bar: the icon area is the LinearLayout, the carrier name the other one
            var start: View? = null
            var end: View? = null
            for (i in 0 until root.childCount) {
                val ch = root.getChildAt(i)
                if (ch.javaClass.name.endsWith("CarrierText")) start = ch
                else if (ch is LinearLayout && end == null) end = ch
            }
            return start to end
        }
        // status_bar: the LinearLayout with three children (start container, cutout space, end container)
        for (i in 0 until root.childCount) {
            val ch = root.getChildAt(i)
            if (ch is LinearLayout && ch.childCount >= 3) return ch.getChildAt(0) to ch.getChildAt(ch.childCount - 1)
        }
        return null to null
    }
}
