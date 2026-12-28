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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
    if (e is NotesEvent) return NotesPager(e)
    Box(Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 6.dp)) {
        when (e) {
            is AmbientEvent -> AmbientCard(e.data)
            StatusEvent -> StatusPanel(rows, status)
            is ChargingEvent -> ChargingCard(e)
            is TimerEvent -> TimerCard(e)
            is NoteEvent -> NoteCard(e)
            is MusicEvent, is NotesEvent -> Unit
        }
    }
}

// ---------- Музика ----------

@Composable
private fun MusicCard(e: MusicEvent, wave: Color) {
    Column(
        Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 12.dp),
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

// Значок і значення таймера та заряджання лишаються вгорі, з боків камери.

@Composable
private fun ChargingCard(e: ChargingEvent) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val left = when {
        e.percent >= 100 -> "Заряджено"
        e.remainingMs > 0 -> "До повного: ${Format.duration(e.remainingMs)}"
        else -> "Час до повного ще невідомий"
    }
    Label(left, Muted, 13.sp)
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color(0xFF444444))) {
        Box(Modifier.fillMaxWidth(e.percent.coerceIn(0, 100) / 100f).fillMaxHeight().background(ChargeColor))
    }
}

@Composable
private fun TimerCard(e: TimerEvent) {
    if (e.actions.isEmpty()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Label(if (e.paused) "Таймер на паузі" else "Таймер", Muted, 13.sp)
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            e.actions.forEach { TimerButton(it) }
        }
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

// ---------- Сповіщення зі шторки ----------

/** Рядок біля камери: коли прийшло і яке за рахунком. */
@Composable
fun NotesHeader(e: NotesEvent) {
    if (e.notes.isEmpty()) return
    Row(Modifier.fillMaxSize().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(Format.ago(System.currentTimeMillis() - e.current.time), Muted, 12.sp)
        Spacer(Modifier.weight(1f))
        if (e.notes.size > 1) Label("${e.index + 1} з ${e.notes.size}", Muted, 12.sp)
    }
}

@Composable
private fun NotesPager(e: NotesEvent) {
    val notes by rememberUpdatedState(e.notes)
    val pager = rememberPagerState(initialPage = e.index) { notes.size }
    LaunchedEffect(pager) {
        snapshotFlow { notes.getOrNull(pager.currentPage)?.key }.collect { it?.let(Hub::viewNote) }
    }
    Column(Modifier.fillMaxSize()) {
        HorizontalPager(
            pager, Modifier.fillMaxWidth().weight(1f),
            key = { notes.getOrNull(it)?.key ?: it },
        ) { page ->
            notes.getOrNull(page)?.let { note ->
                Column(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
                    Box(Modifier.weight(1f).padding(top = 4.dp)) { NoteCard(note) }
                    NoteActions(note)
                }
            }
        }
        if (e.notes.size > 1) Dots(e.notes.size, pager.currentPage)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun NoteActions(e: NoteEvent) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().height(38.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        e.actions.forEach { a ->
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(Color(0xFF2C2C2C))
                    .clickable { Opener.act(context, e, a) }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) { Label(a.title, Color.White, 12.sp) }
        }
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(Color(0xFF2C2C2C))
                .clickable { NotifService.dismiss(e.key) },
            contentAlignment = Alignment.Center,
        ) { Icon(R.drawable.ic_close, Color.White, 18.dp, "Очистити") }
    }
}

/** Щонайбільше сім крапок: довгий ряд усе одно не порахувати. */
@Composable
private fun Dots(count: Int, current: Int) {
    val shown = minOf(count, 7)
    val first = (current - shown / 2).coerceIn(0, count - shown)
    Row(
        Modifier.fillMaxWidth().height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Bottom,
    ) {
        repeat(shown) { i ->
            Box(
                Modifier.size(5.dp).background(
                    if (first + i == current) Color.White else Color(0xFF5E5E5E), CircleShape,
                )
            )
        }
    }
}

// ---------- Погода й тривога ----------

@Composable
private fun AmbientCard(a: Ambient) = Column {
    val context = LocalContext.current
    a.weather?.let { w ->
        AmbientRow({ Opener.openWidget(context, WidgetKind.WEATHER) }, { WeatherIcon(w, 40.dp) }) {
            Label(w.temp ?: "Погоду не прочитано", Color.White, 17.sp)
            if (w.details.isNotEmpty()) Label(w.details.joinToString(" · "), Muted, 12.sp)
        }
    }
    a.alert?.let { x ->
        AmbientRow({ Opener.openWidget(context, WidgetKind.ALERT) }, { AlertSign(x.state, 40.dp, big = true) }) {
            Label(if (x.place.isBlank()) x.title else "${x.title} · ${x.place}", Color.White, 14.sp)
            if (x.details.isNotBlank()) {
                Text(
                    x.details, color = Muted, fontSize = 12.sp, lineHeight = 15.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AmbientRow(
    onClick: () -> Unit, icon: @Composable () -> Unit, text: @Composable () -> Unit,
) = Row(
    Modifier.fillMaxWidth().height((Geometry.AMBIENT_ROW * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp)
        .clickable(onClick = onClick),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { icon() }
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) { text() }
}
