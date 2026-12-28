package ua.cainnovo.ostrivets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

const val PANEL_ROW = 20
const val PANEL_ROW_GAP = 10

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
                    if (d.dnd) R.drawable.ic_dnd else soundIcon(d.sound),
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
                else -> Unit
            }
        }
    }
}

private fun soundIcon(s: Sound) = when (s) {
    Sound.ON -> R.drawable.ic_sound_on
    Sound.VIBRATE -> R.drawable.ic_vibrate
    Sound.SILENT -> R.drawable.ic_sound_off
}

/** Розгорнута панель: ряди активних значків. */
@Composable
fun StatusPanel(rows: List<List<Status>>, d: StatusData) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(PANEL_ROW_GAP.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (rows.isEmpty()) {
            Row(Modifier.height(PANEL_ROW.dp), verticalAlignment = Alignment.CenterVertically) {
                Small("Усе вимкнено", Color(0xFFB3B3B3))
            }
        }
        rows.forEach { row ->
            Row(
                Modifier.height(PANEL_ROW.dp),
                horizontalArrangement = Arrangement.spacedBy(Status.PANEL_GAP.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { row.forEach { PanelItem(it, d) } }
        }
    }
}

@Composable
private fun PanelItem(s: Status, d: StatusData) = Row(
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    when (s) {
        Status.WIFI -> Wifi(d.wifi, 18.dp)
        Status.MOBILE -> Mobile(d.mobile, 17.dp)
        Status.BATTERY -> Battery(d.battery, d.charging)
        Status.SPEED -> {
            Glyph(R.drawable.ic_speed, On, 16.dp)
            Small(Format.speed(d.bytesPerSecond), On)
        }
        Status.ALARM -> {
            Glyph(R.drawable.ic_alarm, On, 18.dp)
            Small(d.alarm.orEmpty(), On)
        }
        Status.SOUND -> Glyph(soundIcon(d.sound), On, 18.dp, s.title)
        Status.DND -> Glyph(R.drawable.ic_dnd, On, 18.dp, s.title)
        Status.AIRPLANE -> Glyph(R.drawable.ic_airplane, On, 18.dp, s.title)
        Status.NFC -> Glyph(R.drawable.ic_nfc, On, 17.dp, s.title)
        Status.BLUETOOTH -> Glyph(R.drawable.ic_bluetooth, On, 18.dp, s.title)
        Status.DATA_SAVER -> Glyph(R.drawable.ic_data_saver, On, 17.dp, s.title)
        Status.LOCATION -> Glyph(R.drawable.ic_location, On, 18.dp, s.title)
        Status.POWER_SAVE -> Glyph(R.drawable.ic_power_save, On, 18.dp, s.title)
        Status.HOTSPOT -> Glyph(R.drawable.ic_hotspot, On, 18.dp, s.title)
        Status.VPN -> Glyph(R.drawable.ic_vpn, On, 18.dp, s.title)
        Status.TIME -> Unit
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
private fun Glyph(id: Int, color: Color, size: Dp = 15.dp, description: String? = null) = Image(
    painterResource(id), description, Modifier.size(size), colorFilter = ColorFilter.tint(color),
)

/** Крапка й три дуги. Немає з'єднання: усе сіре. */
@Composable
private fun Wifi(level: Int?, side: Dp = 16.dp) = Canvas(Modifier.size(side)) {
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
private fun Mobile(level: Int, side: Dp = 15.dp) = Canvas(Modifier.size(side)) {
    val w = size.width / 5.5f
    for (i in 0 until 4) {
        val h = size.height * (0.3f + 0.2f * i)
        drawRoundRect(
            if (level > i) On else Off,
            Offset(i * w * 1.5f, size.height * 0.95f - h), Size(w, h), CornerRadius(w / 2),
        )
    }
}
