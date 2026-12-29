package ua.cainnovo.ostrivets

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.LocalTime
import kotlin.math.sin

/** Фон розгорнутого острівця в кольорі події. Компактний лишається чорним, щоб зливатися з камерою. */
@Composable
fun Backdrop(e: Event, wave: Color, modifier: Modifier) {
    when (e) {
        is MusicEvent -> if (e.art != null) Cover(e.art, modifier) else Glow(wave, modifier)
        is NoteEvent -> Glow(Color(e.color), modifier)
        is NotesEvent -> if (e.notes.isNotEmpty()) Glow(Color(e.current.color), modifier)
        // Світло частинок видно лише на чорному.
        is UploadEvent -> Unit
        AskEvent -> Unit
        is AssistantEvent -> Glow(Color(e.note.color), modifier)
        is LiveEvent -> Glow(Color(e.color), modifier)
        is TimerEvent -> Glow(Color(0xFFBA7517), modifier)
        is BriefEvent -> Glow(lerp(Color(e.color), Color.Black, 0.25f), modifier)
        is MeetingEvent -> Glow(Color(0xFF17A984), modifier)
        is ChargingEvent -> Liquid(e.percent, modifier)
        is AmbientEvent -> when (e.data.alert?.state) {
            AlertState.RED -> Danger(Color(0xFFB93030), modifier)
            AlertState.YELLOW -> Danger(Color(0xFFB07800), modifier)
            else -> Sky(modifier)
        }
        StatusEvent -> Unit
    }
}

@Composable
private fun Glow(color: Color, modifier: Modifier) {
    val c by animateColorAsState(lerp(color, Color.Black, 0.35f), tween(400), label = "glow")
    Box(modifier.drawBehind { drawRect(Brush.radialGradient(listOf(c, Color.Transparent), Offset.Zero, size.width)) })
}

@Composable
private fun Sky(modifier: Modifier) {
    val day = LocalTime.now().hour in 7..18
    val colors = if (day) listOf(Color(0xFF185FA5), Color(0xFF0C447C)) else listOf(Color(0xFF0C2F57), Color(0xFF06182D))
    Box(modifier.background(Brush.verticalGradient(colors)))
}

/** Повільна пульсація: десять кадрів на секунду досить, щоб не садити батарею. */
@Composable
private fun Danger(color: Color, modifier: Modifier) {
    val phase = rememberPhase(100, 2.4f)
    Box(modifier.drawBehind {
        val glow = 0.8f + 0.2f * sin(phase.value)
        drawRect(lerp(Color.Black, color, 0.28f))
        drawRect(
            Brush.radialGradient(listOf(color, Color.Transparent), Offset(0f, size.height * 0.4f), size.width),
            alpha = glow,
        )
    })
}

/** Вікно, заповнене до поточного відсотка. */
@Composable
private fun Liquid(percent: Int, modifier: Modifier) {
    val phase = rememberPhase(33, 2.2f)
    val path = remember { Path() }
    Canvas(modifier) {
        val level = size.width * percent.coerceIn(0, 100) / 100f
        fun layer(c: Color, shift: Float, swing: Float) {
            path.rewind()
            path.moveTo(0f, 0f)
            var y = 0f
            while (y <= size.height) {
                path.lineTo(level + swing * sin(y / 14.dp.toPx() + phase.value + shift), y)
                y += 2.dp.toPx()
            }
            path.lineTo(0f, size.height)
            path.close()
            drawPath(path, c)
        }
        layer(Color(0xFF3B6D11), 2f, 6.dp.toPx())
        layer(Color(0xFF27500A), 0f, 4.dp.toPx())
    }
}

/** Фаза хвилі. Якщо анімації в телефоні вимкнено, стоїть. */
@Composable
private fun rememberPhase(frameMs: Long, speed: Float): androidx.compose.runtime.State<Float> {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (ValueAnimator.areAnimatorsEnabled()) {
            delay(frameMs)
            phase.floatValue += frameMs / 1000f * speed
        }
    }
    return phase
}
