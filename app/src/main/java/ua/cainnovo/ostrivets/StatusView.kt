package ua.cainnovo.ostrivets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val On = Color.White
private val Off = Color(0xFF5E5E5E)

@Composable
fun StatusSide(list: List<Status>) {
    val d by StatusWatcher.data.collectAsState()
    Row(
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        list.forEach { s ->
            when (s) {
                Status.SOUND -> Glyph(
                    when (d.sound) {
                        Sound.ON -> R.drawable.ic_sound_on
                        Sound.VIBRATE -> R.drawable.ic_vibrate
                        Sound.SILENT -> R.drawable.ic_sound_off
                        Sound.DND -> R.drawable.ic_dnd
                    },
                    On,
                )
                Status.WIFI -> Wifi(d.wifi)
                Status.MOBILE -> Mobile(d.mobile)
                Status.BATTERY -> Battery(d.battery, d.charging)
                Status.SPEED -> Small(Format.speed(d.bytesPerSecond), On)
                Status.TIME -> Small(d.time, On)
                Status.ALARM -> {
                    Glyph(R.drawable.ic_alarm, if (d.alarm == null) Off else On)
                    d.alarm?.let { Small(it, On) }
                }
            }
        }
    }
}

@Composable
private fun Battery(percent: Int, charging: Boolean) {
    val color = when {
        charging -> Color(0xFF97C459)
        percent <= 15 -> Color(0xFFF09595)
        else -> On
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (charging) {
            Image(
                painterResource(R.drawable.ic_bolt), "Заряджається",
                Modifier.size(12.dp), colorFilter = ColorFilter.tint(color),
            )
        }
        Small("$percent%", color)
    }
}

@Composable
private fun Small(text: String, color: Color) = Text(
    text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
)

@Composable
private fun Glyph(id: Int, color: Color) = Image(
    painterResource(id), null, Modifier.size(15.dp), colorFilter = ColorFilter.tint(color),
)

/** Крапка й три дуги. Немає з'єднання: усе сіре. */
@Composable
private fun Wifi(level: Int?) = Canvas(Modifier.size(16.dp)) {
    val lit = level ?: 0
    val base = Offset(size.width / 2, size.height * 0.86f)
    drawCircle(if (level != null) On else Off, size.width * 0.09f, base)
    for (i in 1..3) {
        val r = size.width * (0.05f + 0.21f * i)
        drawArc(
            if (lit > i) On else Off, 225f, 90f, false,
            Offset(base.x - r, base.y - r), Size(r * 2, r * 2),
            style = Stroke(size.width * 0.11f, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun Mobile(level: Int) = Canvas(Modifier.size(15.dp)) {
    val w = size.width / 5.5f
    for (i in 0 until 4) {
        val h = size.height * (0.3f + 0.2f * i)
        drawRoundRect(
            if (level > i) On else Off,
            Offset(i * w * 1.5f, size.height * 0.95f - h), Size(w, h), CornerRadius(w / 2),
        )
    }
}
