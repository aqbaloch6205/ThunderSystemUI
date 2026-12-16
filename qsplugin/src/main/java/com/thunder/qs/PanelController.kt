package com.thunder.qs

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.thunder.glass.ViewGlass
import com.thunder.glass.plugin.PanelHost
import com.thunder.qs.ui.PanelActions
import com.thunder.qs.ui.PanelUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Owns the panel window. The stock shade keeps doing all gestures; its expansion (0..1) arrives through the engine
 * hook and this window just follows it (View.translationY on the root view, so glass sampling sees the real position).
 */
class PanelController(private val host: PanelHost) {

    val model = PanelModel()
    private val main = Handler(Looper.getMainLooper())
    private val hostContext = host.context
    private val ui: Context = ContextThemeWrapper(
        hostContext.createPackageContext(PACKAGE, Context.CONTEXT_IGNORE_SECURITY),
        android.R.style.Theme_DeviceDefault_DayNight
    )
    val notifs = NotifRepo(hostContext)
    private val media = MediaRepo(hostContext)
    private val tiles = TileRepo(hostContext) { host.collapse() }
    private val wm = hostContext.getSystemService(WindowManager::class.java)
    private val audio = hostContext.getSystemService(AudioManager::class.java)
    private val owners = Owners()
    private val root = FrameLayout(ui)
    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        TYPE_NOTIFICATION_SHADE,
        FLAGS_UNTOUCHABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        title = "ThunderQsPanel"
        gravity = Gravity.TOP
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0)
    }

    private var added = false
    private var touchable = false
    private var recomposer: Recomposer? = null
    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private var composeView: ComposeView? = null
    private val frameListener = Runnable { model.frame.intValue++ }
    private val refresh = Runnable { tiles.refresh(); readLevels() }

    private val screenHeight: Int get() = wm.currentWindowMetrics.bounds.height()

    @OptIn(InternalComposeUiApi::class)
    fun start() {
        model.statusBarPx = statusBarHeight()
        tiles.start()
        tiles.onChanged { main.removeCallbacks(refresh); main.postDelayed(refresh, 450) }
        media.start()
        readLevels()
        ViewGlass.addFrameListener(frameListener)

        // our own parent composition: the window root belongs to SystemUI, whose androidx copy this class loader cannot see
        val context = AndroidUiDispatcher.CurrentThread
        val r = Recomposer(context)
        recomposer = r
        val s = CoroutineScope(context)
        scope = s
        job = s.launch { r.runRecomposeAndApplyChanges() }

        root.setViewTreeLifecycleOwner(owners)
        root.setViewTreeSavedStateRegistryOwner(owners)
        root.setViewTreeViewModelStoreOwner(owners)
        root.alpha = 0f
        root.translationY = -screenHeight.toFloat()
        val actions = object : PanelActions {
            override fun collapse() = host.collapse()
            override fun open(n: Notif) = openNotification(n)
            override fun dismiss(n: Notif) = host.dismiss(n.key)
            override fun dismissAll() = host.dismissAll()
            override fun setBrightness(value: Float) = applyBrightness(value)
            override fun setVolume(value: Float) = applyVolume(value)
            override fun openSettings() = openSettingsApp()
        }
        val view = ComposeView(ui).also { composeView = it }
        view.setParentCompositionContext(r)
        view.setContent { PanelUi(model, tiles.tiles, notifs, media, actions) }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
    }

    fun stop() {
        main.removeCallbacks(refresh)
        ViewGlass.removeFrameListener(frameListener)
        removeWindow()
        composeView?.disposeComposition()
        job?.cancel()
        scope?.cancel()
        recomposer?.close()
        owners.destroy()
        media.stop()
        tiles.stop()
    }

    fun onShade(fraction: Float, expanded: Boolean, tracking: Boolean) {
        val f = fraction.coerceIn(0f, 1f)
        model.fraction = f
        model.expanded = expanded
        model.tracking = tracking
        val show = f > 0.001f || expanded || tracking
        if (show && !added) {
            addWindow()
            tiles.refresh()
            readLevels()
        } else if (!show && added) {
            removeWindow()
            return
        }
        if (!added) return
        root.alpha = 1f
        root.translationY = -(1f - f) * screenHeight
        setBackdropBlur((f * BLUR_MAX_PX / BLUR_STEP).toInt() * BLUR_STEP)
        setTouchable(expanded && !tracking && f > 0.95f)
    }

    private fun addWindow() {
        try {
            wm.addView(root, lp)
            added = true
        } catch (t: Throwable) {
            android.util.Log.e("ThunderQs", "panel window add failed", t)
        }
    }

    private fun removeWindow() {
        if (!added) return
        added = false
        touchable = false
        lp.flags = FLAGS_UNTOUCHABLE
        lp.blurBehindRadius = 0
        try { wm.removeViewImmediate(root) } catch (_: Throwable) {}
    }

    /** Whole-panel backdrop blur done by the compositor (no capture loop). Updated in steps so the window is not re-laid-out every frame. */
    private fun setBackdropBlur(px: Int) {
        if (px == lp.blurBehindRadius) return
        lp.blurBehindRadius = px
        lp.flags = if (px > 0) lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND else lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
        if (added) try { wm.updateViewLayout(root, lp) } catch (_: Throwable) {}
    }

    private fun setTouchable(value: Boolean) {
        if (value == touchable) return
        touchable = value
        val blur = lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        lp.flags = (if (value) FLAGS_TOUCHABLE else FLAGS_UNTOUCHABLE) or blur
        try { wm.updateViewLayout(root, lp) } catch (_: Throwable) {}
    }

    // ------------------------------------------------------------------ actions

    private fun openNotification(n: Notif) {
        if (model.locked) return // unlock-then-open needs the ActivityStarter hook (HOOKS.md, phase 2)
        val pi: PendingIntent = n.intent ?: return
        try {
            pi.send()
            host.collapse()
            if (n.autoCancel) host.dismiss(n.key)
        } catch (_: PendingIntent.CanceledException) {
        }
    }

    private fun openSettingsApp() {
        try {
            hostContext.startActivity(
                android.content.Intent(Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            host.collapse()
        } catch (_: Throwable) {
        }
    }

    private fun applyBrightness(value: Float) {
        val v = value.coerceIn(0f, 1f)
        model.brightness = v
        val dm = hostContext.getSystemService(DisplayManager::class.java)
        if (dm.callHidden("setBrightness", 0, v.coerceAtLeast(0.003f)) == null) {
            Settings.System.putInt(hostContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (v * 254f).toInt() + 1)
        }
    }

    private fun applyVolume(value: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        model.volume = value.coerceIn(0f, 1f)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (model.volume * max).toInt(), 0)
    }

    private fun readLevels() {
        try {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            model.volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
            val b = Settings.System.getInt(hostContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            model.brightness = ((b - 1) / 254f).coerceIn(0f, 1f)
            model.battery = hostContext.getSystemService(BatteryManager::class.java)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (_: Throwable) {
        }
    }

    private fun statusBarHeight(): Int {
        val res = Resources.getSystem()
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else (24 * res.displayMetrics.density).toInt()
    }

    companion object {
        const val PACKAGE = "com.thunder.qs"
        private const val BLUR_MAX_PX = 60
        private const val BLUR_STEP = 6
        private const val TYPE_NOTIFICATION_SHADE = 2040 // FIRST_SYSTEM_WINDOW + 40, hidden constant

        private const val BASE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        private const val FLAGS_UNTOUCHABLE = BASE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        private const val FLAGS_TOUCHABLE = BASE
    }
}
