package ua.cainnovo.ostrivets

import android.app.PendingIntent
import android.graphics.Bitmap

enum class LiveKind { INCOMING, NAV, CALL, PROGRESS, OTHER, DONE }

/** Те, що триває у фоні: дзвінок, навігація, завантаження. Береться з постійних сповіщень. */
data class LiveEvent(
    val kind: LiveKind,
    val key: String,
    val pkg: String,
    val title: String,
    val text: String,
    /** Короткий текст, який застосунок сам підготував для рядка стану. */
    val chip: String? = null,
    val progress: Float? = null,
    /** Картинка сповіщення: стрілка повороту, фото співрозмовника. */
    val picture: Bitmap? = null,
    val icon: Bitmap? = null,
    val startedAt: Long? = null,
    val actions: List<NoteAction> = emptyList(),
    val answer: PendingIntent? = null,
    val hangUp: PendingIntent? = null,
    val open: PendingIntent? = null,
    val color: Int = 0xFF378ADD.toInt(),
    /** Куди йдуть дані: true вгору, false вниз, null невідомо. */
    val up: Boolean? = null,
) : Event {
    override val id get() = "live:$key"

    /** Застосунок готує файл до надсилання, наприклад стискає відео. */
    val preparing get() = kind == LiveKind.PROGRESS && progress == null

    val percent get() = progress?.let { "${(it * 100).toInt()}%" }

    /** Для навігації: відстань і решта підказки окремо. */
    val distance get() = chip?.let { LiveText.distance(it) } ?: LiveText.distance(title) ?: LiveText.distance(text)
    val street
        get() = LiveText.withoutDistance(title).ifEmpty { LiveText.withoutDistance(text) }
}

object LiveText {
    private val far = Regex("""\d+(?:[.,]\d+)?\s?(?:км|м|km|m|mi|ft|yd)(?![\p{L}\d])""", RegexOption.IGNORE_CASE)

    fun distance(t: String): String? = far.find(t)?.value

    fun withoutDistance(t: String): String =
        t.replaceFirst(far, "").trim(' ', '·', '•', '-', '–', '—', ',', ':', '|')

    private val answerWords = listOf("відповісти", "прийняти", "answer", "accept")
    private val endWords = listOf("завершити", "відхилити", "скинути", "hang up", "end", "decline", "reject")

    fun isAnswer(t: String) = answerWords.any { t.trim().lowercase().startsWith(it) }
    fun isEnd(t: String) = endWords.any { t.trim().lowercase().startsWith(it) }

    private val upWords = listOf("надсил", "надіслан", "відправ", "вивантаж", "upload", "sending")
    private val downWords = listOf("завантаж", "скачу", "download")

    /** Напрямок передачі за словами сповіщення. Якщо слова суперечать одне одному, напрямок невідомий. */
    fun isUp(text: String): Boolean? {
        val t = text.lowercase()
        val up = upWords.any { it in t }
        val down = downWords.any { it in t }
        return if (up == down) null else up
    }

    /**
     * Чи це сповіщення про передачу, що триває. На позначку «триває» не зважаємо: Telegram її не ставить.
     * Без відсотка віримо лише надсиланню, бо «очікування завантаження» може висіти годинами.
     */
    fun isTransfer(done: Int, max: Int, waiting: Boolean, up: Boolean?): Boolean =
        if (waiting) up == true else max > 0 && done < max

    /** Порядок важливості постійних подій: менше число важливіше. */
    fun rank(e: Event): Int = when (e) {
        is LiveEvent -> when (e.kind) {
            LiveKind.INCOMING -> 0
            LiveKind.NAV -> 1
            LiveKind.CALL -> 2
            LiveKind.PROGRESS, LiveKind.DONE -> 4
            LiveKind.OTHER -> 5
        }
        is TimerEvent -> 3
        is UploadEvent -> 4
        is MusicEvent -> 6
        else -> 7
    }
}
