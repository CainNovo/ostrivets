package ua.cainnovo.ostrivets

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Правило для окремого застосунку, поки він відкритий. */
enum class Rule(val title: String) { NORMAL("звичайно"), IMPORTANT("лише важливе"), HIDE("сховати") }

/** Два останні застосунки. Лише назви пакетів і лише в пам'яті. */
class AppHistory {
    private val recent = ArrayDeque<String>()
    var current: String? = null
        private set

    /** [home]: домашній екран, у чергу не потрапляє. */
    fun opened(pkg: String, home: Boolean) {
        current = pkg
        if (home) return
        recent.remove(pkg)
        recent.addFirst(pkg)
        while (recent.size > 2) recent.removeLast()
    }

    /** З домашнього екрана повертає останній застосунок, із застосунку попередній. */
    fun previous(): String? = recent.firstOrNull { it != current }
}

object Apps {
    private val history = AppHistory()
    private val state = MutableStateFlow<String?>(null)
    val current: StateFlow<String?> = state
    private val activities = mutableMapOf<ComponentName, Boolean>()
    private var homes: Set<String>? = null

    /** Подія вікна. Діалоги, клавіатура й шторка не є Activity, тож їх пропускаємо. */
    fun onWindow(c: Context, pkg: String, cls: String) {
        val name = ComponentName(pkg, cls)
        val isActivity = activities.getOrPut(name) {
            runCatching { c.packageManager.getActivityInfo(name, 0) }.isSuccess
        }
        if (!isActivity) return
        val home = homes ?: c.packageManager
            .queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
            )
            .map { it.activityInfo.packageName }.toSet().also { homes = it }
        history.opened(pkg, pkg in home)
        if (state.value == pkg) return
        state.value = pkg
        Hub.refresh()
    }

    fun switchToPrevious(c: Context): Boolean {
        val i = history.previous()?.let { c.packageManager.getLaunchIntentForPackage(it) } ?: return false
        return runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
