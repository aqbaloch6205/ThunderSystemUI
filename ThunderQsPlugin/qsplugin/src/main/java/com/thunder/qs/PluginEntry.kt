package com.thunder.qs

import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.thunder.glass.plugin.PanelHost
import com.thunder.glass.plugin.PanelPlugin

/**
 * Class the engine's PluginHost creates by name (com.thunder.qs.PluginEntry). Everything runs on the main thread:
 * SystemUI's listener and the shade hooks call in from there.
 */
class PluginEntry : PanelPlugin {

    private var panel: PanelController? = null
    private val main = Handler(Looper.getMainLooper())

    override fun apiVersion(): Int = 1

    override fun onCreate(host: PanelHost) {
        panel = PanelController(host).also { it.start() }
        Log.i(TAG, "Thunder QS panel created")
    }

    override fun onShadeExpansion(fraction: Float, expanded: Boolean, tracking: Boolean) {
        panel?.onShade(fraction, expanded, tracking)
    }

    override fun onQsExpansion(fraction: Float) {
        panel?.model?.qsFraction = fraction
    }

    override fun onNotificationsConnected(active: Array<StatusBarNotification>?, ranking: NotificationListenerService.RankingMap?) {
        panel?.notifs?.replaceAll(active, ranking)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        panel?.notifs?.post(sbn, ranking)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?, reason: Int) {
        panel?.notifs?.remove(sbn.key, ranking)
    }

    override fun onRankingUpdate(ranking: NotificationListenerService.RankingMap?) {
        panel?.notifs?.resort(ranking)
    }

    override fun onKeyguard(showing: Boolean, occluded: Boolean) {
        panel?.model?.locked = showing && !occluded
    }

    override fun onDestroy() {
        panel?.stop()
        panel = null
    }

    private companion object {
        const val TAG = "ThunderQs"
    }
}
