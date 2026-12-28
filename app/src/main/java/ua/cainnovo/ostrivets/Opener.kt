package ua.cainnovo.ostrivets

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/** Відкриває застосунок, з якого прийшла подія. */
object Opener {
    fun send(c: Context, intent: PendingIntent): Boolean = runCatching {
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 36) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode)
        intent.send(c, 0, null, null, null, null, options.toBundle())
    }.isSuccess

    fun open(c: Context, e: Event) {
        when (e) {
            StatusEvent -> start(c, Intent(c, MainActivity::class.java))
            is MusicEvent -> MediaWatcher.current?.sessionActivity
                ?.let { send(c, it) }.orLaunch(c, e.pkg)
            is TimerEvent -> e.open?.let { send(c, it) }.orLaunch(c, e.pkg)
            is ChargingEvent -> start(c, Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
            is NoteEvent -> {
                e.open?.let { send(c, it) }.orLaunch(c, e.pkg)
                if (e.autoCancel) NotifService.dismiss(e.key)
            }
        }
        if (Hub.ui.value.expanded) Hub.collapse()
        else if (e is NoteEvent || e is ChargingEvent) Hub.swipeUp()
    }

    private fun Boolean?.orLaunch(c: Context, pkg: String) {
        if (this == true) return
        c.packageManager.getLaunchIntentForPackage(pkg)?.let { start(c, it) }
    }

    private fun start(c: Context, i: Intent) {
        runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
