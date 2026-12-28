package ua.cainnovo.ostrivets

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Що показувати, коли немає подій. */
enum class Idle(val title: String) { NOTES("Сповіщення"), STATUS("Статуси"), NOTHING("Нічого") }

data class Settings(
    val music: Boolean = true,
    val charging: Boolean = true,
    val timer: Boolean = true,
    val notes: Boolean = true,
    /** Дзвінки, навігація, завантаження та інше, що триває. */
    val live: Boolean = true,
    val hideFullscreen: Boolean = true,
    val idle: Idle = Idle.NOTES,
    val left: List<Status> = listOf(Status.SOUND, Status.WIFI),
    val right: List<Status> = listOf(Status.MOBILE, Status.BATTERY),
    /** Що дозволено показувати в розгорнутій панелі. */
    val panel: Set<Status> = Status.forPanel.toSet(),
    /** Кнопки панелі швидких дій. */
    val actions: Set<QuickAction> = QuickAction.entries.toSet(),
    /** Гортання острівця вбік повертає в попередній застосунок. */
    val swipeApps: Boolean = true,
    /** Застосунки з особливим правилом. */
    val rules: Map<String, Rule> = emptyMap(),
    /** Застосунки, чиї сповіщення не показувати. */
    val blocked: Set<String> = emptySet(),
    /** Показувати початок повідомлення, поки острівець компактний. */
    val compactText: Boolean = true,
    /** Найменша ширина: далі острівець росте під вміст до [maxWidthDp]. */
    val widthDp: Int = 174,
    val maxWidthDp: Int = 280,
    val heightDp: Int = 32,
    val offsetXDp: Int = 0,
    val offsetYDp: Int = 0,
)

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
            hideFullscreen = p.getBoolean("hideFullscreen", d.hideFullscreen),
            idle = Idle.entries.find { it.name == p.getString("idle", null) } ?: d.idle,
            left = p.getString("left", null)?.let(Status::parse) ?: d.left,
            right = p.getString("right", null)?.let(Status::parse) ?: d.right,
            panel = p.getString("panel", null)?.let { Status.parse(it).toSet() } ?: d.panel,
            actions = p.getStringSet("actions", null)
                ?.let { set -> QuickAction.entries.filter { it.name in set }.toSet() } ?: d.actions,
            swipeApps = p.getBoolean("swipeApps", d.swipeApps),
            rules = Rule.entries.filter { it != Rule.NORMAL }
                .flatMap { r -> p.getStringSet("rule_${r.name}", emptySet())!!.map { it to r } }.toMap(),
            blocked = p.getStringSet("blocked", emptySet())!!.toSet(),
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
            putBoolean("hideFullscreen", s.hideFullscreen)
            putString("idle", s.idle.name)
            putString("left", Status.save(s.left))
            putString("right", Status.save(s.right))
            putString("panel", Status.save(s.panel.toList()))
            putStringSet("actions", s.actions.map { it.name }.toSet())
            putBoolean("swipeApps", s.swipeApps)
            Rule.entries.filter { it != Rule.NORMAL }.forEach { r ->
                putStringSet("rule_${r.name}", s.rules.filterValues { it == r }.keys)
            }
            putStringSet("blocked", s.blocked)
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
