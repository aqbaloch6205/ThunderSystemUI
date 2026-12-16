package com.thunder.qs

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Notifications as the plugin shows them. Fed by the engine hooks on SystemUI's NotificationListener. */
class NotifRepo(private val context: Context) {

    val list = mutableStateListOf<Notif>()
    private val labels = HashMap<String, String>()

    fun replaceAll(active: Array<StatusBarNotification>?, ranking: NotificationListenerService.RankingMap?) {
        list.clear()
        active?.forEach { build(it, ranking)?.let(list::add) }
        sort()
    }

    fun post(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        val item = build(sbn, ranking)
        val at = list.indexOfFirst { it.key == sbn.key }
        if (item == null) {
            if (at >= 0) list.removeAt(at)
            return
        }
        if (at >= 0) list[at] = item else list.add(item)
        resort(ranking)
    }

    fun remove(key: String, ranking: NotificationListenerService.RankingMap?) {
        list.removeAll { it.key == key }
        resort(ranking)
    }

    /** Ranking changed: new order (and apps that became suspended drop out). */
    fun resort(ranking: NotificationListenerService.RankingMap?) {
        if (ranking != null) {
            val r = NotificationListenerService.Ranking()
            for (i in list.indices) {
                if (ranking.getRanking(list[i].key, r)) {
                    val old = list[i]
                    if (old.rank != r.rank) list[i] = copy(old, r.rank)
                }
            }
        }
        sort()
    }

    private fun sort() {
        val sorted = list.sortedBy { it.rank }
        if (sorted != list.toList()) {
            list.clear()
            list.addAll(sorted)
        }
    }

    private fun copy(n: Notif, rank: Int) = Notif(
        n.key, n.pkg, n.appName, n.title, n.text, n.whenMs, n.icon, n.color, n.intent,
        n.autoCancel, n.clearable, n.ongoing, n.visibility, rank
    )

    private fun build(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?): Notif? {
        val n = sbn.notification ?: return null
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        var rank = Int.MAX_VALUE
        if (ranking != null) {
            val r = NotificationListenerService.Ranking()
            if (ranking.getRanking(sbn.key, r)) {
                if (r.isSuspended) return null
                rank = r.rank
            }
        }
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        return Notif(
            key = sbn.key,
            pkg = sbn.packageName,
            appName = label(sbn.packageName),
            title = title,
            text = text,
            whenMs = if (n.`when` > 0) n.`when` else sbn.postTime,
            icon = n.smallIcon?.let { icon ->
                try { icon.loadDrawable(context)?.let(::bitmap) } catch (_: Throwable) { null }
            },
            color = n.color,
            intent = n.contentIntent,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
            clearable = sbn.isClearable,
            ongoing = sbn.isOngoing,
            visibility = n.visibility,
            rank = rank
        )
    }

    private fun label(pkg: String): String = labels.getOrPut(pkg) {
        try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Throwable) {
            pkg
        }
    }

    private fun bitmap(d: android.graphics.drawable.Drawable): ImageBitmap {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))
        return bmp.asImageBitmap()
    }
}
