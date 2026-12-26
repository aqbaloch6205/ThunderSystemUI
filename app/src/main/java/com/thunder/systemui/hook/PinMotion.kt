package com.thunder.systemui.hook

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import java.util.WeakHashMap

/**
 * Motion for the glass lock screens: staggered entrance, key press bounce, shake on a wrong entry.
 * It only uses scale, translationX and transitionAlpha, which the stock bouncer animations leave alone,
 * and every animator ends at the resting value, so nothing can stay hidden.
 */
internal class PinMotion(private val root: View) {
    private val running = ArrayList<Animator>()
    private val pressed = WeakHashMap<View, Boolean>()
    private var shown = false
    private var wrong = false

    fun frame(on: Boolean, entry: View?, emergency: View?, title: PinGlass.Title?, pattern: Boolean, board: PinGlass.Board?) {
        if (!on) {
            finish()
            shown = false
            return
        }
        val keys = ArrayList<View>()
        keys(root, keys)
        val now = visible()
        if (now && !shown) enter(entry, keys, emergency, title, pattern, board)
        shown = now
        for (key in keys) press(key)
        shake(entry, title)
    }

    fun finish() = running.toList().forEach { it.end() }

    private fun visible(): Boolean {
        if (!root.isShown) return false
        var alpha = 1f
        var v: View? = root
        while (v != null) {
            alpha *= v.alpha
            v = v.parent as? View
        }
        return alpha > 0.05f
    }

    private fun keys(v: View, out: MutableList<View>) {
        val name = v.javaClass.simpleName
        if (name == "NumPadKey" || name == "NumPadButton") out.add(v)
        else if (v is ViewGroup) for (i in 0 until v.childCount) keys(v.getChildAt(i), out)
    }

    private fun enter(entry: View?, keys: List<View>, emergency: View?, title: PinGlass.Title?, pattern: Boolean, board: PinGlass.Board?) {
        finish()
        if (title != null) animate(0L, 320L, DecelerateInterpolator()) { title.enter = it }
        if (entry != null) pop(entry, 40L, if (pattern) 0.92f else 0.85f)
        if (board != null) animate(60L, 520L, LinearInterpolator()) { board.enter = it }
        // wave from the top left, in the order the keys sit on screen
        val at = IntArray(2)
        keys.sortedBy { it.getLocationInWindow(at); at[1] * 10 + at[0] }.forEachIndexed { i, key -> pop(key, 60L + i * 22L, 0.6f) }
        if (emergency != null) pop(emergency, 260L, 0.85f)
    }

    private fun pop(v: View, delay: Long, from: Float) {
        val spring = OvershootInterpolator(1.6f)
        animate(delay, 360L, LinearInterpolator()) { t ->
            val s = from + (1f - from) * spring.getInterpolation(t)
            v.scaleX = s
            v.scaleY = s
            v.transitionAlpha = minOf(1f, t * 2f)
        }
    }

    private fun animate(delay: Long, time: Long, curve: android.animation.TimeInterpolator, step: (Float) -> Unit) {
        step(0f)
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.startDelay = delay
        a.duration = time
        a.interpolator = curve
        a.addUpdateListener { step(it.animatedValue as Float) }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                step(1f)
                running.remove(animation)
            }
        })
        running.add(a)
        a.start()
    }

    /** The pressed state redraws the key, so it is seen here without touching the stock touch listeners. */
    private fun press(key: View) {
        val down = key.isPressed
        if (pressed.put(key, down) == down || running.isNotEmpty()) return
        val s = if (down) 0.9f else 1f
        key.animate().scaleX(s).scaleY(s).setDuration(if (down) 70L else 220L)
            .setInterpolator(if (down) DecelerateInterpolator() else OvershootInterpolator(3f)).start()
    }

    /** Shake the box once when the stock message turns into "Wrong PIN / password / pattern". */
    private fun shake(entry: View?, title: PinGlass.Title?) {
        val message = title?.message.orEmpty()
        val res = root.resources
        val now = message.isNotEmpty() && arrayOf("kg_wrong_pin", "kg_wrong_password", "kg_wrong_pattern").any {
            val id = res.getIdentifier(it, "string", root.context.packageName)
            id != 0 && message.startsWith(res.getString(id))
        }
        if (now && !wrong && entry != null) {
            val d = res.displayMetrics.density
            animate(0L, 420L, LinearInterpolator()) { t ->
                entry.translationX = (Math.sin(t * Math.PI * 6) * (1f - t) * 14 * d).toFloat()
            }
        }
        wrong = now
    }
}
