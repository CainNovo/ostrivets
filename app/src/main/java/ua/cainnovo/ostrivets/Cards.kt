package ua.cainnovo.ostrivets

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.util.Date

/** Напівпрозорі кнопки: крізь них видно колір вікна. */
private val Glass = Color(0x29FFFFFF)
private val Soft = Color(0xBFFFFFFF)

@Composable
fun CardContent(e: Event, rows: List<List<Status>>, status: StatusData, wave: Color) {
    if (e is MusicEvent) return MusicCard(e, wave)
    if (e is NotesEvent) return NotesPager(e)
    Box(Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 6.dp)) {
        when (e) {
            is AmbientEvent -> AmbientCard(e.data)
            StatusEvent -> StatusPanel(rows, status)
            is LiveEvent -> LiveCard(e)
            is UploadEvent -> UploadCard(e)
            is ChargingEvent -> ChargingCard(e)
            is BriefEvent -> BriefCard(e)
            is MeetingEvent -> MeetingCard(e)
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

@Composable
private fun ChargingCard(e: ChargingEvent) = Row(
    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text("${e.percent}%", color = Color.White, fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium)
        Label(
            when {
                e.percent >= 100 -> "Заряджено"
                e.remainingMs > 0 -> "До повного: ${Format.duration(e.remainingMs)}"
                else -> "Час до повного ще невідомий"
            },
            Soft, 13.sp,
        )
    }
    Icon(R.drawable.ic_bolt, Color.White, 44.dp)
}

@Composable
private fun UploadCard(e: UploadEvent) = Column {
    val text = LocalDensity.current.fontScale.coerceAtLeast(1f)
    // Цифри доростають плавно, а не стрибають щосекунди.
    val bytes by animateFloatAsState(e.bytes.toFloat(), tween(900, easing = LinearEasing), label = "bytes")
    val speed by animateFloatAsState(e.speed.toFloat(), tween(900, easing = LinearEasing), label = "speed")
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().height((78 * text).dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.widthIn(max = 104.dp)) {
            Label(e.app, Soft, 12.sp)
            Label(if (e.preparing) "Готується" else if (e.up) "Надіслано" else "Отримано", Color.White, 15.sp)
        }
        Stream(2400, 6.dp, 6.dp, 15.dp, e.pace, e.flowing, Modifier.weight(1f).fillMaxHeight(), reverse = !e.up)
        CloudSign(e.percent, 48.dp, 13.dp)
    }
    Box(Modifier.fillMaxWidth().height((22 * text).dp), contentAlignment = Alignment.TopStart) {
        Label(
            if (e.bytes > 0) "${Format.size(bytes.toLong())} · ${Format.speed(speed.toLong())}"
            else e.note?.text.orEmpty().takeIf { it != e.app }.orEmpty(),
            Soft, 13.sp,
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val actions = e.note?.actions.orEmpty().take(2)
        actions.forEach { a -> GlassButton(a.title) { Opener.send(context, a.intent) } }
        GlassButton("Приховати") { Hub.dismissUpload(e) }
    }
}

@Composable
private fun MeetingCard(e: MeetingEvent) = Column {
    val context = LocalContext.current
    val text = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val format = DateFormat.getTimeFormat(context)
    val left = meetingLeft(e)
    val rows = 58 + if (e.place.isEmpty()) 0 else 18
    Column(Modifier.fillMaxWidth().height((rows * text).dp), verticalArrangement = Arrangement.Center) {
        Label(e.title, Color.White, 20.sp)
        val time = "${format.format(Date(e.begin))}–${format.format(Date(e.end))}"
        Label("$time · " + if (left == "зараз") "почалася" else "через $left", Soft, 13.sp)
        if (e.place.isNotEmpty()) Label(e.place.replace('\n', ' '), Soft, 13.sp)
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        e.link?.let { link -> GlassButton("Приєднатися") { Opener.join(context, link) } }
        GlassButton("Приховати") { Hub.dismissMeeting(e) }
    }
}

@Composable
private fun RowScope.GlassButton(title: String, onClick: () -> Unit) = Box(
    Modifier.weight(1f).height(40.dp).clip(CircleShape).background(Glass).clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
) { Label(title, Color.White, 14.sp) }

@Composable
private fun BriefCard(e: BriefEvent) = Column {
    val text = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(Modifier.fillMaxWidth().height((58 * text).dp), verticalAlignment = Alignment.CenterVertically) {
        if (e.alert != null) AlertSign(e.alert, 40.dp, big = true) else Icon(e.icon, Color.White, 36.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Label(e.title, Color.White, 20.sp)
            Label(e.detail, Soft, 13.sp)
        }
    }
    if (e.kind == BriefKind.LOW_BATTERY) {
        val context = LocalContext.current
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().height(40.dp).clip(CircleShape).background(Glass)
                .clickable { Opener.powerSaving(context) },
            contentAlignment = Alignment.Center,
        ) { Label("Енергозбереження", Color.White, 14.sp) }
    }
}

