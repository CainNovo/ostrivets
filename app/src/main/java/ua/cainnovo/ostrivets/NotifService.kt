package ua.cainnovo.ostrivets

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Parcelable
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap

class NotifService : NotificationListenerService() {
    private var media: MediaWatcher? = null
    private val icons = mutableMapOf<String, Bitmap?>()
    private val colors = mutableMapOf<String, Int>()

    private class Entry(val note: NoteEvent, val group: String, val summary: Boolean)

    private val shade = mutableMapOf<String, Entry>()
    private val seen = mutableSetOf<String>()
    private val watches = mutableMapOf<String, TimerWatch>()

    override fun onListenerConnected() {
        Prefs.load(this)
        instance = this
        media?.stop()
        media = MediaWatcher(this).also { it.start() }
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        seen.clear()
        shade.clear()
        active.forEach {
            seen += it.key
            remember(it)
            if (it.packageName in CLOCKS) handleClock(it)
            keep(it)
            follow(it)
        }
        publishNotes(false)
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
        Hub.setNotes(emptyList(), false)
        Hub.clearLive()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        val first = seen.add(sbn.key)
        remember(sbn)
        keep(sbn)
        follow(sbn)
        publishNotes(first && sbn.key in shade)
        if (sbn.packageName in CLOCKS && handleClock(sbn)) return
        if (shouldShow(sbn, rankingMap, first)) {
            val note = toNote(sbn)
            val kind = note.assist?.takeIf { it.enabled(Prefs.now) }
            Hub.showTransient(if (kind == null) note else AssistantEvent(note, kind))
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        seen -= sbn.key
        watches -= sbn.key
        if (shade.remove(sbn.key) != null) publishNotes(false)
        Hub.removeTimer(sbn.key)
        Hub.removeNote(sbn.key)
        Hub.removeLive(sbn.key)
        Hub.removeAssistant(sbn.key)
    }

    private fun assist(sbn: StatusBarNotification) = Assist.of(sbn.packageName, sbn.notification.channelId)

    /** Робота Duet або голосовий режим, які показуємо окремо. */
    private fun isLiveAssist(sbn: StatusBarNotification) =
        assist(sbn)?.let { it.live && it.enabled(Prefs.now) } == true

    /** Список для острівця: лише те, що можна змахнути, без плеєра й порожніх. */
    private fun keep(sbn: StatusBarNotification) {
        val n = sbn.notification
        val x = n.extras
        val empty = x.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() &&
            x.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank()
        if (!sbn.isClearable || empty || sbn.packageName == packageName ||
            x.containsKey(Notification.EXTRA_MEDIA_SESSION) || isTransfer(sbn) || isLiveAssist(sbn)
        ) {
            shade -= sbn.key
        } else {
            shade[sbn.key] = Entry(toNote(sbn), sbn.groupKey, n.flags and Notification.FLAG_GROUP_SUMMARY != 0)
        }
    }

    private fun publishNotes(arrived: Boolean) {
        // Заголовок групи рахуємо, лише якщо самих сповіщень групи немає.
        val withChildren = shade.values.filter { !it.summary }.map { it.group }.toSet()
        Hub.setNotes(
            shade.values.filter { !it.summary || it.group !in withChildren }
                .map { it.note }.sortedByDescending { it.time },
            arrived,
        )
    }

    /** Постійні сповіщення: дзвінок, навігація, прогрес, інше живе. */
    private fun follow(sbn: StatusBarNotification) {
        if (sbn.packageName == Assist.CLAUDE_APP || sbn.packageName == Assist.DUET_APP) reportAssist(sbn)
        val summary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (isLiveAssist(sbn) && !summary) {
            val n = sbn.notification
            Hub.removeLive(sbn.key)
            Hub.setAssistant(
                AssistantEvent(
                    toNote(sbn), assist(sbn)!!,
                    n.`when`.takeIf { it > 0 && n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) },
                )
            )
            return
        }
        val e = live(sbn)
        if (e == null) Hub.removeLive(sbn.key) else Hub.setLive(e)
    }

