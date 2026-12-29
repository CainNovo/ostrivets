package ua.cainnovo.ostrivets

import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
import android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
import android.provider.Settings.ACTION_SOUND_SETTINGS

/** Відкриває застосунок, з якого прийшла подія. */
object Opener {
    fun send(c: Context, intent: PendingIntent, fill: Intent? = null): Boolean = runCatching {
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 36) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode)
        intent.send(c, 0, fill, null, null, null, options.toBundle())
    }.isSuccess

    fun open(c: Context, e: Event) {
        when (e) {
            StatusEvent, is AmbientEvent -> start(c, Intent(c, MainActivity::class.java))
            is MusicEvent -> MediaWatcher.current?.sessionActivity
                ?.let { send(c, it) }.orLaunch(c, e.pkg)
            is TimerEvent -> e.open?.let { send(c, it) }.orLaunch(c, e.pkg)
            is ChargingEvent -> start(c, Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
            is BriefEvent -> if (e.kind == BriefKind.ALERT) {
                if (!Hub.ui.value.expanded) Hub.swipeUp()
                return openWidget(c, WidgetKind.ALERT)
            } else start(
                c,
                Intent(
                    when {
                        e.kind == BriefKind.LOW_BATTERY -> Intent.ACTION_POWER_USAGE_SUMMARY
                        e.wireless -> ACTION_BLUETOOTH_SETTINGS
                        else -> ACTION_SOUND_SETTINGS
                    }
                ),
            )
            is MeetingEvent -> start(
                c,
                Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.eventId))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end),
            )
            AskEvent -> return
            is AssistantEvent -> {
                if (!e.kind.live) openNote(c, e.note) else e.note.open?.let { send(c, it) }.orLaunch(c, e.note.pkg)
                if (!e.kind.live && !Hub.ui.value.expanded) return Hub.swipeUp()
            }
            is UploadEvent -> e.note?.open?.let { send(c, it) }.orLaunch(c, e.pkg)
            is NoteEvent -> openNote(c, e)
            is LiveEvent -> e.open?.let { send(c, it) }.orLaunch(c, e.pkg)
            is NotesEvent -> {
                if (e.notes.size > 1 && !Hub.ui.value.expanded) {
                    Hub.openShade?.invoke()
                    return
                }
                openNote(c, e.current)
            }
        }
        if (Hub.ui.value.expanded) Hub.collapse()
        else if (e is NoteEvent || e is ChargingEvent || e is BriefEvent) Hub.swipeUp()
    }

    fun join(c: Context, link: String) {
        start(c, Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        Hub.collapse()
    }

    /** Передає запитання в застосунок через «Поділитися». Надсилає його вже людина. */
    fun ask(c: Context, pkg: String, text: String) {
        if (text.isBlank()) {
            false.orLaunch(c, pkg)
        } else {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(pkg)
                .putExtra(Intent.EXTRA_TEXT, text.trim()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Не відкрилося: запитання лишається в полі.
            if (runCatching { c.startActivity(i) }.isFailure) return
            Hub.question = ""
        }
        Hub.collapse()
    }

    fun powerSaving(c: Context) {
        start(c, Intent(ACTION_BATTERY_SAVER_SETTINGS))
        Hub.collapse()
    }

    fun openWidget(c: Context, kind: WidgetKind) {
        val i = c.packageManager.getLaunchIntentForPackage(kind.provider.packageName)
        if (i != null) start(c, i) else Widgets.click(kind)
        Hub.collapse()
    }

    private fun openNote(c: Context, e: NoteEvent) {
        e.open?.let { send(c, it) }.orLaunch(c, e.pkg)
        if (e.autoCancel) NotifService.dismiss(e.key)
    }

    /** Кнопка сповіщення. */
    fun act(c: Context, e: NoteEvent, a: NoteAction) {
        if (a.reply) return Hub.startReply(e.key)
        send(c, a.intent)
        if (a.intent.isActivity) Hub.collapse()
    }

    /** Надсилає відповідь так само, як це робить шторка. */
    fun reply(c: Context, e: NoteEvent, a: NoteAction, text: String): Boolean {
        val inputs = a.inputs.toTypedArray()
        val results = Bundle().apply {
            a.inputs.filter { it.allowFreeFormInput }.forEach { putCharSequence(it.resultKey, text) }
        }
        val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        RemoteInput.addResultsToIntent(inputs, fill, results)
        RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
        val sent = send(c, a.intent, fill)
        if (sent) {
            Hub.drafts.remove(e.key)
            Hub.endReply()
        }
        return sent
    }

    private fun Boolean?.orLaunch(c: Context, pkg: String) {
        if (this == true) return
        c.packageManager.getLaunchIntentForPackage(pkg)?.let { start(c, it) }
    }

    private fun start(c: Context, i: Intent) {
        runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
