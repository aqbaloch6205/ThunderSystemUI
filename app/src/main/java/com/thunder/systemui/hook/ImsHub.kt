package com.thunder.systemui.hook

import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import com.thunder.systemui.ImsArt
import com.thunder.systemui.StatusKeys
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * One call icon per SIM, in the place of the ROM's VoLTE icon.
 *
 * The ROM draws TWO call icons: the old one inside the mobile signal group (the "VOLTE" box with the SIM number, left of the
 * signal) and the newer IMS pipeline icon (a separate status bar icon, further left). That is why one SIM showed two icons
 * and two SIMs showed four. Our style is drawn in the old icon's place ([ImsIconDrawable] with `legacy`), and while that
 * works the pipeline icon draws nothing ([pipelineHidden]), so there is exactly one.
 *
 * Nothing here needs a smali change: the mobile group is known from the "type" op, the pipeline icon from the "ims" op.
 * Whenever the old icon cannot be found the pipeline icon stays visible (with our style), so an icon is never lost.
 * With "One icon only" off, nothing is hidden and both icons get the style.
 *
 * The ROM may put its own drawable into the old icon again at any time (setImageResource), so every frame of the mobile
 * group is checked in a pre-draw listener (one class check) and our drawable is put back before the frame is drawn.
 */
internal object ImsHub {
    private const val SCAN_EVERY_MS = 3000L

    private class Watch(val group: View) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private var img: WeakReference<ImageView>? = null
        private var lastScan = 0L
        var names = ""
            private set

        init {
            group.addOnAttachStateChangeListener(this)
            if (group.isAttachedToWindow) onViewAttachedToWindow(group)
        }

        // listed only while attached: the map is weak on the view, a Watch that stayed in it would keep the view alive
        override fun onViewAttachedToWindow(v: View) {
            watches[v] = this
            v.viewTreeObserver.removeOnPreDrawListener(this)
            v.viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onViewDetachedFromWindow(v: View) {
            v.viewTreeObserver.removeOnPreDrawListener(this)
            watches.remove(v)
        }

        /** True when a frame has to be drawn again because the icon was just changed. */
        override fun onPreDraw(): Boolean = try { !sync(this) } catch (_: Throwable) { true }

        /** The ROM's VoLTE ImageView of this mobile group (found by its id name), null when there is none. */
        fun image(): ImageView? {
            img?.get()?.let { if (it.isAttachedToWindow) return it }
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastScan < SCAN_EVERY_MS && lastScan != 0L) return null
            lastScan = now
            val hits = ArrayList<ImageView>()
            find(group, 0, hits)
            if (hits.isEmpty()) {
                // not inside the group: look in the whole status bar for a VoLTE icon that is not ours
                val root = group.rootView
                if (root !== group) find(root, 0, hits, skipGroups = true)
            }
            val first = hits.firstOrNull()
            names = hits.joinToString(",") { idName(it) }
            img = first?.let { WeakReference(it) }
            if (first != null) refreshAll()
            return first
        }

