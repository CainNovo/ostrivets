package ua.cainnovo.ostrivets

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Settings(
    val music: Boolean = true,
    val charging: Boolean = true,
    val timer: Boolean = true,
    val notes: Boolean = true,
    val hideFullscreen: Boolean = true,
    /** Застосунки, чиї сповіщення не показувати. */
    val blocked: Set<String> = emptySet(),
    val widthDp: Int = 174,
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
            hideFullscreen = p.getBoolean("hideFullscreen", d.hideFullscreen),
            blocked = p.getStringSet("blocked", emptySet())!!.toSet(),
            widthDp = p.getInt("width", d.widthDp),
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
            putBoolean("hideFullscreen", s.hideFullscreen)
            putStringSet("blocked", s.blocked)
            putInt("width", s.widthDp)
            putInt("height", s.heightDp)
            putInt("offsetX", s.offsetXDp)
            putInt("offsetY", s.offsetYDp)
        }
        Hub.refresh()
    }
}
