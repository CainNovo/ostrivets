package ua.cainnovo.ostrivets

import android.app.Notification
import android.content.Context
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.TextView

/** Шукає час таймера у власній розмітці сповіщення годинника. На екран нічого не виводить. */
object TimerViews {
    class Scan(val endAt: Long?, val clock: String?, val report: String)

    private const val MAX_LINES = 40

    @Suppress("DEPRECATION")
    fun scan(c: Context, n: Notification): Scan {
        var endAt: Long? = null
        var clock: String? = null
        val lines = mutableListOf<String>()

        fun walk(v: View, shown: Boolean) {
            val visible = shown && v.visibility == View.VISIBLE
            if (v is TextView) {
                val chrono = v as? Chronometer
                val left = chrono?.let { it.base - SystemClock.elapsedRealtime() }
                if (visible && chrono != null && left != null) {
                    if (chrono.isCountDown && left > 0 && endAt == null) {
                        endAt = System.currentTimeMillis() + left
                    }
                } else if (visible && clock == null) {
                    clock = Format.exactClock(v.text?.toString())
                }
                val name = runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("-")
                lines += "  ${v.javaClass.simpleName} $name visible=$visible text=${v.text}" +
                    if (chrono != null) " countDown=${chrono.isCountDown} left=$left" else ""
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), visible)
        }

        listOf(
            "content" to n.contentView,
            "big" to n.bigContentView,
            "headsUp" to n.headsUpContentView,
        ).forEach { (name, views) ->
            if (views == null) {
                lines += "$name: немає"
            } else {
                lines += "$name:"
                runCatching { walk(views.apply(c, FrameLayout(c)), true) }
                    .onFailure { lines += "  помилка: ${it.javaClass.simpleName}: ${it.message}" }
            }
        }
        return Scan(endAt, clock, lines.take(MAX_LINES).joinToString("\n"))
    }
}
