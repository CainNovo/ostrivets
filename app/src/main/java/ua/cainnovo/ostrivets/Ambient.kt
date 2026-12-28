package ua.cainnovo.ostrivets

import android.graphics.Bitmap

data class Weather(val temp: String?, val icon: Bitmap?, val details: List<String>)

enum class AlertState { RED, YELLOW, CLEAR, UNKNOWN }

data class Alert(
    val state: AlertState,
    /** Час початку поточного стану, наприклад 11:40. */
    val since: String? = null,
    val title: String = "Немає свіжих даних",
    val details: String = "",
    val place: String = "",
    /** Рівень або вид загрози. */
    val threat: String = "",
    private val sinceText: String = "",
) {
    /** Скільки хвилин триває поточний стан; [now]: хвилини від півночі. */
    fun minutes(now: Int): Int? {
        val (h, m) = since?.split(':')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: return null
        // Давніше за вчора: дата в тексті, тривалість не рахуємо.
        if (Regex("""\d{1,2}\.\d{2}""").containsMatchIn(sinceText)) return null
        val earlier = "учора" in sinceText || "yesterday" in sinceText
        val passed = now - (h * 60 + m)
        return if (earlier || passed < 0) passed + 24 * 60 else passed
    }

    val active get() = state == AlertState.RED || state == AlertState.YELLOW

    companion object {
        private val on = setOf("Повітряна тривога", "Тривога", "Air alert", "Alert")
        private val clear = setOf("Тривоги немає", "All clear")
        private val sincePrefixes = listOf("Триває з", "Тихо з", "Since", "Clear since")

        /**
         * Розпізнає лише точні фрази «Тривога Віджет». Усе незнайоме стає «немає даних»:
         * «тихо» показуємо, тільки коли це прямо сказано. Тривога без жовтого рівня вважається червоною.
         */
        fun parse(title: String, since: String, second: String, place: String): Alert {
            val t = title.trim()
            val state = when (t) {
                in clear -> AlertState.CLEAR
                in on -> if (second.trim().let { it.startsWith("Жовтий") || it.startsWith("Yellow") }) {
                    AlertState.YELLOW
                } else {
                    AlertState.RED
                }
                else -> AlertState.UNKNOWN
            }
            if (state == AlertState.UNKNOWN) {
                return Alert(state, details = second.replace('\n', ' ').trim(), place = place)
            }
            return Alert(
                state,
                since = since.takeIf { s -> sincePrefixes.any { s.trim().startsWith(it) } }
                    ?.let { Format.findClock(it) },
                title = t,
                details = listOf(since.trim(), second.replace("\n", " · ").trim())
                    .filter { it.isNotEmpty() }.joinToString("\n"),
                place = place,
                threat = if (state == AlertState.CLEAR) "" else second.replace("\n", " · ").trim(),
                sinceText = since,
            )
        }
    }
}

/** Погода й тривога з чужих віджетів. null: не під'єднано. */
data class Ambient(val weather: Weather? = null, val alert: Alert? = null) {
    val connected get() = weather != null || alert != null
    val alarm get() = alert?.active == true
}

data class AmbientEvent(val data: Ambient) : Event {
    override val id get() = "ambient"
}
