package ua.cainnovo.ostrivets

/**
 * Статуси постійного острівця. [wide] займає обидва місця свого боку камери,
 * [panelOnly] буває лише в розгорнутій панелі. [panelWidth]: місце в панелі, dp.
 */
enum class Status(
    val title: String,
    val wide: Boolean = false,
    val panelOnly: Boolean = false,
    val panelWidth: Int = 18,
) {
    SOUND("Звук"),
    WIFI("Wi-Fi"),
    MOBILE("Мобільна мережа"),
    BATTERY("Батарея", panelWidth = 48),
    SPEED("Швидкість", wide = true, panelWidth = 84),
    TIME("Час", wide = true),
    ALARM("Будильник", wide = true, panelWidth = 60),
    DND("Не турбувати", panelOnly = true),
    AIRPLANE("Режим польоту", panelOnly = true),
    NFC("NFC", panelOnly = true),
    BLUETOOTH("Bluetooth", panelOnly = true),
    DATA_SAVER("Економія даних", panelOnly = true),
    LOCATION("Геолокація", panelOnly = true),
    POWER_SAVE("Енергозбереження", panelOnly = true),
    HOTSPOT("Точка доступу", panelOnly = true),
    VPN("VPN", panelOnly = true);

    /** Чи є зараз що показати: увімкнено, під'єднано або задано. */
    fun isActive(d: StatusData): Boolean = when (this) {
        SOUND -> d.sound != Sound.ON
        WIFI -> d.wifi != null
        MOBILE -> !d.airplane
        BATTERY, SPEED -> true
        TIME -> false
        ALARM -> d.alarm != null
        DND -> d.dnd
        AIRPLANE -> d.airplane
        NFC -> d.nfc
        BLUETOOTH -> d.bluetooth
        DATA_SAVER -> d.dataSaver
        LOCATION -> d.location
        POWER_SAVE -> d.powerSave
        HOTSPOT -> d.hotspot
        VPN -> d.vpn
    }

    companion object {
        const val PANEL_WIDTH = 280
        const val PANEL_GAP = 14
        private const val PANEL_INNER = PANEL_WIDTH - 32

        val forCompact get() = entries.filter { !it.panelOnly }
        val forPanel get() = entries - TIME

        /** Ряди панелі: лише дозволене й активне, без того, що вже видно в компактному вигляді. */
        fun panelRows(s: Settings, d: StatusData): List<List<Status>> {
            val rows = mutableListOf<MutableList<Status>>()
            var left = 0
            forPanel.filter { it in s.panel && it !in s.left && it !in s.right && it.isActive(d) }
                .forEach { x ->
                    if (rows.isEmpty() || left < x.panelWidth) {
                        rows += mutableListOf<Status>()
                        left = PANEL_INNER
                    }
                    rows.last() += x
                    left -= x.panelWidth + PANEL_GAP
                }
            return rows
        }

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

enum class Sound { ON, VIBRATE, SILENT }

data class StatusData(
    val battery: Int = 0,
    val charging: Boolean = false,
    /** Рівень 0..4 або null, якщо не під'єднано. */
    val wifi: Int? = null,
    val mobile: Int = 0,
    val sound: Sound = Sound.ON,
    val dnd: Boolean = false,
    val airplane: Boolean = false,
    val nfc: Boolean = false,
    val bluetooth: Boolean = false,
    val dataSaver: Boolean = false,
    val location: Boolean = false,
    val powerSave: Boolean = false,
    val hotspot: Boolean = false,
    val vpn: Boolean = false,
    val bytesPerSecond: Long = 0,
    val time: String = "",
    val alarm: String? = null,
)
