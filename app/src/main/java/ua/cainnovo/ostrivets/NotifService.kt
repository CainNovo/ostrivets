package ua.cainnovo.ostrivets

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap

class NotifService : NotificationListenerService() {
    private var media: MediaWatcher? = null
    private val seen = mutableSetOf<String>()

    override fun onListenerConnected() {
        Prefs.load(this)
        instance = this
        media?.stop()
        media = MediaWatcher(this).also { it.start() }
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        seen.clear()
        active.forEach {
            seen += it.key
            if (it.packageName in CLOCKS) handleClock(it)
        }
    }

    override fun onListenerDisconnected() {
        stopWatching()
        requestRebind(ComponentName(this, NotifService::class.java))
    }

    override fun onDestroy() {
        stopWatching()
        super.onDestroy()
    }

    private fun stopWatching() {
        media?.stop()
        media = null
        instance = null
        Hub.setTimer(null)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        val first = seen.add(sbn.key)
        if (sbn.packageName in CLOCKS && handleClock(sbn)) return
        if (shouldShow(sbn, rankingMap, first)) Hub.showTransient(toNote(sbn))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        seen -= sbn.key
        Hub.removeTimer(sbn.key)
        Hub.removeNote(sbn.key)
    }

    private fun shouldShow(sbn: StatusBarNotification, map: RankingMap, first: Boolean): Boolean {
        val s = Prefs.now
        val n = sbn.notification
        if (!s.notes || sbn.packageName == packageName || sbn.packageName in s.blocked) return false
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (!first && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return false
        if (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return false
        when (n.category) {
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SYSTEM -> return false
        }
        // Беззвучні сповіщення й заборонені режимом «Не турбувати» не показуємо.
        val r = Ranking()
        if (map.getRanking(sbn.key, r)) {
            if (r.importance < NotificationManager.IMPORTANCE_DEFAULT) return false
            if (!r.matchesInterruptionFilter() || r.isSuspended) return false
        }
        val x = n.extras
        return !x.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() ||
            !x.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank()
    }

    private fun toNote(sbn: StatusBarNotification): NoteEvent {
        val n = sbn.notification
        val x = n.extras
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (x.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() }
            ?: x.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        return NoteEvent(
            key = sbn.key,
            pkg = sbn.packageName,
            sender = title.ifBlank { appName(sbn.packageName) },
            text = text,
            icon = icon(sbn),
            open = n.contentIntent,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
        )
    }

    private fun appName(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("Сповіщення")

    private fun icon(sbn: StatusBarNotification): Bitmap? = runCatching {
        packageManager.getApplicationIcon(sbn.packageName).toBitmap(96, 96)
    }.recoverCatching {
        sbn.notification.smallIcon.loadDrawable(this)!!.toBitmap(96, 96)
    }.getOrNull()

    /** Повертає true, якщо це сповіщення таймера. */
    private fun handleClock(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val x = n.extras
        val texts = listOf(
            Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_INFO_TEXT,
        ).mapNotNull { x.getCharSequence(it)?.toString() }
        val chronometer = x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val countDown = x.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        val clock = texts.firstNotNullOfOrNull { Format.findClock(it) }
        val channel = n.channelId.orEmpty()

        Hub.timerDiagnostics.value = buildString {
            appendLine("pkg=${sbn.packageName} ongoing=${sbn.isOngoing}")
            appendLine("channel=$channel category=${n.category}")
            appendLine("chronometer=$chronometer countDown=$countDown")
            appendLine("when-now=${n.`when` - System.currentTimeMillis()}")
            appendLine("texts=$texts")
            appendLine("actions=${n.actions?.map { it.title }}")
            append("extras=${x.keySet().sorted()}")
        }

        val looksLikeTimer = countDown ||
            channel.contains("timer", ignoreCase = true) ||
            texts.any { it.contains("таймер", true) || it.contains("timer", true) }
        if (!sbn.isOngoing || !looksLikeTimer || n.category == Notification.CATEGORY_ALARM) return false

        val endAt = n.`when`.takeIf { chronometer && countDown && it > System.currentTimeMillis() }
        if (endAt == null && clock == null) return false
        Hub.setTimer(
            TimerEvent(
                key = sbn.key,
                pkg = sbn.packageName,
                endAt = endAt,
                text = clock,
                actions = n.actions.orEmpty()
                    .filter { it.actionIntent != null && !it.title.isNullOrBlank() }
                    .take(2)
                    .map { TimerAction(it.title.toString(), it.actionIntent) },
                open = n.contentIntent,
            )
        )
        return true
    }

    companion object {
        private val CLOCKS = setOf("com.sec.android.app.clockpackage", "com.google.android.deskclock")
        private var instance: NotifService? = null

        fun dismiss(key: String) {
            runCatching { instance?.cancelNotification(key) }
        }
    }
}
