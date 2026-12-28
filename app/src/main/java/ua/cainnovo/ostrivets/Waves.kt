package ua.cainnovo.ostrivets

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin
import android.graphics.Color as AndroidColor

private val DefaultWave = Color(0xFF4FD8E8)
private const val FRAME_MS = 33L

/** Колір хвиль з обкладинки, з плавним переходом між треками. */
@Composable
fun waveColorOf(art: Bitmap?): Color {
    var target by remember { mutableStateOf(DefaultWave) }
    LaunchedEffect(art) {
        target = art?.let { withContext(Dispatchers.Default) { waveColor(it) } } ?: DefaultWave
    }
    return animateColorAsState(target, tween(600), label = "waveColor").value
}

/** Декоративні хвилі вздовж нижнього краю. Зі справжнім звуком не пов'язані: мікрофон не потрібен. */
@Composable
fun Waves(color: Color, playing: Boolean, modifier: Modifier) {
    val height by animateFloatAsState(if (playing) 1f else 0f, tween(600), label = "waveHeight")
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        // Якщо анімації в телефоні вимкнено, хвилі стоять.
        while (playing && ValueAnimator.areAnimatorsEnabled()) {
            delay(FRAME_MS)
            phase += FRAME_MS / 1000f * 2.4f
        }
    }
    val path = remember { Path() }
    Canvas(modifier) {
        if (height < 0.01f) return@Canvas
        val top = minOf(9.dp.toPx() + size.height * 0.06f, 20.dp.toPx())
        val step = 2.dp.toPx()
        fun layer(c: Color, waves: Float, scale: Float, speed: Float, shift: Float) {
            path.rewind()
            path.moveTo(0f, size.height)
            var x = 0f
            while (x <= size.width) {
                val u = x / size.width
                val edge = sin(PI.toFloat() * u)
                val wave = 0.55f + 0.45f * sin(u * 2 * PI.toFloat() * waves + phase * speed + shift)
                path.lineTo(x, size.height - top * scale * height * edge * wave)
                x += step
            }
            path.lineTo(size.width, size.height)
            path.close()
            drawPath(path, c, alpha = 0.8f)
        }
        layer(lerp(color, Color.Black, 0.45f), 1f, 1f, 1.3f, 0f)
        layer(color, 1.5f, 0.75f, 1f, 2f)
        layer(lerp(color, Color.White, 0.45f), 2.1f, 0.5f, 1.6f, 4f)
    }
}

/** Те саме для значків застосунків. */
fun mainColor(b: Bitmap): Int? = waveColor(b)?.toArgb()

/** Найпомітніший колір обкладинки або null, якщо вона майже без кольору. */
private fun waveColor(art: Bitmap): Color? = runCatching {
    val soft = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
    val side = 24
    val small = Bitmap.createScaledBitmap(soft, side, side, true)
    val pixels = IntArray(side * side)
    small.getPixels(pixels, 0, side, 0, 0, side, side)

    val weight = FloatArray(12)
    val hue = FloatArray(12)
    val sat = FloatArray(12)
    val hsv = FloatArray(3)
    pixels.forEach { p ->
        AndroidColor.colorToHSV(p, hsv)
        if (hsv[1] < 0.25f || hsv[2] < 0.2f) return@forEach
        val i = (hsv[0] / 30f).toInt().coerceIn(0, 11)
        val w = hsv[1] * hsv[2]
        weight[i] += w
        hue[i] += hsv[0] * w
        sat[i] += hsv[1] * w
    }
    val best = weight.indices.maxBy { weight[it] }
    if (weight[best] < pixels.size * 0.02f) return@runCatching null
    Color(
        AndroidColor.HSVToColor(
            floatArrayOf(hue[best] / weight[best], (sat[best] / weight[best]).coerceIn(0.45f, 0.8f), 0.92f)
        )
    )
}.getOrNull()
