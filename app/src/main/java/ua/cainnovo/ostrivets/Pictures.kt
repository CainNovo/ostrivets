package ua.cainnovo.ostrivets

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors

/** Фото або наліпка з повідомлення. */
class Picture(val bitmap: Bitmap, val sticker: Boolean) {
    /** Висота відносно ширини. */
    val ratio get() = bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)
}

/**
 * Дістає зображення зі сповіщень. Застосунок дає доступ до файлу ненадовго, тому читаємо одразу
 * й тримаємо зменшену копію в пам'яті, доки сповіщення є в шторці.
 */
class Pictures(private val c: Context, private val ready: (key: String) -> Unit) {
    private class Source(val id: String, val uri: Uri?, val sticker: Boolean, val read: () -> Bitmap?)

    /** [message]: час повідомлення. Поки він той самий, прочитане фото лишається. */
    private class Slot(val id: String, val message: Long, var picture: Picture?)

    private val slots = mutableMapOf<String, Slot>()

    /** Що вже записано в журнал, щоб оновлення того самого сповіщення не повторювалися. */
    private val noted = mutableMapOf<String, String>()
    private val main = Handler(Looper.getMainLooper())

    // Файл може ще завантажуватися, і читання тоді чекає: одне повільне фото не затримує інших.
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "pictures").apply { isDaemon = true } }

    fun of(sbn: StatusBarNotification): Picture? =
        slots[sbn.key]?.takeIf { it.message == message(sbn) }?.picture

    fun load(sbn: StatusBarNotification) {
        val s = source(sbn)
        val at = message(sbn)
        note(sbn, s, at)
        // Те саме повідомлення: застосунок міг оновити сповіщення й прибрати або змінити посилання.
        val old = slots[sbn.key]?.takeIf { it.message == at }
        if (s == null) {
            if (old == null) slots -= sbn.key
            return
        }
        if (old?.id == s.id) return
        val slot = Slot(s.id, at, old?.picture)
        slots[sbn.key] = slot
        val started = SystemClock.elapsedRealtime()
        pool.execute {
            val result = runCatching { s.read() }
            main.post {
                val b = result.getOrNull()
                report(sbn.packageName, b, result.exceptionOrNull(), SystemClock.elapsedRealtime() - started)
                if (slots[sbn.key] !== slot || b == null) return@post
                slot.picture = Picture(b, s.sticker && b.hasAlpha())
                ready(sbn.key)
            }
        }
    }

    fun remove(key: String) {
        slots -= key
        noted -= key
    }

    fun clear() {
        slots.clear()
        pool.shutdown()
    }

    private fun messages(sbn: StatusBarNotification): List<Notification.MessagingStyle.Message> = runCatching {
        sbn.notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
            ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
    }.getOrNull().orEmpty()

    /** Час останнього повідомлення. Для інших сповіщень час самого сповіщення. */
    private fun message(sbn: StatusBarNotification): Long = messages(sbn).lastOrNull()?.timestamp ?: sbn.postTime

    private fun source(sbn: StatusBarNotification): Source? {
        val x = sbn.notification.extras
        val messages = messages(sbn)
        val last = messages.lastOrNull()
        if (last != null) {
            // Підпис іде окремим повідомленням з тим самим часом. Після нового тексту старе фото вже не показуємо.
            val m = messages.takeLast(2).lastOrNull {
                it.dataUri != null && it.dataMimeType?.startsWith("image/") == true && it.timestamp == last.timestamp
            }
            m?.dataUri?.let { uri ->
                return Source(uri.toString(), uri, m.dataMimeType == "image/webp") { decode(uri) }
            }
        }
        val bitmap = runCatching { x.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java) }.getOrNull()
        if (bitmap != null) return Source("b${bitmap.generationId}-${sbn.postTime}", null, false) { shrink(bitmap) }
        val icon = runCatching { x.getParcelable(Notification.EXTRA_PICTURE_ICON, Icon::class.java) }.getOrNull()
        if (icon != null) return Source("i${sbn.postTime}", null, false) {
            icon.loadDrawable(c)?.toBitmap()?.let(::shrink)
        }
        return null
    }

    private fun decode(uri: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
            val side = maxOf(info.size.width, info.size.height)
            if (side > SIDE) d.setTargetSize(
                (info.size.width * SIDE / side).coerceAtLeast(1), (info.size.height * SIDE / side).coerceAtLeast(1),
            )
        }

    private fun shrink(b: Bitmap): Bitmap {
        val side = maxOf(b.width, b.height)
        if (side <= SIDE) return b
        return Bitmap.createScaledBitmap(
            b, (b.width * SIDE / side).coerceAtLeast(1), (b.height * SIDE / side).coerceAtLeast(1), true,
        )
    }

    /** Чи було в повідомленні зображення. Самого тексту в журналі немає. */
    private fun note(sbn: StatusBarNotification, s: Source?, at: Long) {
        val last = messages(sbn).lastOrNull()
        if (last == null && s == null) return
        val text = last?.text?.toString().orEmpty()
        val about = "🖼" in text || text.isNotBlank() && isLabel(text)
        val state = when {
            s?.uri?.path?.contains("msg_media_raw") == true -> "фото ще завантажується"
            s != null -> "фото додано"
            about -> "про фото лише текст, зображення застосунок не додав"
            else -> "без фото"
        }
        if (noted.put(sbn.key, "$at $state") == "$at $state") return
        write("${sbn.packageName}: $state")
    }

    private fun report(pkg: String, b: Bitmap?, e: Throwable?, ms: Long) = write(
        "$pkg: " + when {
            b != null -> "прочитано ${b.width}×${b.height} за $ms мс"
            e != null -> "помилка: ${e.javaClass.simpleName}: ${e.message?.replace(Regex("content://\\S+"), "content://…")?.take(160)}"
            else -> "порожньо"
        }
    )

    private fun write(text: String) {
        log.value = (log.value + "${LocalTime.now().truncatedTo(ChronoUnit.SECONDS)} $text").takeLast(24)
    }

    companion object {
        private const val SIDE = 720
        private val labels = setOf(
            "фото", "фотографія", "зображення", "світлина", "наліпка", "стікер", "стикер",
            "photo", "image", "picture", "sticker",
        )

        /** Чи вдалося прочитати останні зображення, лише в пам'яті: для «Діагностики». */
        val log = MutableStateFlow<List<String>>(emptyList())

        /** Текст, який лише називає зображення: поруч із самим фото він зайвий. */
        fun isLabel(text: String): Boolean =
            text.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }.all { it in labels }
    }
}
