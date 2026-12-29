package ua.cainnovo.ostrivets

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Що показувати, коли немає подій. */
enum class Idle(val title: String) { NOTES("Сповіщення"), STATUS("Статуси"), NOTHING("Нічого") }

/** Скільки сповіщення застосунку показує в компактному острівці. */
enum class Privacy(val title: String) {
    FULL("Повністю"), NO_TEXT("Без тексту"), APP_ONLY("Лише застосунок"), HIDDEN("Не показувати")
}

/** Як острівець росте під вміст. */
enum class Spread(val title: String) {
    EVEN("Рівномірно"), UNEVEN("Нерівномірно"), SHORT("Нерівномірно для коротких подій")
}

private val UPLOAD_APPS = setOf(
    "org.telegram.messenger", "org.telegram.messenger.web", "com.whatsapp",
    "com.google.android.gm", "com.google.android.apps.docs",
)

data class Settings(
    val music: Boolean = true,
    val charging: Boolean = true,
    val timer: Boolean = true,
    val notes: Boolean = true,
    /** Дзвінки, навігація, завантаження та інше, що триває. */
    val live: Boolean = true,
    val headphones: Boolean = true,
    val soundMode: Boolean = true,
    val lowBattery: Boolean = true,
    val calendar: Boolean = false,
    /** За скільки хвилин показувати подію. */
    val calendarLead: Int = 15,
    /** Номери календарів, з яких подій не брати. */
    val calendarsHidden: Set<String> = emptySet(),
    /** У компактному «Подія» замість назви. */
    val calendarNoName: Boolean = false,
    /** Потік частинок, поки вибраний застосунок надсилає файл. */
    val upload: Boolean = true,
    /** Те саме для отримання, у зворотний бік. */
    val download: Boolean = true,
    val uploadApps: Set<String> = UPLOAD_APPS,
    /** Відповіді й повідомлення Claude і Duet чекають в острівці. */
    val claude: Boolean = true,
    /** Робота Duet і голосовий режим, поки тривають. */
    val claudeLive: Boolean = true,
    /** Утримання неактивного острівця відкриває поле запитання. */
    val claudeAsk: Boolean = true,
    /** Легка вібрація на жести острівця. */
    val haptics: Boolean = true,
    val hideFullscreen: Boolean = true,
    val idle: Idle = Idle.NOTES,
    val left: List<Status> = listOf(Status.SOUND, Status.WIFI),
    val right: List<Status> = listOf(Status.MOBILE, Status.BATTERY),
    /** Що дозволено показувати в розгорнутій панелі. */
    val panel: Set<Status> = Status.forPanel.toSet(),
    /** Застосунки, чиї сповіщення не показувати. */
    val blocked: Set<String> = emptySet(),
    /** Застосунки, чий текст приховано: NO_TEXT або APP_ONLY. */
    val limited: Map<String, Privacy> = emptyMap(),
    /** Чи ховатися, поки застосунок відкрито. Немає запису: вирішує вид застосунку. */
    val hideIn: Map<String, Boolean> = emptyMap(),
    val spread: Spread = Spread.EVEN,
    /** Значок тривоги поруч із будь-якою подією, а не лише в неактивному острівці. */
    val badgeAlways: Boolean = false,
    /** Показувати початок повідомлення, поки острівець компактний. */
    val compactText: Boolean = true,
    /** Найменша ширина: далі острівець росте під вміст до [maxWidthDp]. */
    val widthDp: Int = 174,
    val maxWidthDp: Int = 280,
    val heightDp: Int = 32,
    val offsetXDp: Int = 0,
    val offsetYDp: Int = 0,
) {
    fun privacy(pkg: String): Privacy = if (pkg in blocked) Privacy.HIDDEN else limited[pkg] ?: Privacy.FULL

    fun withPrivacy(pkg: String, p: Privacy) = copy(
        blocked = if (p == Privacy.HIDDEN) blocked + pkg else blocked - pkg,
        limited = if (p == Privacy.NO_TEXT || p == Privacy.APP_ONLY) limited + (pkg to p) else limited - pkg,
    )
}

