package ua.cainnovo.ostrivets

import android.graphics.Rect
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Камера в пікселях екрана: центр і діаметр. */
data class Camera(val cx: Int, val cy: Int, val diameter: Int)

/** Прямокутник на екрані в dp. */
data class Box4(val left: Float, val top: Float, val width: Float, val height: Float) {
    fun toPx(density: Float) = Rect(
        (left * density).roundToInt(), (top * density).roundToInt(),
        ((left + width) * density).roundToInt(), ((top + height) * density).roundToInt(),
    )
}

/** Розрахунок для того, що показує [ui]. */
fun geometryOf(
    ui: Ui, s: Settings, camera: Camera, density: Float, fontScale: Float, screenPx: Int,
    status: StatusData, measure: Measure, around: Ambient,
) = Geometry(
    s, camera, density, fontScale, screenPx, status, measure,
    badge = ui.badge(s, around), bubble = ui.second != null,
    uneven = s.spread == Spread.UNEVEN || s.spread == Spread.SHORT && ui.short,
)

/** Де стоїть острівець, компактний і розгорнутий. Тим самим розрахунком користуються малювання і ловля дотиків. */
class Geometry(
    private val s: Settings,
    private val camera: Camera,
    private val density: Float,
    private val fontScale: Float,
    screenPx: Int,
    status: StatusData,
    private val measure: Measure,
    badge: Boolean = false,
    /** Поруч стоїть кружечок другої події. */
    private val bubble: Boolean = false,
    /** Кожен бік росте лише під свій вміст. */
    private val uneven: Boolean = false,
) {
    private val screen = screenPx / density

    /** Де в острівці лишається місце для камери. */
    private val anchor = camera.cx / density + s.offsetXDp
    private val hole = camera.diameter / density + CAMERA_GAP
    private val compact = CompactSize(s, status, fontScale, measure, badge)

    /** Скільки рядків тексту вміщується в компактний острівець. */
    val lines get() = compact.lines
    fun badgeLeft(e: Event) = compact.badgeLeft(e)
    fun stream(e: Event) = compact.stream(e)

    /** Камера в координатах [box]. */
    fun holeIn(box: Box4) =
        Hole(camera.cx / density - box.left, camera.cy / density - box.top, camera.diameter / density / 2)

    fun hidden(): Box4 {
        val d = camera.diameter / density
        return Box4(camera.cx / density - d / 2, camera.cy / density - d / 2, d, d)
    }

    fun pill(e: Event): Box4 {
        // Половини однакові, тож ширину задає більша, а камера лишається посередині.
        val (left, right) = compact.halves(e)
        val need = 2 * maxOf(left, right) + hole + 2 * EDGE
        val side = if (bubble) 2 * (s.heightDp + BUBBLE_GAP) else 0f
        val max = maxOf(s.maxWidthDp, s.widthDp).toFloat().coerceAtMost(screen - 8 - side)
        val top = (camera.cy / density - s.heightDp / 2f + s.offsetYDp).coerceAtLeast(0f)
        if (uneven) {
            // Жоден бік не довший, ніж міг би бути в рівному острівці.
            val l = (left + hole / 2 + EDGE).coerceAtMost(max / 2)
            val r = (right + hole / 2 + EDGE).coerceAtMost(max / 2)
            return Box4(anchor - l, top, l + r, s.heightDp.toFloat())
        }
        val w = need.coerceIn(minOf(s.widthDp.toFloat(), max), max)
        return Box4(anchor - w / 2f, top, w, s.heightDp.toFloat())
    }

    /**
     * Нове сповіщення: острівець на кілька секунд більший. Верхній край той самий.
     * По боках лишається місце для годинника й батареї.
     */
    fun peek(e: NoteEvent): Box4 {
        val pill = pill(e)
        if (!CompactSize.isOpen(e, s)) return Box4(pill.left - 10, pill.top, pill.width + 20, pill.height + 8)
        val w = (screen - 96f).coerceIn(200f, 320f)
        val left = minOf(pill.left, anchor - w / 2)
        val width = maxOf(pill.left + pill.width, anchor + w / 2) - left
        val text = CompactSize.peekText(e, s)
        val picture = CompactSize.notePicture(e, s)?.let { peekPicture(it, text != null) }
        val room = width - 2 * PEEK_SIDE - (picture?.let { it.first + PEEK_GAP } ?: 0f)
        // Слова переносяться цілими, тож рядок заповнюється не до кінця.
        val lines = text?.let { ceil(measure.width(it, 13f) / (room * 0.9f)).toInt().coerceIn(1, PEEK_LINES) } ?: 0
        val body = maxOf(lines * 18f * fontScale, picture?.second ?: 0f)
        return Box4(left, pill.top, width, pill.height + if (body == 0f) 8f else body + 12f)
    }

    /** Місце для вмісту ліворуч і праворуч від камери в [box] з відступом [padding] від країв. */
    fun sides(box: Box4, padding: Float): Pair<Float, Float> =
        (anchor - hole / 2 - box.left - padding).coerceAtLeast(1f) to
            (box.left + box.width - anchor - hole / 2 - padding).coerceAtLeast(1f)

    /** Кружечок другої події праворуч від [pill]. */
    fun bubble(pill: Box4) =
        Box4(pill.left + pill.width + BUBBLE_GAP, pill.top, s.heightDp.toFloat(), s.heightDp.toFloat())

    /**
     * Розгорнутий острівець: верхній край той самий, що в компактного.
     * [rows] потрібне лише для статусів.
     */
    fun card(e: Event, rows: Int): Box4 {
        val w = minOf(screen - 24f, 400f)
        return Box4((screen - w) / 2, pill(e).top, w, s.heightDp + bodyHeight(e, rows, w))
    }

    /** Висота вмісту під рядком камери. */
    private fun bodyHeight(e: Event, rows: Int, width: Float): Float {
        val text = fontScale.coerceAtLeast(1f)
        return when (e) {
            is AmbientEvent -> {
                val weather = if (e.data.weather == null) 0 else AMBIENT_ROW
                val alert = if (e.data.alert == null) 0 else if (e.data.alarm) ALARM_ROW else CALM_ROW
                16f + (weather + alert) * text
            }
            StatusEvent -> {
                val n = rows.coerceAtLeast(1)
                20f + n * PANEL_ROW + (n - 1) * PANEL_ROW_GAP
            }
            is MusicEvent -> if (e.durationMs > 0) 94f + 34 * text else 64f + 20 * text
            is LiveEvent -> {
                val call = e.kind == LiveKind.CALL || e.kind == LiveKind.INCOMING
                20f + 58 * text + (if (e.progress != null) 14f else 0f) +
                    if (call) 56f else if (e.actions.isEmpty()) 0f else 50f
            }
            is TimerEvent -> if (e.actions.isEmpty()) 96f else 142f
            is UploadEvent -> 64f + 100 * text
            is BriefEvent -> 20f + 58 * text + if (e.kind == BriefKind.LOW_BATTERY) 50f else 0f
            is MeetingEvent -> 70f + (58 + if (e.place.isEmpty()) 0 else 18) * text
            is ChargingEvent -> 20f + 66 * text
            is NoteEvent -> 20f + noteText(e, width, text) + noteImage(e, width)
            // Рядок кнопок є завжди: у ньому щонайменше «Очистити».
            is NotesEvent -> noteText(e.current, width, text) + noteImage(e.current, width) + 58f + if (e.notes.size > 1) 14f else 4f
        }
    }

    private fun noteImage(e: NoteEvent, width: Float): Float =
        e.picture?.let { imageHeight(it.ratio, it.sticker, width - 2 * CARD_SIDE) + IMAGE_GAP } ?: 0f

    private fun noteText(e: NoteEvent, width: Float, text: Float): Float {
        val perLine = ((width - 92) / (6.8f * text)).coerceAtLeast(10f)
        val lines = e.text.split('\n')
            .sumOf { ceil(it.length / perLine).toInt().coerceAtLeast(1) }.coerceIn(1, NOTE_LINES)
        return maxOf(54f, (22 + lines * 18) * text)
    }

    companion object {
        const val NOTE_LINES = 4
        const val CARD_SIDE = 22f
        const val IMAGE_GAP = 10f

        /** Фото видно повністю: високе стає вужчим, а не обрізається. */
        fun imageHeight(ratio: Float, sticker: Boolean, width: Float): Float =
            (width * ratio).coerceIn(40f, if (sticker) 110f else 170f)
        const val PEEK_LINES = 2
        const val PEEK_SIDE = 14f
        const val PEEK_GAP = 10f

        /** Мініатюра в короткому розширенні: поруч із текстом квадратна, без тексту більша. */
        fun peekPicture(p: Picture, withText: Boolean): Pair<Float, Float> =
            if (withText) 38f to 38f else (72f / p.ratio.coerceAtLeast(0.01f)).coerceIn(40f, 180f) to 72f

        const val AMBIENT_ROW = 62
        const val ALARM_ROW = 84
        const val CALM_ROW = 64

        /** Відступ вмісту від краю острівця і проміжок навколо камери. */
        const val EDGE = 9f
        const val BUBBLE_GAP = 6f
        const val CAMERA_GAP = 6f
    }
}