        fun found(): Boolean = img?.get()?.isAttachedToWindow == true
    }

    private val watches: MutableMap<View, Watch> = Collections.synchronizedMap(WeakHashMap<View, Watch>())
    private var lastDiag = ""

    // ---- finding the views -----------------------------------------------------------------------------------------

    private fun idName(v: View): String =
        if (v.id == View.NO_ID) "" else try { v.resources.getResourceEntryName(v.id) } catch (_: Throwable) { "" }

    private fun isVolteName(n: String): Boolean =
        n.contains("volte", true) || n.contains("vonr", true) || n.contains("vowifi", true)

    private fun find(v: View, depth: Int, out: MutableList<ImageView>, skipGroups: Boolean = false) {
        if (depth > 14) return
        if (v is ImageView && isVolteName(idName(v))) {
            val d = v.drawable
            if (!(d is ImsIconDrawable && !d.legacy)) out += v // never the pipeline icon (it is ours too, but not the old one)
        }
        if (v is ViewGroup) {
            val cls = v.javaClass.name
            if (cls.endsWith("SingleBindableStatusBarIconView")) return // the pipeline icon sits in its own view
            if (skipGroups && depth > 0 && cls.endsWith("ModernStatusBarMobileView")) return // another SIM's group
            for (i in 0 until v.childCount) find(v.getChildAt(i), depth + 1, out, skipGroups)
        }
    }

    /** A mobile signal group of the status bar (called from the "type" op for every SIM). */
    fun attach(view: View?) {
        val g = Oem.group(view) ?: return
        if (!watches.containsKey(g)) Watch(g) // lists itself once attached
        val w = watches[g] ?: return
        w.image() // look now, not only at the next frame
        relook(w) // the SIM / technology may have changed since the icon was wrapped
        diag(g.context)
    }

    /** All mobile groups of the window of [view] (called from the "ims" op: the pipeline icon was just bound). */
    fun attachAll(view: View?) {
        val root = view?.rootView ?: return
        fun walk(v: View, depth: Int) {
            if (depth > 14) return
            if (v.javaClass.name.endsWith("ModernStatusBarMobileView")) { attach(v); return }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), depth + 1)
        }
        walk(root, 0)
    }

    // ---- state -----------------------------------------------------------------------------------------------------

    private fun style(ctx: Context) = StatusKeys.int(ctx.contentResolver, StatusKeys.IMS_STYLE, ImsArt.STOCK)

    /** "One icon only" (default on). */
    private fun one(ctx: Context) = StatusKeys.int(ctx.contentResolver, StatusKeys.IMS_ONE, 1) != 0

    private fun styled(ctx: Context): Boolean = style(ctx) in 1 until ImsArt.count

    @Volatile private var take = -1 // cached takeOver(): -1 unknown, 0 no, 1 yes (reset by reloadAll)

    /** Our style replaces the ROM's VoLTE icon (and the pipeline one is hidden). */
    private fun takeOver(ctx: Context): Boolean {
        var t = take
        if (t < 0) {
            t = if (styled(ctx) && one(ctx)) 1 else 0
            take = t
        }
        return t == 1
    }

    /** True while the pipeline icon must draw nothing: a style is picked, "One icon only" is on and the old VoLTE icon was found. */
    fun pipelineHidden(ctx: Context): Boolean =
        takeOver(ctx) && synchronized(watches) { watches.values.any { it.found() } }

    /** Technology of the old icon, read from the drawable resource the ROM put in (its name), LTE when unknown. */
    private fun techOf(img: ImageView): Int = try {
        val f = ImageView::class.java.getDeclaredField("mResource")
        f.isAccessible = true
        val name = img.resources.getResourceEntryName(f.getInt(img)).lowercase()
        when {
            name.contains("vonr") || name.contains("_nr") -> ImsArt.TECH_NR
            name.contains("wifi") -> ImsArt.TECH_WIFI
            else -> ImsArt.TECH_LTE
        }
    } catch (_: Throwable) {
        ImsArt.TECH_LTE
    }

    /** No SIM number with one SIM, otherwise the number of the SIM this mobile group belongs to. */
    private fun kindOf(group: View): Int {
        val subs = DualSim.subs(group.context)
        if (subs.size < 2) return ImsArt.SINGLE
        val id = DualSim.subIdOfView(group) ?: return ImsArt.SINGLE
        return when (subs.indexOf(id)) {
            0 -> ImsArt.SIM1
            1 -> ImsArt.SIM2
            else -> ImsArt.SINGLE
        }
    }

    /** One check of the old VoLTE icon of a group, true when it was changed. */
    private fun sync(w: Watch): Boolean {
        val ctx = w.group.context
        val img = w.image() ?: return false
        val cur = img.drawable
        if (!takeOver(ctx)) {
            // back to the ROM's own icon
            if (cur is ImsIconDrawable && cur.legacy) {
                img.setImageDrawable(cur.stock)
                return true
            }
            return false
        }
        if (cur is ImsIconDrawable) return false // already ours (the look is re-read in relook, not every frame)
        if (cur == null) return false // the ROM shows no VoLTE here (not registered)
        val d = ImsIconDrawable(ctx, -1, techOf(img), kindOf(w.group), cur.mutate(), legacy = true)
        img.setImageDrawable(d)
        return true
    }

    /** Technology and SIM number of a wrapped old icon (not every frame: it asks telephony). */
    private fun relook(w: Watch) {
        val img = w.image() ?: return
        val d = img.drawable
        if (d is ImsIconDrawable && d.legacy) d.setLook(techOf(img), kindOf(w.group))
    }

    /** Settings changed (style, "One icon only"): everything is checked again. */
    fun reloadAll() {
        take = -1
        for (w in synchronized(watches) { watches.values.toList() }) {
            try {
                if (sync(w)) w.group.invalidate()
                relook(w)
            } catch (_: Throwable) {}
        }
        ImsIconDrawable.reloadAll()
        synchronized(watches) { watches.values.firstOrNull() }?.let { diag(it.group.context) }
    }

    /** A legacy icon was found: the pipeline icon has to re-check whether it is hidden. */
    private fun refreshAll() {
        ImsIconDrawable.reloadAll()
    }

    /** One line for the Thunder page: what was found, so a "still two icons" report can be answered at a glance. */
    private fun diag(ctx: Context) {
        try {
            val all = synchronized(watches) { watches.values.toList() }
            val found = all.filter { it.found() }
            val s = "groups=${all.size} legacyVolte=${if (found.isEmpty()) "not found" else found.joinToString("+") { it.names.ifEmpty { "?" } }}" +
                " mode=${if (takeOver(ctx)) "one icon" else "both icons"} pipeline=${if (pipelineHidden(ctx)) "hidden" else "shown"}"
            if (s != lastDiag) {
                lastDiag = s
                Settings.System.putString(ctx.contentResolver, StatusKeys.IMS_DIAG, s)
            }
        } catch (_: Throwable) {
        }
    }
}
