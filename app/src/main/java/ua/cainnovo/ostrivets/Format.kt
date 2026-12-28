package ua.cainnovo.ostrivets

object Format {
    private val clock = Regex("""(?<![\d:])(?:\d{1,2}:)?\d{1,2}:\d{2}(?![\d:])""")

    /** Шукає в тексті час на зразок 4:32 або 1:04:32. */
    fun findClock(text: String?): String? = text?.let { clock.find(it)?.value }

    private val onlyClock = Regex("""(?:\d{1,2}:)?\d{1,2}:\d{2}""")

    /** Час, лише якщо в тексті немає нічого іншого: «о 07:20» — це не залишок таймера. */
    fun exactClock(text: String?): String? = text?.trim()?.takeIf { onlyClock.matches(it) }

    /** Залишок таймера: 272000 -> 4:32. */
    fun countdown(ms: Long): String {
        val s = (ms.coerceAtLeast(0) + 999) / 1000
        val h = s / 3600
        val m = s % 3600 / 60
        val sec = (s % 60).toString().padStart(2, '0')
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$sec" else "$m:$sec"
    }

    /** Тривалість словами: 98 хв -> «1 год 38 хв». */
    fun duration(ms: Long): String {
        val min = ((ms + 59_999) / 60_000).coerceAtLeast(1)
        val h = min / 60
        val m = min % 60
        return when {
            h == 0L -> "$m хв"
            m == 0L -> "$h год"
            else -> "$h год $m хв"
        }
    }
}
