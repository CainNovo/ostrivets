package ua.cainnovo.ostrivets

import android.animation.ValueAnimator
import android.graphics.BlendMode
import android.graphics.Paint
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Камера в координатах вікна потоку. */
data class Hole(val x: Float, val y: Float, val radius: Float)

/**
 * Шлях потоку зліва направо. Камеру оминає знизу дугою кола з плавними входами.
 * Точки стоять на рівній відстані вздовж шляху, тож частинки на дузі не прискорюються.
 */
class StreamPath(from: Float, to: Float, private val mid: Float, bottom: Float, hole: Hole?) {
    val x = FloatArray(SIZE + 1)
    val y = FloatArray(SIZE + 1)
    val nx = FloatArray(SIZE + 1)
    val ny = FloatArray(SIZE + 1)

    /** 1: потік вільний, 0: стиснутий між камерою й краєм острівця. */
    val free = FloatArray(SIZE + 1)

    /** Половина товщини потоку під камерою. */
    val narrow: Float

    init {
        val gap = if (hole == null) 0f else (bottom - hole.y - hole.radius).coerceAtLeast(0f)
        narrow = gap * 0.4f
        // Найнижча точка дуги: посередині між камерою і краєм.
        val depth = if (hole == null) 0f else hole.y + hole.radius + gap / 2 - mid
        val bend = depth > 1f
        val arc = depth * 1.5f
        val entry = depth * 1.95f
        val up = arc - depth
        val half = if (bend) sqrt((arc + entry) * (arc + entry) - (entry + up) * (entry + up)) else 0f
        val touch = if (bend) half * arc / (arc + entry) else 0f
        fun drop(d: Float) = when {
            !bend || d >= half -> 0f
            d < touch -> sqrt(arc * arc - d * d) - up
            else -> entry - sqrt((entry * entry - (half - d) * (half - d)).coerceAtLeast(0f))
        }
        val steps = SIZE * 4
        val rawX = FloatArray(steps + 1) { from + (to - from) * it / steps }
        val rawY = FloatArray(steps + 1) { if (hole == null) mid else mid + drop(abs(rawX[it] - hole.x)) }
        val length = FloatArray(steps + 1)
        for (i in 1..steps) length[i] = length[i - 1] + hypot(rawX[i] - rawX[i - 1], rawY[i] - rawY[i - 1])
        var k = 0
        for (i in 0..SIZE) {
            while (k < steps && length[k] < length[steps] * i / SIZE) k++
            x[i] = rawX[k]
            y[i] = rawY[k]
            free[i] = if (hole == null || !bend) 1f
            else ((abs(rawX[k] - hole.x) - half * 0.75f) / (depth * 1.5f)).coerceIn(0f, 1f)
        }
        for (i in 0..SIZE) {
            val a = (i - 3).coerceAtLeast(0)
            val b = (i + 3).coerceAtMost(SIZE)
            val dx = x[b] - x[a]
            val dy = y[b] - y[a]
            val l = hypot(dx, dy).coerceAtLeast(0.001f)
            nx[i] = -dy / l
            ny[i] = dx / l
        }
    }

    companion object {
        const val SIZE = 300
    }
}

/** Частинки. Уся пам'ять виділяється один раз, кожен кадр лише рахує й малює. */
private class Particles(private val count: Int, still: Boolean) {
    private val random = Random(7)
    // Від'ємне місце: частинка ще не вилетіла, тож на початку потік виростає з телефона.
    private val at = FloatArray(count) { if (still) random.nextFloat() else -random.nextFloat() }
    private val side = FloatArray(count) { spread() }
    private val pace = FloatArray(count) { 0.6f + random.nextFloat() * 0.8f }
    private val phase = FloatArray(count) { random.nextFloat() * 6.3f }
    private val sway = FloatArray(count) { 1f + random.nextFloat() * 2.2f }
    private val big = BooleanArray(count) { random.nextFloat() < 0.05f }

    private val px = FloatArray(count)
    private val py = FloatArray(count)
    private val key = IntArray(count)
    private val starts = IntArray(BUCKETS + 1)
    private val next = IntArray(BUCKETS)
    private val points = FloatArray(count * 2)
    private val colors = IntArray(COLORS) { i ->
        val a = ((i / (COLORS - 1f) - 0.2f) / 0.6f).coerceIn(0f, 1f)
        val k = a * a * (3 - 2 * a)
        android.graphics.Color.rgb((255 - 165 * k).toInt(), (255 - 37 * k).toInt(), (255 - 33 * k).toInt())
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        blendMode = BlendMode.PLUS
    }

    private var time = 1.2f
    private var speed = 1f

    /** Частка частинок, яку телефон устигає малювати. */
    private var share = 1f
    private var slow = 0f

    private fun spread() =
        (random.nextFloat() + random.nextFloat() + random.nextFloat() + random.nextFloat() - 2) / 2

    fun step(dt: Float, target: Float, flowing: Boolean) {
        // Кадри постійно запізнюються: краще менше частинок, ніж ривки.
        slow = slow * 0.95f + (if (dt > 0.026f) 0.05f else 0f)
        if (slow > 0.5f && share > 0.3f) {
            share *= 0.75f
            slow = 0f
        }
        speed += (target - speed) * minOf(1f, dt * 3)
        time += dt * (0.5f + speed * 0.2f)
        val move = dt * if (flowing) 0.1f + speed * 0.08f else 0.8f
        for (i in 0 until count) {
            if (at[i] >= GONE) {
                if (flowing) at[i] = -random.nextFloat() * 0.6f
                continue
            }
            if (!flowing && at[i] < 0) {
                at[i] = GONE
                continue
            }
            at[i] += move * pace[i]
            if (at[i] > 1f) {
                at[i] = if (flowing) at[i] - 1f else GONE
                side[i] = spread()
            }
        }
    }

