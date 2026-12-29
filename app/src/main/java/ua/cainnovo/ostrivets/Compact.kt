package ua.cainnovo.ostrivets

import android.graphics.Paint
import android.graphics.Typeface

/** Ширина тексту в dp для розміру в sp. */
fun interface Measure {
    fun width(text: String, sp: Float): Float
}

class PaintMeasure(private val density: Float, private val fontScale: Float) : Measure {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, 500, false)
    }

    override fun width(text: String, sp: Float): Float {
        paint.textSize = sp * density * fontScale
        return paint.measureText(text) / density
    }
}

/** Скільки місця (dp) треба кожній половині компактного острівця. */
class CompactSize(
    private val s: Settings,
    private val status: StatusData,
    private val fontScale: Float,
    private val m: Measure,
    /** Поруч із подією стоїть трикутник тривоги. */
    private val badge: Boolean = false,
) {
    /** Два рядки, лише якщо вони вміщуються у висоту острівця. */
    val lines = if (s.heightDp >= 23 * fontScale) 2 else 1

    fun halves(e: Event): Pair<Float, Float> {
        val (left, right) = content(e)
        val extra = BADGE + GAP
        return when {
            !badge -> left to right
            left <= right -> left + extra to right
            else -> left to right + extra
        }
    }

    /** Трикутник стає туди, де вільніше, щоб половини були рівніші. */
    fun badgeLeft(e: Event): Boolean = content(e).let { (left, right) -> left <= right }

    private fun content(e: Event): Pair<Float, Float> = when (e) {
        is AmbientEvent -> {
            val w = e.data.weather
            val a = e.data.alert
            (if (w == null) 0f else ICON + GAP + m.width(w.temp ?: "—", 13f)) to
                if (a == null) 0f else ICON + if (a.since == null) 0f else GAP + m.width("00:00", 12f)
        }
        is LiveEvent -> when (e.kind) {
            LiveKind.INCOMING -> ICON + GAP + block(e.title) to m.width("дзвонить", 12f)
            LiveKind.CALL -> ICON + GAP + (if (e.startedAt == null) block(e.title) else m.width("00:00", 13f)) to ICON
            LiveKind.NAV -> ICON + GAP + m.width(e.distance ?: "", 13f) to block(e.street)
            LiveKind.PROGRESS -> ICON to m.width("100%", 13f)
            LiveKind.DONE -> ICON to m.width("Готово", 13f)
            LiveKind.OTHER -> ICON to block(e.chip ?: e.title.ifBlank { e.text })
        }
        is UploadEvent -> ICON + STREAM to ICON + STREAM
        StatusEvent -> side(s.left) to side(s.right)
        is MusicEvent -> ICON + GAP + block(e.title) to
            ICON + if (e.artist.isBlank()) 0f else GAP + block(e.artist)
        is BriefEvent -> ICON + (e.name?.let { GAP + block(it) } ?: 0f) to m.width(e.short, 13f)
        is MeetingEvent -> ICON + GAP + block(meetingName(e, s)) to maxOf(m.width("00 хв", 13f), m.width("зараз", 13f))
        is ChargingEvent -> ICON + (if (e.remainingMs > 0) GAP + block(Format.duration(e.remainingMs)) else 0f) to
            m.width("${e.percent}%", 13f)
        is TimerEvent -> ICON to maxOf(
            m.width("00:00", 13f),
            m.width(zeros(e.endAt?.let { Format.countdown(it - System.currentTimeMillis()) } ?: e.text.orEmpty()), 13f),
        )
        is NotesEvent ->
            if (e.notes.size == 1) content(e.current) else ICON to m.width("${e.notes.size}", 13f)
        is NoteEvent -> {
            val text = noteText(e, s)
            val picture = notePicture(e, s) != null
            if (picture) {
                val left = ICON + GAP + block(e.sender)
                left to THUMB + if (text == null) 0f else GAP + minOf(block(text), maxOf(left, NOTE_TEXT) - THUMB)
            } else if (text == null) {
                ICON to m.width(noteName(e, s), 13f)
            } else {
                // Довге повідомлення не розтягує острівець, коли ліворуч нічим зайняти місце.
                val left = ICON + GAP + block(e.sender)
                left to minOf(block(text), maxOf(left, NOTE_TEXT))
            }
        }
    }

    /** Скільки від країв вмісту займають телефон і хмара; між ними тече потік. null: потоку немає. */
    fun stream(e: Event): Pair<Float, Float>? {
        if (e !is UploadEvent) return null
        val sign = if (badge) BADGE + GAP else 0f
        val onLeft = badge && badgeLeft(e)
        return ICON + 3f + (if (onLeft) sign else 0f) to ICON + 3f + (if (onLeft) 0f else sign)
    }

    /** Найменша ширина, за якої текст вміщується в [lines] рядків. */
    private fun block(text: String): Float {
        val one = m.width(text, TEXT)
        if (lines == 1 || one <= SHORT) return one + SLACK
        val words = text.split(' ').filter { it.isNotEmpty() }
        val best = (1 until words.size).minOfOrNull { i ->
            maxOf(
                m.width(words.take(i).joinToString(" "), TEXT),
                m.width(words.drop(i).joinToString(" "), TEXT),
            )
        }
        return maxOf(SHORT, best ?: one) + SLACK
    }

    private fun side(list: List<Status>): Float =
        list.sumOf { item(it).toDouble() }.toFloat() + (list.size - 1).coerceAtLeast(0) * 7f

    private fun item(x: Status): Float = when (x) {
        Status.BATTERY -> m.width("${status.battery}%", 12f) + if (status.charging) 12f else 0f
        // Місце із запасом, щоб ширина не смикалася від кожної цифри.
        Status.SPEED -> maxOf(m.width("000 КБ/с", 12f), m.width("0,0 МБ/с", 12f))
        Status.TIME -> m.width(zeros(status.time), 12f)
        Status.ALARM -> 15f + if (status.alarm == null) 0f else 7f + m.width(zeros(status.alarm), 12f)
        else -> 16f
    }

    private fun zeros(t: String) = t.map { if (it.isDigit()) '0' else it }.joinToString("")

    companion object {
        const val TEXT = 11f
        const val BADGE = 19f
        private const val ICON = 20f
        private const val GAP = 6f
        /** Місце для потоку з кожного боку камери: вхід у дугу має бути плавним. */
        private const val STREAM = 56f
        private const val SHORT = 56f
        private const val SLACK = 3f
        private const val NOTE_TEXT = 92f

        /** Мініатюра в компактному острівці, dp. */
        const val THUMB = 32f

        /** Чи видно в острівці сам текст сповіщення. */
        fun isOpen(e: NoteEvent, s: Settings) = s.compactText && s.privacy(e.pkg) == Privacy.FULL

        /** Текст для короткого розширення: довший, ніж у звичайному острівці. */
        fun peekText(e: NoteEvent, s: Settings): String? =
            e.text.replace(Regex("\\s+"), " ").trim().take(200).takeIf {
                isOpen(e, s) && it.isNotEmpty() && !(e.picture != null && Pictures.isLabel(it))
            }

        /** Фото для компактного вигляду або null, якщо його немає чи приховано. */
        fun notePicture(e: NoteEvent, s: Settings): Picture? =
            e.picture?.takeIf { s.compactText && s.privacy(e.pkg) == Privacy.FULL }

        /** Текст поруч із фото: слово «Фото» пропускаємо, підпис лишаємо. */
        fun noteText(e: NoteEvent, s: Settings): String? =
            notePreview(e, s)?.takeUnless { notePicture(e, s) != null && Pictures.isLabel(it) }

        /** Початок повідомлення для правої половини або null, якщо показувати лише відправника. */
        fun notePreview(e: NoteEvent, s: Settings): String? =
            e.text.replace(Regex("\\s+"), " ").trim().take(90)
                .takeIf { s.compactText && it.isNotEmpty() && s.privacy(e.pkg) == Privacy.FULL }

        fun meetingName(e: MeetingEvent, s: Settings) = if (s.calendarNoName) "Подія" else e.title

        /** Відправник або, якщо його приховано, лише назва застосунку. */
        fun noteName(e: NoteEvent, s: Settings): String =
            if (s.privacy(e.pkg) == Privacy.APP_ONLY) e.app.ifBlank { "Сповіщення" } else e.sender
    }
}
