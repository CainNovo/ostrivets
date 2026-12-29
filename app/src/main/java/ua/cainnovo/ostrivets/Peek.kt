package ua.cainnovo.ostrivets

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** Скільки секунд триває світло. Час іде у [SPEED] разів швидше за годинник. */
private const val END = 2.3f
private const val SPEED = 1.3f

/** Час ефекту. Стартує, коли змінюється [burst]; з вимкненими анімаціями телефона не йде. */
@Composable
fun peekClock(burst: Int, peek: Boolean): State<Float> {
    val clock = remember { Animatable(END) }
    LaunchedEffect(burst) {
        if (!peek || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        clock.snapTo(0f)
        clock.animateTo(END, tween((END / SPEED * 1000).toInt(), easing = LinearEasing))
    }
    return clock.asState()
}

private fun part(x: Float) = x.coerceIn(0f, 1f)
private fun smooth(x: Float) = part(x).let { it * it * (3 - 2 * it) }
private fun soft(x: Float) = 1 - (1 - part(x)).pow(3)

/** Значок коротко підстрибує на початку. */
fun peekPop(q: Float): Float {
    val b = part(q / 0.5f)
    return 1f + 0.32f * sin(b * PI.toFloat()) * (1 - b * 0.4f)
}

/** Темний значок на чорному не світився б, тож тоді світло біле. */
fun peekColor(color: Int): Color = Color(color).let { if (it.luminance() < 0.05f) Color.White else it }

/** Світло народжується внизу посередині, двома боками збігається вгорі й гасне слідом. */
@Composable
fun PeekOutline(clock: State<Float>, color: Color, corner: Dp, modifier: Modifier) {
    val right = remember { Path() }
    val left = remember { Path() }
    val piece = remember { Path() }
    val measure = remember { PathMeasure() }
    Canvas(modifier) {
        val q = clock.value
        if (q <= 0f || q >= END) return@Canvas
        val i = 1.2f.dp.toPx()
        val r = (minOf(size.height / 2, corner.toPx()) - i).coerceAtLeast(1f)
        val c = size.width / 2
        val w = size.width - i
        val h = size.height - i
        right.rewind()
        right.moveTo(c, h)
        right.lineTo(w - r, h)
        right.arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 90f, -90f, false)
        right.lineTo(w, i + r)
        right.arcTo(Rect(w - 2 * r, i, w, i + 2 * r), 0f, -90f, false)
        right.lineTo(c, i)
        left.rewind()
        left.moveTo(c, h)
        left.lineTo(i + r, h)
        left.arcTo(Rect(i, h - 2 * r, i + 2 * r, h), 90f, 90f, false)
        left.lineTo(i, i + r)
        left.arcTo(Rect(i, i, i + 2 * r, i + 2 * r), 180f, 90f, false)
        left.lineTo(c, i)
        val head = smooth(q / 0.8f)
        val alpha = 1 - part((q - 1.9f) / 0.4f)
        val core = lerp(Color.White, color, 0.12f)
        for ((path, late) in listOf(right to 1f, left to 1.15f)) {
            val tail = smooth((q - late) / 0.95f)
            if (head - tail < 0.002f) continue
            measure.setPath(path, false)
            piece.rewind()
            measure.getSegment(measure.length * tail, measure.length * head, piece, true)
            // М'яке світіння: кілька ліній різної товщини одна на одній.
            for ((width, power) in listOf(11f to 0.10f, 6.5f to 0.18f, 3.2f to 0.5f)) {
                drawPath(piece, color, power * alpha, Stroke(width.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            }
            drawPath(piece, core, alpha, Stroke(1.6f.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Plus)
        }
    }
}

/** Колір розливається від значка й тане. */
@Composable
fun PeekSpill(clock: State<Float>, color: Color, x: Dp, y: Dp, modifier: Modifier) = Canvas(modifier) {
    val q = clock.value
    if (q <= 0f || q >= END) return@Canvas
    val alpha = 0.8f * (1 - part((q - 0.5f) / 1.2f))
    drawRect(
        Brush.radialGradient(
            0f to color.copy(alpha = alpha), 0.55f to color.copy(alpha = alpha * 0.45f), 1f to color.copy(alpha = 0f),
            center = Offset(x.toPx(), y.toPx()), radius = size.width * 1.15f * soft(q / 0.9f) + 1f,
        )
    )
}

/** Те, чого в звичайному острівці не видно: до двох рядків тексту й більша мініатюра. */
@Composable
fun PeekBody(e: NoteEvent, s: Settings, modifier: Modifier) {
    val text = CompactSize.peekText(e, s)
    val picture = CompactSize.notePicture(e, s)
    Row(
        modifier.fillMaxWidth().padding(horizontal = Geometry.PEEK_SIDE.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        picture?.let { p ->
            val (w, h) = Geometry.peekPicture(p, text != null)
            Image(
                remember(p) { p.bitmap.asImageBitmap() }, if (p.sticker) "Наліпка" else "Фото",
                Modifier.size(w.dp, h.dp).clip(RoundedCornerShape(if (p.sticker) 0.dp else 8.dp)),
                contentScale = if (p.sticker) ContentScale.Fit else ContentScale.Crop,
            )
            if (text != null) Spacer(Modifier.width(Geometry.PEEK_GAP.dp))
        }
        if (text != null) Text(
            text, color = Color(0xFFECECEC), fontSize = 13.sp, lineHeight = 18.sp,
            maxLines = Geometry.PEEK_LINES, overflow = TextOverflow.Ellipsis,
        )
    }
}
