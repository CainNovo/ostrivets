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

/** Де стоїть острівець, компактний і розгорнутий. Тим самим розрахунком користуються малювання і ловля дотиків. */
class Geometry(
    private val s: Settings,
    private val camera: Camera,
    private val density: Float,
    private val fontScale: Float,
    screenPx: Int,
    status: StatusData,
    measure: Measure,
    badge: Boolean = false,
    /** Поруч стоїть кружечок другої події. */
    private val bubble: Boolean = false,
) {
    private val screen = screenPx / density
    private val compact = CompactSize(s, status, fontScale, measure, badge)

    /** Скільки рядків тексту вміщується в компактний острівець. */
    val lines get() = compact.lines
    fun badgeLeft(e: Event) = compact.badgeLeft(e)

    fun hidden(): Box4 {
        val d = camera.diameter / density
        return Box4(camera.cx / density - d / 2, camera.cy / density - d / 2, d, d)
    }

    fun pill(e: Event): Box4 {
        // Половини однакові, тож ширину задає більша, а камера лишається посередині.
        val (left, right) = compact.halves(e)
        val need = 2 * maxOf(left, right) + camera.diameter / density + CAMERA_GAP + 2 * EDGE
        val side = if (bubble) 2 * (s.heightDp + BUBBLE_GAP) else 0f
        val max = maxOf(s.maxWidthDp, s.widthDp).toFloat().coerceAtMost(screen - 8 - side)
        val w = need.coerceIn(minOf(s.widthDp.toFloat(), max), max)
        val top = (camera.cy / density - s.heightDp / 2f + s.offsetYDp).coerceAtLeast(0f)
        return Box4(camera.cx / density + s.offsetXDp - w / 2f, top, w, s.heightDp.toFloat())
    }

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
            is BriefEvent -> 20f + 58 * text + if (e.kind == BriefKind.LOW_BATTERY) 50f else 0f
            is ChargingEvent -> 20f + 66 * text
            is NoteEvent -> 20f + noteText(e, width, text)
            // Рядок кнопок є завжди: у ньому щонайменше «Очистити».
            is NotesEvent -> noteText(e.current, width, text) + 58f + if (e.notes.size > 1) 14f else 4f
        }
    }

    private fun noteText(e: NoteEvent, width: Float, text: Float): Float {
        val perLine = ((width - 92) / (6.8f * text)).coerceAtLeast(10f)
        val lines = e.text.split('\n')
            .sumOf { ceil(it.length / perLine).toInt().coerceAtLeast(1) }.coerceIn(1, NOTE_LINES)
        return maxOf(54f, (22 + lines * 18) * text)
    }

    companion object {
        const val NOTE_LINES = 4
        const val AMBIENT_ROW = 62
        const val ALARM_ROW = 84
        const val CALM_ROW = 64

        /** Відступ вмісту від краю острівця і проміжок навколо камери. */
        const val EDGE = 9f
        const val BUBBLE_GAP = 6f
        const val CAMERA_GAP = 6f
    }
}
