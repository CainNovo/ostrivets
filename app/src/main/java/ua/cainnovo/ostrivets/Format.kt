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

    /** Позиція в треку: 0:50, 1:04:05. */
    fun clock(ms: Long): String = countdown(ms / 1000 * 1000)

    /** Скільки часу минуло: щойно, 5 хв, 2 год, 3 дн. */
    fun ago(ms: Long): String {
        val min = ms / 60_000
        return when {
            min < 1 -> "щойно"
            min < 60 -> "$min хв"
            min < 24 * 60 -> "${min / 60} год"
            else -> "${min / (24 * 60)} дн"
        }
    }

    /** Швидкість мережі: 512 КБ/с, 1,2 МБ/с. */
    fun speed(bytes: Long): String {
        val kb = bytes / 1024
        if (kb < 1000) return "$kb КБ/с"
        val tenths = bytes * 10 / (1024 * 1024)
        return if (tenths >= 100) "${tenths / 10} МБ/с" else "${tenths / 10},${tenths % 10} МБ/с"
    }

    /** Обсяг: 4,2 МБ, 48 МБ, 1,2 ГБ. */
    fun size(bytes: Long): String {
        val mb = 1024L * 1024
        fun tenths(unit: Long, name: String) = (bytes * 10 / unit).let { "${it / 10},${it % 10} $name" }
        return when {
            bytes < 10 * mb -> tenths(mb, "МБ")
            bytes < 1000 * mb -> "${bytes / mb} МБ"
            else -> tenths(1024 * mb, "ГБ")
        }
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
