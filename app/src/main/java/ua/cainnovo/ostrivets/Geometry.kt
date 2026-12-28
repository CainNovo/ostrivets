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

/** Де стоять острівець і картка. Тим самим розрахунком користуються малювання і ловля дотиків. */
class Geometry(
    private val s: Settings,
    private val camera: Camera,
    private val density: Float,
    private val fontScale: Float,
    screenPx: Int,
) {
    private val screen = screenPx / density

    fun hidden(): Box4 {
        val d = camera.diameter / density
        return Box4(camera.cx / density - d / 2, camera.cy / density - d / 2, d, d)
    }

    fun pill(e: Event): Box4 {
        val w = if (e is NoteEvent) maxOf(NOTE_WIDTH, s.widthDp) else s.widthDp
        val top = (camera.cy / density - s.heightDp / 2f + s.offsetYDp).coerceAtLeast(0f)
        return Box4(camera.cx / density + s.offsetXDp - w / 2f, top, w.toFloat(), s.heightDp.toFloat())
    }

    /** [rows] потрібне лише для картки статусів. */
    fun card(e: Event, rows: Int): Box4 {
        val pill = pill(e)
        val w = minOf(screen - 24f, 400f)
        return Box4((screen - w) / 2, pill.top + pill.height + CARD_GAP, w, cardHeight(e, rows, w))
    }

    private fun cardHeight(e: Event, rows: Int, width: Float): Float {
        val text = fontScale.coerceAtLeast(1f)
        return when (e) {
            StatusEvent -> {
                val n = rows.coerceAtLeast(1)
                32f + n * PANEL_ROW + (n - 1) * PANEL_ROW_GAP
            }
            is MusicEvent -> if (e.durationMs > 0) 108f + 34 * text else 76f + 20 * text
            is TimerEvent -> (if (e.actions.isEmpty()) 28f else 76f) + 40 * text
            is ChargingEvent -> 48f + 40 * text
            is NoteEvent -> {
                val perLine = ((width - 92) / (6.8f * text)).coerceAtLeast(10f)
                val lines = e.text.split('\n')
                    .sumOf { ceil(it.length / perLine).toInt().coerceAtLeast(1) }.coerceIn(1, NOTE_LINES)
                32f + (22 + lines * 18) * text
            }
        }
    }

    companion object {
        const val NOTE_LINES = 4
        private const val NOTE_WIDTH = 236
        private const val CARD_GAP = 10f
    }
}
