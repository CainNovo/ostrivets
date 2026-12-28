package ua.cainnovo.ostrivets

/** Статуси постійного острівця. [wide] займає обидва місця свого боку камери. */
enum class Status(val title: String, val wide: Boolean = false) {
    SOUND("Звук"),
    WIFI("Wi-Fi"),
    MOBILE("Мобільна мережа"),
    BATTERY("Батарея"),
    SPEED("Швидкість", wide = true),
    TIME("Час", wide = true),
    ALARM("Будильник", wide = true);

    companion object {
        fun parse(s: String): List<Status> =
            s.split(',').mapNotNull { n -> entries.find { it.name == n } }

        fun save(list: List<Status>) = list.joinToString(",") { it.name }

        /** Вмикає або вимикає статус на одному боці: щонайбільше два малі або один широкий. */
        fun toggle(side: List<Status>, s: Status): List<Status> = when {
            s in side -> side - s
            s.wide -> listOf(s)
            else -> (side.filterNot { it.wide } + s).takeLast(2)
        }
    }
}

enum class Sound { ON, VIBRATE, SILENT, DND }

data class StatusData(
    val battery: Int = 0,
    val charging: Boolean = false,
    /** Рівень 0..4 або null, якщо не під'єднано. */
    val wifi: Int? = null,
    val mobile: Int = 0,
    val sound: Sound = Sound.ON,
    val bytesPerSecond: Long = 0,
    val time: String = "",
    val alarm: String? = null,
)
