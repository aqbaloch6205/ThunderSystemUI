package com.thunder.systemui.hook

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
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
    private val origH = WeakHashMap<View, Int>()
    @Volatile private var cfg = BarLayout()
    @Volatile private var keep = true
    @Volatile var controller: java.lang.ref.WeakReference<Any?>? = null

    fun install(root: View) {
        synchronized(seen) { if (seen.put(root, true) != null) return }
        val lock = root.javaClass.name.contains("Keyguard")
        if (!lock) {
            // follow the Wi-Fi / signal tint of this bar for the battery drawn inside the ROM's slot
            val ids = listOf("wifi_signal", "mobile_signal")
                .map { root.resources.getIdentifier(it, "id", "com.android.systemui") }.filter { it != 0 }
            val watch = android.view.ViewTreeObserver.OnPreDrawListener {
                for (id in ids) {
                    val icon = root.findViewById<View>(id) as? android.widget.ImageView ?: continue
                    val tint = icon.imageTintList ?: continue
                    if (icon.isShown) {
                        BatteryRender.barTint(tint.getColorForState(icon.drawableState, tint.defaultColor))
                        break
                    }
                }
                true
            }
            root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnPreDrawListener(watch)
                override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnPreDrawListener(watch)
            })
            if (root.isAttachedToWindow) root.viewTreeObserver.addOnPreDrawListener(watch)
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (uri != null && PADDING_KEYS.any { uri.lastPathSegment == it }) refreshPaddings(root, lock)
                apply(root, lock)
            }
        }
        fun register() {
            root.context.contentResolver.registerContentObserver(Settings.System.getUriFor(BarLayout.KEY), false, observer)
            // the ROM's own extra paddings of the bar are read once at inflate: watch them too
            for (k in PADDING_KEYS) root.context.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, observer)
            // everything the bar height depends on: no restart needed any more
            for (k in listOf(BarLayout.KEEP, BarLayout.HEIGHT, com.thunder.systemui.BatteryCustom.KEY, com.thunder.systemui.StatusKeys.BATTERY_STYLE, com.thunder.systemui.StatusKeys.SPEED, com.thunder.systemui.StatusKeys.SMALL_TYPE)) {
                root.context.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, observer)
            }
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
            if (reload) {
                cfg = BarLayout.load(root.context.contentResolver)
                keep = BarLayout.keep(root.context.contentResolver)
            }
            val (start, end) = halves(root, lock)
            if (reload) refreshHeight(root, lock)
            if (!lock) StockSpeed.sync(root) // the ROM's own speed view hides while ours (on the signal icon) is on
            syncHeight(root, lock)
            attach(root, root, lock, 2)
            attach(start, root, lock, 0)
            attach(end, root, lock, 1)
        } catch (_: Throwable) {}
    }

    private val PADDING_KEYS = listOf("statusbar_extra_padding_start", "statusbar_extra_padding_top", "statusbar_extra_padding_end")

    /** The lock screen bar re-reads the paddings (loadDimens), the home bar lays itself out again. */
    private fun refreshPaddings(root: View, lock: Boolean) {
        try {
            if (lock) {
                root.javaClass.getMethod("loadDimens").invoke(root)
                root.javaClass.getMethod("updatePaddings").invoke(root)
            } else {
                root.javaClass.getMethod("updateStatusBarHeight").invoke(root)
            }
            root.requestLayout()
        } catch (_: Throwable) {}
    }

    /** A changed height reaches the real window at once: the controller re-reads it, and the home bar view follows. */
    private fun refreshHeight(root: View, lock: Boolean) {
        if (lock) return
        try { controller?.get()?.let { it.javaClass.getMethod("refreshStatusBarHeight").invoke(it) } } catch (_: Throwable) {}
        try { root.javaClass.getMethod("updateStatusBarHeight").invoke(root) } catch (_: Throwable) {}
    }

    /** The lock screen bar gets the same extra height as the home bar window, so both have the same room. */
    private fun syncHeight(root: View, lock: Boolean) {
        if (!lock) return
        val lp = root.layoutParams ?: return
        val orig = synchronized(origH) { origH.getOrPut(root) { lp.height } }
        if (orig <= 0) return // match_parent / wrap_content: nothing to add to
        val want = orig + BarLayout.extraPx(root.context)
        if (lp.height != want) { lp.height = want; root.layoutParams = lp }
    }

    private fun attach(v: View?, root: View, lock: Boolean, part: Int) {
        v ?: return
        place(v, root, lock, part)
        synchronized(watched) {
            if (watched.put(v, true) != null) return
        }
        v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ -> place(view, root, lock, part) }
    }

    /** [part]: 0 = left half, 1 = right half, 2 = the whole bar (the root view itself). */
    private fun place(v: View, root: View, lock: Boolean, part: Int) {
        val c = cfg
        if (c.isIdentity(lock, part)) {
            if (synchronized(touched) { touched.remove(v) } != null) {
                v.scaleX = 1f; v.scaleY = 1f; v.translationX = 0f; v.translationY = 0f
            }
            return
        }
        synchronized(touched) { touched[v] = true }
        // scaled or moved content must never be cut by the bounds of a parent
        (v as? android.view.ViewGroup)?.let { it.clipChildren = false; it.clipToPadding = false }
        var up = v.parent
        for (i in 0 until 4) {
            (up as? android.view.ViewGroup)?.let { it.clipChildren = false; it.clipToPadding = false }
            up = up?.parent
        }
        val d = v.resources.displayMetrics.density
        val rtl = v.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val whole = part == 2
        val rightEdge = !whole && ((part == 1) != rtl) // the half that sits on the physical right
        val w = v.width.toFloat()
        val h = v.height.toFloat()
        v.pivotX = if (whole) w / 2f else if (rightEdge) w else 0f
        v.pivotY = h / 2f
        var s = c.get(lock, part, 0) / 100f
        var tx = c.get(lock, part, 1) * d
        var ty = c.get(lock, part, 2) * d
        if (keep && w > 0f && h > 0f) {
            // the icons are about 18 dp high: a half may grow until they touch the edge of the bar; the whole bar may
            // not grow at all, because the window around it is not any bigger (raise the bar height for room)
            val icon = minOf(h, 18f * d)
            s = s.coerceAtMost(if (whole) 1f else (h / icon).coerceAtLeast(1f))
            val room = if (whole) (h - h * s) / 2f else (h - icon * s) / 2f
            ty = ty.coerceIn(-room.coerceAtLeast(0f), room.coerceAtLeast(0f))
            val rw = root.width.toFloat()
            if (whole) {
                val rx = ((rw - w * s) / 2f).coerceAtLeast(0f)
                tx = tx.coerceIn(-rx, rx)
            } else if (rw > 0f) {
                val lo: Float
                val hi: Float
                if (rightEdge) { lo = -(v.right - w * s); hi = rw - v.right } else { lo = -v.left.toFloat(); hi = rw - v.left - w * s }
                if (lo <= hi) tx = tx.coerceIn(lo, hi)
            }
        }
        v.scaleX = s
        v.scaleY = s
        v.translationX = tx
        v.translationY = ty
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