object Prefs {
    private val state = MutableStateFlow(Settings())
    val flow: StateFlow<Settings> = state
    val now get() = state.value
    private var loaded = false

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        val p = sp(c)
        val d = Settings()
        state.value = Settings(
            music = p.getBoolean("music", d.music),
            charging = p.getBoolean("charging", d.charging),
            timer = p.getBoolean("timer", d.timer),
            notes = p.getBoolean("notes", d.notes),
            live = p.getBoolean("live", d.live),
            headphones = p.getBoolean("headphones", d.headphones),
            soundMode = p.getBoolean("soundMode", d.soundMode),
            lowBattery = p.getBoolean("lowBattery", d.lowBattery),
            calendar = p.getBoolean("calendar", d.calendar),
            calendarLead = p.getInt("calendarLead", d.calendarLead),
            calendarsHidden = p.getStringSet("calendarsHidden", emptySet())!!.toSet(),
            calendarNoName = p.getBoolean("calendarNoName", d.calendarNoName),
            upload = p.getBoolean("upload", d.upload),
            download = p.getBoolean("download", d.download),
            uploadApps = p.getStringSet("uploadApps", null)?.toSet() ?: d.uploadApps,
            claude = p.getBoolean("claude", d.claude),
            claudeLive = p.getBoolean("claudeLive", d.claudeLive),
            claudeAsk = p.getBoolean("claudeAsk", d.claudeAsk),
            haptics = p.getBoolean("haptics", d.haptics),
            hideFullscreen = p.getBoolean("hideFullscreen", d.hideFullscreen),
            idle = Idle.entries.find { it.name == p.getString("idle", null) } ?: d.idle,
            left = p.getString("left", null)?.let(Status::parse) ?: d.left,
            right = p.getString("right", null)?.let(Status::parse) ?: d.right,
            panel = p.getString("panel", null)?.let { Status.parse(it).toSet() } ?: d.panel,
            blocked = p.getStringSet("blocked", emptySet())!!.toSet(),
            limited = listOf(Privacy.NO_TEXT, Privacy.APP_ONLY)
                .flatMap { x -> p.getStringSet("privacy_${x.name}", emptySet())!!.map { it to x } }.toMap(),
            hideIn = p.getStringSet("hideIn", emptySet())!!.associateWith { true } +
                p.getStringSet("showIn", emptySet())!!.associateWith { false },
            spread = Spread.entries.find { it.name == p.getString("spread", null) } ?: d.spread,
            badgeAlways = p.getBoolean("badgeAlways", d.badgeAlways),
            compactText = p.getBoolean("compactText", d.compactText),
            widthDp = p.getInt("width", d.widthDp),
            maxWidthDp = p.getInt("maxWidth", d.maxWidthDp),
            heightDp = p.getInt("height", d.heightDp),
            offsetXDp = p.getInt("offsetX", d.offsetXDp),
            offsetYDp = p.getInt("offsetY", d.offsetYDp),
        )
    }

    fun update(c: Context, change: (Settings) -> Settings) {
        load(c)
        val s = change(state.value)
        state.value = s
        sp(c).edit {
            putBoolean("music", s.music)
            putBoolean("charging", s.charging)
            putBoolean("timer", s.timer)
            putBoolean("notes", s.notes)
            putBoolean("live", s.live)
            putBoolean("headphones", s.headphones)
            putBoolean("soundMode", s.soundMode)
            putBoolean("lowBattery", s.lowBattery)
            putBoolean("calendar", s.calendar)
            putInt("calendarLead", s.calendarLead)
            putStringSet("calendarsHidden", s.calendarsHidden)
            putBoolean("calendarNoName", s.calendarNoName)
            putBoolean("upload", s.upload)
            putBoolean("download", s.download)
            putStringSet("uploadApps", s.uploadApps)
            putBoolean("claude", s.claude)
            putBoolean("claudeLive", s.claudeLive)
            putBoolean("claudeAsk", s.claudeAsk)
            putBoolean("haptics", s.haptics)
            putBoolean("hideFullscreen", s.hideFullscreen)
            putString("idle", s.idle.name)
            putString("left", Status.save(s.left))
            putString("right", Status.save(s.right))
            putString("panel", Status.save(s.panel.toList()))
            putStringSet("blocked", s.blocked)
            listOf(Privacy.NO_TEXT, Privacy.APP_ONLY).forEach { x ->
                putStringSet("privacy_${x.name}", s.limited.filterValues { it == x }.keys.toSet())
            }
            putStringSet("hideIn", s.hideIn.filterValues { it }.keys.toSet())
            putStringSet("showIn", s.hideIn.filterValues { !it }.keys.toSet())
            putString("spread", s.spread.name)
            putBoolean("badgeAlways", s.badgeAlways)
            putBoolean("compactText", s.compactText)
            putInt("width", s.widthDp)
            putInt("maxWidth", s.maxWidthDp)
            putInt("height", s.heightDp)
            putInt("offsetX", s.offsetXDp)
            putInt("offsetY", s.offsetYDp)
        }
        Hub.refresh()
    }
}
