package ua.cainnovo.ostrivets

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo

/** Від виду застосунку залежить, чи ховатися в ньому без окремого правила. */
enum class AppKind { OTHER, GAME, PHOTO, VIDEO }

/** Який застосунок відкрито. Лише назва пакета і лише в пам'яті. */
object Apps {
    private val activities = mutableMapOf<ComponentName, Boolean>()
    private val kinds = mutableMapOf<String, AppKind>()

    private val photos = setOf("com.sec.android.gallery3d", "com.google.android.apps.photos")
    private val videos = setOf(
        "com.google.android.youtube", "com.netflix.mediaclient", "com.samsung.android.video",
        "com.samsung.android.videolist", "org.videolan.vlc",
    )

    /** Подія вікна. Діалоги, клавіатура й шторка застосунок не змінюють, тож їх пропускаємо. */
    fun onWindow(c: Context, pkg: String, cls: String) {
        val name = ComponentName(pkg, cls)
        val isActivity = activities.getOrPut(name) {
            val pm = c.packageManager
            when {
                runCatching { pm.getActivityInfo(name, 0) }.isSuccess -> true
                runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess -> false
                // Застосунок, якого система нам не показує: судимо за назвою вікна.
                else -> cls.endsWith("Activity")
            }
        }
        if (!isActivity) return
        val kind = kinds.getOrPut(pkg) {
            kind(pkg, runCatching { c.packageManager.getApplicationInfo(pkg, 0).category }.getOrNull())
        }
        Hub.setEnv { it.copy(app = pkg, kind = kind) }
    }

    fun kind(pkg: String, category: Int?): AppKind = when {
        pkg in photos -> AppKind.PHOTO
        pkg in videos -> AppKind.VIDEO
        category == ApplicationInfo.CATEGORY_GAME -> AppKind.GAME
        category == ApplicationInfo.CATEGORY_IMAGE -> AppKind.PHOTO
        category == ApplicationInfo.CATEGORY_VIDEO -> AppKind.VIDEO
        else -> AppKind.OTHER
    }
}