    fun draw(canvas: android.graphics.Canvas, path: StreamPath, height: Float, dp: Float, reverse: Boolean) {
        val first = (time * 0.4f) % 1.5f - 0.25f
        val second = (time * 0.4f + 0.75f) % 1.5f - 0.25f
        starts.fill(0)
        val shown = (count * share * (0.65f + 0.35f * (speed / 4f).coerceAtMost(1f))).toInt()
        for (i in 0 until shown) {
            key[i] = -1
            val t = at[i]
            if (t < 0f || t > 1f) continue
            val u = if (reverse) 1f - t else t
            val s = (u * StreamPath.SIZE).roundToInt()
            val arch = sin(PI.toFloat() * u)
            val a = (t - first) / 0.28f
            val b = (t - second) / 0.22f
            val wave = maxOf(exp(-a * a), 0.65f * exp(-b * b))
            val o = side[i]
            val wide = (o * 1.25f * (0.65f + 0.35f * sin(t * 5.2f - time * 1.7f + o * 1.6f)) +
                sin(time * sway[i] + phase[i]) * 0.07f) * height * (0.45f + 0.55f * arch) +
                sin(t * 3.4f - time * 1.3f) * height * 0.3f
            val off = wide * path.free[s] + o * path.narrow * (1 - path.free[s])
            px[i] = path.x[s] + path.nx[s] * off
            py[i] = path.y[s] + path.ny[s] * off
            val alpha = minOf(1f, arch * 2.2f) * (0.3f + 0.7f * wave) * (1 - abs(o) * 0.45f)
            val level = (alpha * ALPHAS).roundToInt().coerceAtMost(ALPHAS)
            if (level == 0) continue
            val color = (u * (COLORS - 1)).roundToInt()
            val k = ((if (big[i]) 1 else 0) * COLORS + color) * ALPHAS + level - 1
            key[i] = k
            starts[k + 1]++
        }
        // Групуємо за кольором, щоб тисячі точок стали кількома десятками викликів.
        for (k in 0 until BUCKETS) {
            starts[k + 1] += starts[k]
            next[k] = starts[k]
        }
        for (i in 0 until shown) {
            val k = key[i]
            if (k < 0) continue
            val n = next[k]++
            points[n * 2] = px[i]
            points[n * 2 + 1] = py[i]
        }
        for (k in 0 until BUCKETS) {
            val n = starts[k + 1] - starts[k]
            if (n == 0) continue
            paint.color = colors[(k / ALPHAS) % COLORS]
            paint.alpha = 255 * (k % ALPHAS + 1) / ALPHAS
            paint.strokeWidth = dp * if (k >= COLORS * ALPHAS) 1.5f else 0.8f
            canvas.drawPoints(points, starts[k] * 2, n * 2, paint)
        }
    }

    private companion object {
        const val GONE = 2f
        const val COLORS = 13
        const val ALPHAS = 6
        const val BUCKETS = COLORS * ALPHAS * 2
    }
}

/**
 * Потік частинок від телефона ліворуч до хмари праворуч, [reverse]: навпаки.
 * [speed]: МБ/с. [flowing] = false: нові частинки не вилітають, останні долітають.
 */
@Composable
fun Stream(
    count: Int, left: Dp, right: Dp, height: Dp, speed: Float, flowing: Boolean, modifier: Modifier,
    reverse: Boolean = false, hole: Hole? = null,
) {
    val context = LocalContext.current
    val animated = remember { ValueAnimator.areAnimatorsEnabled() }
    val particles = remember(count) {
        val saving = context.getSystemService(PowerManager::class.java).isPowerSaveMode
        Particles(if (saving) count / 2 else count, still = !animated)
    }
    val target by rememberUpdatedState(speed.coerceIn(0.3f, 6f))
    val open by rememberUpdatedState(flowing)
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(particles) {
        var last = 0L
        while (animated) {
            withFrameNanos { now ->
                // На екрані 120 Гц досить кожного другого кадру.
                if (last == 0L) last = now
                val dt = (now - last) / 1e9f
                if (dt >= 0.012f) {
                    last = now
                    particles.step(dt.coerceAtMost(0.05f), target, open)
                    frame.longValue = now
                }
            }
        }
    }
    // Шлях перераховується, лише коли змінюються розміри.
    val cache = remember { arrayOfNulls<Any>(2) }
    Canvas(modifier) {
        frame.longValue
        val key = listOf(size, left, right, hole)
        if (cache[0] != key) {
            cache[0] = key
            cache[1] = StreamPath(
                left.toPx(), maxOf(size.width - right.toPx(), left.toPx() + 1f), size.height / 2, size.height,
                hole?.let { Hole(it.x * density, it.y * density, it.radius * density) },
            )
        }
        drawIntoCanvas {
            particles.draw(it.nativeCanvas, cache[1] as StreamPath, height.toPx(), 1.dp.toPx(), reverse)
        }
    }
}
