package ua.cainnovo.ostrivets

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CardContent(e: Event, rows: List<List<Status>>, status: StatusData, wave: Color) {
    if (e is MusicEvent) return MusicCard(e, wave)
    Box(Modifier.fillMaxSize().padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
        when (e) {
            StatusEvent -> StatusPanel(rows, status)
            is ChargingEvent -> ChargingCard(e)
            is TimerEvent -> TimerCard(e)
            is NoteEvent -> NoteCard(e)
            is MusicEvent -> Unit
        }
    }
}

// ---------- Музика ----------

@Composable
private fun MusicCard(e: MusicEvent, wave: Color) {
    e.art?.let { art ->
        Image(
            remember(art) { art.asImageBitmap() }, null,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
        )
        // Затемнення, щоб текст читався на будь-якій обкладинці.
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xB3000000), Color(0xD9000000)))
            )
        )
    }
    Column(
        Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            if (e.artist.isBlank()) e.title else "${e.title} • ${e.artist}",
            Modifier.fillMaxWidth(), color = Color.White, fontSize = 14.sp,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (e.durationMs > 0) SeekBar(e, wave)
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            e.actions.getOrNull(0)?.let { ExtraAction(it) }
            RoundButton(R.drawable.ic_prev, "Попередній трек") {
                MediaWatcher.current?.transportControls?.skipToPrevious()
            }
            RoundButton(
                if (e.playing) R.drawable.ic_pause else R.drawable.ic_play,
                if (e.playing) "Пауза" else "Грати",
            ) { MediaWatcher.togglePlay(e.playing) }
            RoundButton(R.drawable.ic_next, "Наступний трек") {
                MediaWatcher.current?.transportControls?.skipToNext()
            }
            e.actions.getOrNull(1)?.let { ExtraAction(it) }
        }
    }
}

@Composable
private fun RoundButton(id: Int, description: String, onClick: () -> Unit) = Box(
    Modifier.size(40.dp).clip(CircleShape).background(Color(0x26FFFFFF)).clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
) { Icon(id, Color.White, 22.dp, description) }

@Composable
private fun ExtraAction(a: MusicAction) = Box(
    Modifier.size(40.dp).clip(CircleShape).clickable {
        MediaWatcher.current?.transportControls?.sendCustomAction(a.id, a.extras)
    },
    contentAlignment = Alignment.Center,
) {
    Image(
        remember(a.icon) { a.icon.asImageBitmap() }, a.name, Modifier.size(22.dp),
        colorFilter = ColorFilter.tint(Color.White),
    )
}

@Composable
private fun SeekBar(e: MusicEvent, wave: Color) {
    val scope = rememberCoroutineScope()
    val event by rememberUpdatedState(e)
    // Поки тягнемо, і ще мить після цього показуємо вибране місце, а не старе з плеєра.
    var dragged by remember { mutableStateOf<Float?>(null) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(e) {
        now = SystemClock.elapsedRealtime()
        while (e.playing) {
            delay(500)
            now = SystemClock.elapsedRealtime()
        }
    }
    val fraction = dragged ?: (e.positionAt(now).toFloat() / e.durationMs).coerceIn(0f, 1f)

    fun commit() {
        dragged?.let { MediaWatcher.current?.transportControls?.seekTo((it * event.durationMs).toLong()) }
        scope.launch {
            delay(800)
            dragged = null
        }
    }

    Column {
        Box(
            Modifier.fillMaxWidth().height(24.dp).pointerInput(Unit) {
                detectTapGestures {
                    if (event.seekable) {
                        dragged = (it.x / size.width).coerceIn(0f, 1f)
                        commit()
                    }
                }
            }.pointerInput(Unit) {
                detectHorizontalDragGestures(onDragEnd = { commit() }, onDragCancel = { dragged = null }) { c, _ ->
                    c.consume()
                    if (event.seekable) dragged = (c.position.x / size.width).coerceIn(0f, 1f)
                }
            }
        ) {
            // Хвилі стоять на лінії над відтвореною частиною.
            Waves(wave, e.playing, Modifier.fillMaxWidth(fraction).height(14.dp))
            Canvas(Modifier.fillMaxSize()) {
                val y = 14.dp.toPx()
                val thick = 4.dp.toPx()
                val x = size.width * fraction
                val round = CornerRadius(thick / 2)
                drawRoundRect(Color(0x66FFFFFF), Offset(0f, y - thick / 2), Size(size.width, thick), round)
                drawRoundRect(wave, Offset(0f, y - thick / 2), Size(x, thick), round)
                val r = 7.dp.toPx()
                val center = Offset(x.coerceIn(r, size.width - r), y)
                drawCircle(Color.White, r, center)
                drawCircle(wave, r - 2.dp.toPx(), center)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Label(Format.clock((fraction * e.durationMs).toLong()), Muted, 11.sp)
            Spacer(Modifier.weight(1f))
            Label(Format.clock(e.durationMs), Muted, 11.sp)
        }
    }
}

// ---------- Інші події ----------

@Composable
private fun ChargingCard(e: ChargingEvent) = Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(R.drawable.ic_bolt, ChargeColor, 26.dp)
        Spacer(Modifier.width(10.dp))
        Column {
            Label("Заряджання: ${e.percent}%", Color.White, 15.sp)
            val left = when {
                e.percent >= 100 -> "Заряджено"
                e.remainingMs > 0 -> "До повного: ${Format.duration(e.remainingMs)}"
                else -> "Час до повного ще невідомий"
            }
            Label(left, Muted, 13.sp)
        }
    }
    Spacer(Modifier.height(10.dp))
    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color(0xFF444444))) {
        Box(Modifier.fillMaxWidth(e.percent.coerceIn(0, 100) / 100f).fillMaxHeight().background(ChargeColor))
    }
}

@Composable
private fun TimerCard(e: TimerEvent) = Column {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(if (e.paused) "Таймер на паузі" else "Таймер", Color.White, 15.sp)
        Spacer(Modifier.weight(1f))
        Label(timerText(e), if (e.paused) Muted else TimerColor, 30.sp)
    }
    if (e.actions.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { e.actions.forEach { TimerButton(it) } }
    }
}

@Composable
private fun RowScope.TimerButton(a: TimerAction) {
    val context = LocalContext.current
    Box(
        Modifier.weight(1f).height(40.dp).clip(CircleShape).background(Color(0xFF2C2C2C))
            .clickable { Opener.send(context, a.intent) },
        contentAlignment = Alignment.Center,
    ) { Label(a.title, Color.White, 14.sp) }
}

@Composable
private fun NoteCard(e: NoteEvent) = Row(Modifier.fillMaxWidth()) {
    AppIcon(e.icon, 36.dp)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
        Label(e.sender, Color.White, 15.sp)
        Text(
            e.text, color = Muted, fontSize = 13.sp, lineHeight = 18.sp,
            maxLines = Geometry.NOTE_LINES, overflow = TextOverflow.Ellipsis,
        )
    }
}