@Composable
private fun TimerCard(e: TimerEvent) = Column {
    val left = timerLeft(e)
    val color = if (e.paused) Muted else TimerColor
    Row(Modifier.fillMaxWidth().height(76.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(68.dp)) {
            val stroke = Stroke(6.dp.toPx(), cap = StrokeCap.Round)
            val inset = Offset(stroke.width / 2, stroke.width / 2)
            val box = Size(size.width - stroke.width, size.height - stroke.width)
            drawArc(Glass, 0f, 360f, false, inset, box, style = stroke)
            if (left != null && e.totalMs > 0) {
                val part = (left.toFloat() / e.totalMs).coerceIn(0f, 1f)
                drawArc(color, -90f, 360f * part, false, inset, box, style = stroke)
            }
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text(
                timerText(e), color = if (e.paused) Muted else Color(0xFFFAC775),
                fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            )
            val end = e.endAt
            Label(
                when {
                    e.paused -> "На паузі"
                    end != null -> "Закінчиться о " + DateFormat.getTimeFormat(LocalContext.current).format(Date(end))
                    else -> "Таймер"
                },
                Soft, 13.sp,
            )
        }
    }
    if (e.actions.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            e.actions.forEach { TimerButton(it) }
        }
    }
}

@Composable
private fun RowScope.TimerButton(a: TimerAction) {
    val context = LocalContext.current
    Box(
        Modifier.weight(1f).height(40.dp).clip(CircleShape).background(Glass)
            .clickable { Opener.send(context, a.intent) },
        contentAlignment = Alignment.Center,
    ) { Label(a.title, Color.White, 14.sp) }
}

