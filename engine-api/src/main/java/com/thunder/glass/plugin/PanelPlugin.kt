package com.thunder.glass.plugin

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * What the Thunder QS plugin APK implements. Lives in the engine (framework.jar = boot classpath), so the host and
 * the plugin's own class loader see the very same interface. Only Java / Android types, no Kotlin types.
 */
interface PanelPlugin {

    /** Must equal [PluginHost.API_VERSION], otherwise the host refuses to use the plugin. */
    fun apiVersion(): Int

    fun onCreate(host: PanelHost)

    /** Stock shade expansion (0..1) while the finger drags it or it animates. The plugin panel follows it. */
    fun onShadeExpansion(fraction: Float, expanded: Boolean, tracking: Boolean)

    /** 0 = notifications only, 1 = QS fully open (optional hook, plugin works without). */
    fun onQsExpansion(fraction: Float)

    fun onNotificationsConnected(active: Array<StatusBarNotification>?, ranking: NotificationListenerService.RankingMap?)

    fun onNotificationPosted(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?)

    fun onNotificationRemoved(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?, reason: Int)

    fun onRankingUpdate(ranking: NotificationListenerService.RankingMap?)

    fun onKeyguard(showing: Boolean, occluded: Boolean)

    fun onDestroy()
}