    /** Останні сповіщення Claude і Duet, лише в пам'яті: для «Діагностики». */
    private fun reportAssist(sbn: StatusBarNotification) {
        val n = sbn.notification
        val x = n.extras
        val report = buildString {
            appendLine("${sbn.packageName} канал=${n.channelId} вид=${assist(sbn)}")
            appendLine("триває=${sbn.isOngoing} змахується=${sbn.isClearable} прапорці=${n.flags} категорія=${n.category}")
            appendLine("назва=${x.getCharSequence(Notification.EXTRA_TITLE)}")
            appendLine("текст=${x.getCharSequence(Notification.EXTRA_TEXT)?.take(120)}")
            appendLine("додатково=${x.getCharSequence(Notification.EXTRA_SUB_TEXT)} коротко=${x.getCharSequence(SHORT_CRITICAL_TEXT)}")
            append("прогрес=${x.getInt(Notification.EXTRA_PROGRESS)}/${x.getInt(Notification.EXTRA_PROGRESS_MAX)} ")
            append("кнопки=${n.actions?.map { "${it.title}${if (it.remoteInputs.isNullOrEmpty()) "" else " (текст)"}" }}")
        }
        Hub.claudeDiagnostics.value = (Hub.claudeDiagnostics.value - report + report).takeLast(8)
    }