@Composable
private fun NoteCard(e: NoteEvent) = Column {
    Row(Modifier.fillMaxWidth().weight(1f, fill = false)) {
        Box(Modifier.size(48.dp)) {
            val photo = e.photo
            if (photo == null) {
                AppIcon(e.icon, 44.dp)
            } else {
                Image(
                    remember(photo) { photo.asImageBitmap() }, null,
                    Modifier.size(44.dp).clip(CircleShape), contentScale = ContentScale.Crop,
                )
                Box(Modifier.align(Alignment.BottomEnd)) { AppIcon(e.icon, 20.dp) }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Label(e.sender, Color.White, 15.sp)
            Text(
                e.text, color = Soft, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = Geometry.NOTE_LINES, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    e.picture?.let { p ->
        Spacer(Modifier.height(Geometry.IMAGE_GAP.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val h = Geometry.imageHeight(p.ratio, p.sticker, maxWidth.value)
            Image(
                remember(p) { p.bitmap.asImageBitmap() }, if (p.sticker) "Наліпка" else "Фото",
                Modifier.size(minOf(maxWidth, (h / p.ratio.coerceAtLeast(0.01f)).dp), h.dp)
                    .clip(RoundedCornerShape(if (p.sticker) 0.dp else 14.dp)),
                contentScale = if (p.sticker) ContentScale.Fit else ContentScale.Crop,
            )
        }
    }
}

// ---------- Сповіщення зі шторки ----------

/** Рядок біля камери: коли прийшло і яке за рахунком. */
@Composable
fun NotesHeader(e: NotesEvent) {
    if (e.notes.isEmpty()) return
    Row(Modifier.fillMaxSize().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(Format.ago(System.currentTimeMillis() - e.current.time), Soft, 12.sp)
        Spacer(Modifier.weight(1f))
        if (e.notes.size > 1) Label("${e.index + 1} з ${e.notes.size}", Soft, 12.sp)
    }
}

@Composable
private fun NotesPager(e: NotesEvent) {
    val notes by rememberUpdatedState(e.notes)
    val replying by Hub.reply.collectAsState()
    val pager = rememberPagerState(initialPage = e.index) { notes.size }
    LaunchedEffect(pager) {
        snapshotFlow { notes.getOrNull(pager.currentPage)?.key }.collect { it?.let(Hub::viewNote) }
    }
    Column(Modifier.fillMaxSize()) {
        HorizontalPager(
            pager, Modifier.fillMaxWidth().weight(1f), userScrollEnabled = replying == null,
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
    val replying by Hub.reply.collectAsState()
    val answer = e.actions.firstOrNull { it.reply }
    if (replying == e.key && answer != null) return ReplyField(e, answer)
    Row(
        Modifier.fillMaxWidth().height(38.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        e.actions.forEach { a ->
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(Glass)
                    .clickable { Opener.act(context, e, a) }.padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) { Label(a.title, Color.White, 12.sp) }
        }
        CircleButton(R.drawable.ic_close, "Очистити") { NotifService.dismiss(e.key) }
    }
}

@Composable
private fun CircleButton(id: Int, description: String, onClick: () -> Unit) = Box(
    Modifier.size(38.dp).clip(CircleShape).background(Glass).clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
) { Icon(id, Color.White, 18.dp, description) }

/** Відповідь прямо з острівця. Чернетка лишається, якщо поле закрити. */
@Composable
private fun ReplyField(e: NoteEvent, a: NoteAction) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focused = LocalWindowInfo.current.isWindowFocused
    val focus = remember { FocusRequester() }
    var text by remember(e.key) { mutableStateOf(Hub.drafts[e.key].orEmpty()) }
    var failed by remember(e.key) { mutableStateOf(false) }
    LaunchedEffect(focused) {
        if (focused) {
            focus.requestFocus()
            delay(80)
            keyboard?.show()
        }
    }
    fun send() {
        if (text.isNotBlank()) failed = !Opener.reply(context, e, a, text.trim())
    }
    Row(
        Modifier.fillMaxWidth().height(38.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleButton(R.drawable.ic_close, "Скасувати відповідь") { Hub.endReply() }
        BasicTextField(
            text,
            { text = it; failed = false; Hub.drafts[e.key] = it },
            Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(Glass)
                .padding(horizontal = 14.dp).focusRequester(focus),
            textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
            cursorBrush = SolidColor(Color.White),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(onSend = { send() }),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Label(a.title, Soft, 14.sp)
                    field()
                }
            },
        )
        CircleButton(R.drawable.ic_send, if (failed) "Не надіслано, спробувати ще" else "Надіслати") { send() }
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
    // Тривога завжди стоїть вище за погоду.
    if (a.alarm) a.alert?.let { AlarmRow(it) }
    a.weather?.let { WeatherRow(it) }
    if (!a.alarm) a.alert?.let { CalmRow(it) }
}

@Composable
private fun WeatherRow(w: Weather) {
    val context = LocalContext.current
    AmbientRow(Geometry.AMBIENT_ROW, { Opener.openWidget(context, WidgetKind.WEATHER) }) {
        Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) { WeatherIcon(w, 46.dp) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                w.temp ?: "—", color = Color.White, fontSize = 28.sp, lineHeight = 32.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
            )
            Label(w.details.joinToString(" · ").ifEmpty { "Погоду не прочитано" }, Soft, 12.sp)
        }
    }
}

@Composable
private fun CalmRow(x: Alert) {
    val context = LocalContext.current
    AmbientRow(Geometry.CALM_ROW, { Opener.openWidget(context, WidgetKind.ALERT) }) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Glass)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlertSign(x.state, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Label(if (x.place.isBlank()) x.title else "${x.place}: ${x.title.lowercase()}", Color.White, 14.sp)
                val more = x.details.lines().firstOrNull().orEmpty()
                if (more.isNotBlank()) Label(more, Soft, 12.sp)
            }
        }
    }
}

@Composable
private fun AlarmRow(x: Alert) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            now = LocalTime.now()
        }
    }
    AmbientRow(Geometry.ALARM_ROW, { Opener.openWidget(context, WidgetKind.ALERT) }) {
        AlertSign(x.state, 58.dp, big = true)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Label(x.title, Color.White, 17.sp)
            Label(listOf(x.place, x.threat).filter { it.isNotBlank() }.joinToString(" · "), Soft, 12.sp)
            val minutes = x.minutes(now.hour * 60 + now.minute)
            Label(
                if (minutes == null) "Триває" else "Триває ${Format.duration(minutes * 60_000L)}, з ${x.since}",
                Color.White, 14.sp,
            )
        }
    }
}

@Composable
private fun AmbientRow(height: Int, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().height((height * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp)
        .clickable(onClick = onClick),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)