    private fun live(sbn: StatusBarNotification): LiveEvent? {
        val n = sbn.notification
        val x = n.extras
        if (sbn.packageName == packageName || sbn.packageName in CLOCKS ||
            x.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        ) return null
        val max = x.getInt(Notification.EXTRA_PROGRESS_MAX)
        val done = x.getInt(Notification.EXTRA_PROGRESS)
        val waiting = x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        val callType = x.getInt("android.callType")
        val promoted = n.flags and FLAG_PROMOTED != 0 || x.getBoolean("android.requestPromotedOngoing")
        val isCall = callType != 0 || n.category == Notification.CATEGORY_CALL
        val named = actions(n)
        val answer = pending(x, "android.answerIntent")
            ?: named.find { LiveText.isAnswer(it.title) }?.intent
        val hangUp = pending(x, "android.hangUpIntent") ?: pending(x, "android.declineIntent")
            ?: named.find { LiveText.isEnd(it.title) }?.intent
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        val up = if (max > 0 || waiting) isUp(sbn, title, text) else null
        val kind = when {
            !sbn.isOngoing -> if (LiveText.isTransfer(done, max, waiting, up)) LiveKind.PROGRESS else null
            isCall && (callType == 1 || callType == 0 && answer != null) -> LiveKind.INCOMING
            isCall && (callType == 2 || hangUp != null) -> LiveKind.CALL
            n.category == Notification.CATEGORY_NAVIGATION -> LiveKind.NAV
            max > 0 && !waiting || waiting && up == true -> LiveKind.PROGRESS
            promoted -> LiveKind.OTHER
            else -> null
        }
        val chip = x.getCharSequence(SHORT_CRITICAL_TEXT)?.toString()?.trim()?.ifEmpty { null }
        if (kind != null || isCall || max > 0 || n.category == Notification.CATEGORY_NAVIGATION) {
            val report = buildString {
                appendLine("kind=$kind category=${n.category} ongoing=${sbn.isOngoing} promoted=$promoted")
                appendLine("template=${x.getString(Notification.EXTRA_TEMPLATE)} callType=$callType")
                appendLine("title=$title")
                appendLine("text=$text")
                appendLine("sub=${x.getCharSequence(Notification.EXTRA_SUB_TEXT)} chip=$chip")
                appendLine("progress=$done/$max waiting=$waiting up=$up largeIcon=${n.getLargeIcon() != null}")
                appendLine("chronometer=${x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)} when-now=${n.`when` - System.currentTimeMillis()}")
                append("actions=${n.actions?.map { it.title }} answer=${answer != null} hangUp=${hangUp != null}")
            }
            Hub.liveDiagnostics.value =
                (Hub.liveDiagnostics.value - sbn.packageName + (sbn.packageName to report)).entries
                    .toList().takeLast(6).associate { it.key to it.value }
        }
        if (kind == null || title.isEmpty() && text.isEmpty() && chip == null) return null
        val icon = icon(sbn)
        return LiveEvent(
            kind = kind,
            key = sbn.key,
            pkg = sbn.packageName,
            title = title,
            text = text,
            chip = chip,
            progress = if (max > 0 && !waiting) (done.toFloat() / max).coerceIn(0f, 1f) else null,
            picture = photo(n),
            icon = icon,
            startedAt = n.`when`.takeIf {
                it > 0 && x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) &&
                    !x.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
            },
            actions = named.filter { !it.reply },
            answer = answer,
            hangUp = hangUp,
            open = n.contentIntent,
            up = up.takeIf { kind == LiveKind.PROGRESS },
            color = when (kind) {
                LiveKind.INCOMING, LiveKind.CALL -> 0xFF639922.toInt()
                LiveKind.NAV -> 0xFF1D9E75.toInt()
                else -> color(sbn.packageName, icon)
            },
        )
    }

    /** Передача файлу: показуємо її потоком, а не текстом сповіщення. */
    private fun isTransfer(sbn: StatusBarNotification): Boolean {
        val x = sbn.notification.extras
        val max = x.getInt(Notification.EXTRA_PROGRESS_MAX)
        val waiting = x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        if (max <= 0 && !waiting) return false
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        return LiveText.isTransfer(x.getInt(Notification.EXTRA_PROGRESS), max, waiting, isUp(sbn, title, text))
    }

    /** Напрямок: за системним значком, відомим застосунком або словами. */
    private fun isUp(sbn: StatusBarNotification, title: String, text: String): Boolean? {
        val icon = sbn.notification.smallIcon?.takeIf { it.type == Icon.TYPE_RESOURCE }?.resId
        return when {
            icon == android.R.drawable.stat_sys_upload -> true
            icon == android.R.drawable.stat_sys_download -> false
            sbn.packageName in DOWNLOADERS -> false
            else -> LiveText.isUp("$title $text")
        }
    }

    private fun pending(x: Bundle, key: String): PendingIntent? =
        runCatching { x.getParcelable(key, PendingIntent::class.java) }.getOrNull()

    private fun photo(n: Notification): Bitmap? = runCatching {
        val person = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
            ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
            ?.lastOrNull()?.senderPerson?.icon
        (n.getLargeIcon() ?: person)?.loadDrawable(this)?.toBitmap(144, 144)
    }.getOrNull()

    private fun color(pkg: String, icon: Bitmap?): Int = colors.getOrPut(pkg) {
        icon?.let { mainColor(it) } ?: 0xFF378ADD.toInt()
    }

    private fun actions(n: Notification) = n.actions.orEmpty()
        .filter { it.actionIntent != null && !it.title.isNullOrBlank() && !it.isContextual }
        .take(3)
        .map { a ->
            NoteAction(
                a.title.toString(), a.actionIntent, a.remoteInputs.orEmpty().toList(),
            )
        }

    private fun remember(sbn: StatusBarNotification) {
        if (sbn.isOngoing) return
        Hub.recentNotes[sbn.packageName] =
            maxOf(sbn.postTime, Hub.recentNotes[sbn.packageName] ?: 0L)
    }

    private fun shouldShow(sbn: StatusBarNotification, map: RankingMap, first: Boolean): Boolean {
        val s = Prefs.now
        val n = sbn.notification
        if (!s.notes || sbn.packageName == packageName || sbn.packageName in s.blocked) return false
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || isTransfer(sbn) || isLiveAssist(sbn)) return false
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
            time = sbn.postTime,
            actions = actions(n),
            photo = photo(n),
            color = color(sbn.packageName, icon(sbn)),
            app = appName(sbn.packageName),
            assist = assist(sbn)?.takeIf { !it.live },
        )
    }

    private fun appName(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("Сповіщення")

    private fun icon(sbn: StatusBarNotification): Bitmap? = icons.getOrPut(sbn.packageName) {
        runCatching {
            packageManager.getApplicationIcon(sbn.packageName).toBitmap(96, 96)
        }.recoverCatching {
            sbn.notification.smallIcon.loadDrawable(this)!!.toBitmap(96, 96)
        }.getOrNull()
    }

    /** Повертає true, якщо це сповіщення таймера і його час вдалося прочитати. */
    private fun handleClock(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val x = n.extras
        val texts = listOf(
            Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_INFO_TEXT,
        ).mapNotNull { x.getCharSequence(it)?.toString() }
        val chronometer = x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val countDown = x.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        val channel = n.channelId.orEmpty()

        val metric = TimerMetric.read(x)
        val isTimer = countDown || metric != null ||
            channel.contains("timer", ignoreCase = true) ||
            texts.any { it.contains("таймер", true) || it.contains("timer", true) }
        if (!sbn.isOngoing || !isTimer) return false
        if (n.category == Notification.CATEGORY_ALARM && !countDown && metric == null) return false

        val watch = watches.getOrPut(sbn.key) { TimerWatch() }
        watch.posted()

        val now = System.currentTimeMillis()
        val short = x.getCharSequence(SHORT_CRITICAL_TEXT)?.toString()
        var endAt = metric?.endAt ?: n.`when`.takeIf { chronometer && countDown && it > now }
        val pausedMs = metric?.pausedMs
        var clock = Format.exactClock(short) ?: texts.firstNotNullOfOrNull { Format.exactClock(it) }

        // Розмітку розбираємо, коли часу немає деінде, і на перших оновленнях для перевірки.
        if (metric == null && (endAt == null && clock == null || watch.count <= 3)) {
            val scan = TimerViews.scan(this, n)
            watch.views = scan.report
            if (endAt == null && clock == null) {
                endAt = scan.endAt
                clock = scan.clock
            }
        }
        // Текст показуємо, лише коли він справді змінюється: інакше цифри в острівці застигли б.
        val liveClock = pausedMs?.let { Format.countdown(it) } ?: watch.live(clock)

        val report = buildString {
            appendLine("v${BuildConfig.VERSION_NAME} pkg=${sbn.packageName} channel=$channel")
            appendLine("updates=${watch.count} lastGapMs=${watch.lastGap}")
            appendLine("chronometer=$chronometer countDown=$countDown when-now=${n.`when` - now}")
            appendLine("shortCriticalText=$short")
            appendLine("texts=$texts")
            appendLine("actions=${n.actions?.map { it.title }}")
            appendLine("found: endIn=${endAt?.minus(now)} clock=$clock live=${liveClock != null} pausedMs=$pausedMs")
            appendLine("metrics=${TimerMetric.describe(x)}")
            appendLine("extras=${x.keySet().sorted()}")
            append(watch.views)
        }
        Hub.timerDiagnostics.value += sbn.packageName to report

        if (endAt == null && liveClock == null) {
            Hub.removeTimer(sbn.key)
            return false
        }
        Hub.setTimer(
            TimerEvent(
                key = sbn.key,
                pkg = sbn.packageName,
                endAt = endAt,
                text = liveClock,
                paused = pausedMs != null,
                totalMs = watch.total(endAt?.minus(now) ?: pausedMs ?: 0),
                pausedMs = pausedMs,
                actions = n.actions.orEmpty()
                    .filter { it.actionIntent != null && !it.title.isNullOrBlank() }
                    .take(2)
                    .map { TimerAction(it.title.toString(), it.actionIntent) },
                open = n.contentIntent,
            )
        )
        return true
    }

    /** Як оновлюється сповіщення одного таймера. */
    private class TimerWatch {
        var count = 0
            private set
        var lastGap = 0L
            private set
        var views = ""
        private var lastAt = 0L
        private var longest = 0L
        private var firstClock: String? = null
        private var isLive = false

        fun posted() {
            val t = SystemClock.elapsedRealtime()
            if (count > 0) lastGap = t - lastAt
            lastAt = t
            count++
        }

        fun total(left: Long): Long {
            longest = maxOf(longest, left)
            return longest
        }

        fun live(clock: String?): String? {
            if (clock == null) return null
            if (firstClock == null) firstClock = clock
            if (clock != firstClock) isLive = true
            return clock.takeIf { isLive }
        }
    }

    companion object {
        /** Notification.EXTRA_SHORT_CRITICAL_TEXT, з'явився в Android 16. */
        private const val FLAG_PROMOTED = 0x00040000
        private const val SHORT_CRITICAL_TEXT = "android.shortCriticalText"
        private val CLOCKS = setOf("com.sec.android.app.clockpackage", "com.google.android.deskclock")
        private var instance: NotifService? = null

        fun dismiss(key: String) {
            runCatching { instance?.cancelNotification(key) }
        }
    }
}

private val DOWNLOADERS = setOf("com.android.providers.downloads", "com.android.vending")
