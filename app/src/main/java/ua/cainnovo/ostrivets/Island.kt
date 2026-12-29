package ua.cainnovo.ostrivets

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

val Muted = Color(0xFFB3B3B3)
val MusicColor = Color(0xFFF0997B)
val ChargeColor = Color(0xFF97C459)
val TimerColor = Color(0xFFEF9F27)
val MeetingColor = Color(0xFF5DCAA5)

private const val MORPH_MS = 320

/** Легка вібрація на жест, якщо її не вимкнено. */
fun View.feel(kind: Int = HapticFeedbackConstants.CONTEXT_CLICK) {
    if (Prefs.now.haptics) performHapticFeedback(kind)
}

@Composable
fun Island(camera: Camera) {
    val ui by Hub.ui.collectAsState()
    val s by Prefs.flow.collectAsState()
    val status by StatusWatcher.data.collectAsState()
    val around by Widgets.state.collectAsState()
    val density = LocalDensity.current
    val screenPx = LocalContext.current.resources.displayMetrics.widthPixels
    val measure = remember(density) { PaintMeasure(density.density, density.fontScale) }
    fun geometryFor(x: Ui) =
        geometryOf(x, s, camera, density.density, density.fontScale, screenPx, status, measure, around)
    val geometry = geometryFor(ui)
    val rows = Status.panelRows(s, status)
    val event = ui.event
    val wave = waveColorOf((event as? MusicEvent)?.art)

    // Вміст останньої події лишається, поки острівець згортається.
    val last = remember { arrayOfNulls<Event>(1) }
    if (ui.expanded && event != null) last[0] = event
    val shown = last[0]
    val p by animateFloatAsState(
        if (ui.expanded && event != null) 1f else 0f,
        tween(MORPH_MS, easing = CubicBezierEasing(0.2f, 0.85f, 0.2f, 1f)), label = "morph",
    )

    // Компактна форма: пружинить, коли змінюється подія.
    val peeking = ui.peek && event is NoteEvent
    val target = when {
        event == null -> geometry.hidden()
        ui.peek && event is NoteEvent -> geometry.peek(event)
        else -> geometry.pill(event)
    }
    val bounce = spring<Dp>(dampingRatio = 0.72f, stiffness = 380f)
    val pillW by animateDpAsState(target.width.dp, bounce, label = "width")
    val pillH by animateDpAsState(target.height.dp, bounce, label = "height")
    val pillTop by animateDpAsState(target.top.dp, bounce, label = "top")
    val pillCenter by animateDpAsState((target.left + target.width / 2).dp, bounce, label = "center")

    // Коротке розширення на нове сповіщення рухається разом із краями острівця.
    val k by animateFloatAsState(
        if (peeking) 1f else 0f, spring(dampingRatio = 0.72f, stiffness = 380f), label = "peek",
    )
    val clock = peekClock(ui.burst, ui.peek)
    val lastNote = remember { arrayOfNulls<NoteEvent>(1) }
    if (ui.peek && event is NoteEvent) lastNote[0] = event

    // Розгорнута форма. Верхній край той самий, тому острівець росте вниз і в боки.
    val full = geometry.card(shown ?: StatusEvent, rows.size)
    val fullH by animateDpAsState(full.height.dp, tween(200), label = "fullHeight")

    val w = lerp(pillW, full.width.dp, p).coerceAtLeast(0.dp)
    val h = lerp(pillH, fullH, p).coerceAtLeast(0.dp)
    val center = lerp(pillCenter, (full.left + full.width / 2).dp, p)
    val context = LocalContext.current
    val strip = s.heightDp.dp
    val stripPx = with(density) { strip.toPx() }
    val cameraDp = (camera.diameter / density.density).dp
    val view = LocalView.current
    // Під пальцем острівець трохи стискається.
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(
        if (!pressed) 1f else if (ui.expanded) 0.985f else 0.94f,
        spring(dampingRatio = 0.5f, stiffness = 600f), label = "press",
    )

    Box(Modifier.fillMaxSize()) {
        Bubble(ui.second.takeIf { !ui.expanded && event != null && !peeking }, geometry.bubble(target))
        Box(
            Modifier
                .offset(center - w / 2, pillTop.coerceAtLeast(0.dp))
                .size(w, h)
                .graphicsLayer {
                    scaleX = press
                    scaleY = press
                    transformOrigin = TransformOrigin(0.5f, 0.5f * (1 - p))
                }
                .clip(RoundedCornerShape(minOf(h / 2, 30.dp)))
                .background(Color.Black)
                .islandGestures(
                    onPress = { pressed = it },
                    onTap = { y ->
                        val now = Hub.ui.value
                        view.feel()
                        when {
                            !now.expanded -> Hub.expand()
                            now.event == StatusEvent || now.event is AmbientEvent || y <= stripPx -> Hub.collapse()
                            else -> now.event?.let { Opener.open(context, it) }
                        }
                    },
                    onSwipeUp = {
                        if (Hub.ui.value.expanded) view.feel()
                        Hub.swipeUp()
                    },
                    onSwipeDown = {
                        val now = Hub.ui.value
                        if (now.event == StatusEvent || now.event is AmbientEvent || now.event is NotesEvent && !now.expanded) {
                            Hub.collapse()
                            Hub.openShade?.invoke()
                        }
                    },
                ),
        ) {
            if (shown != null && p > 0.001f) Backdrop(shown, wave, Modifier.matchParentSize().alpha(p))
            if (event is MusicEvent) {
                Waves(wave, event.playing && p < 1f, Modifier.matchParentSize().alpha((1 - p * 2).coerceAtLeast(0f)))
            }
            val glow = lastNote[0]?.let { peekColor(it.color) }
            if (glow != null && s.peekSpill && p < 1f) {
                PeekSpill(clock, glow, (Geometry.EDGE + 10).dp, strip / 2, Modifier.matchParentSize().alpha(1 - p))
            }
            // Нова подія проступає, поки стара гасне. Оновлення тієї самої події не анімуються.
            AnimatedContent(
                ui,
                Modifier.align(Alignment.TopStart).wrapContentSize(Alignment.TopStart, unbounded = true),
                transitionSpec = {
                    (fadeIn(tween(200, 70)) + scaleIn(tween(260, 70), 0.9f)) togetherWith fadeOut(tween(110)) using null
                },
                contentAlignment = Alignment.TopStart,
                label = "content",
                contentKey = { it.event?.id },
            ) { x ->
                val e = x.event
                if (e != null) {
                    val g = geometryFor(x)
                    val compact = g.pill(e)
                    val pill = if (e is NoteEvent && k > 0.001f) {
                        val big = g.peek(e)
                        Box4(
                            compact.left + (big.left - compact.left) * k, compact.top,
                            compact.width + (big.width - compact.width) * k, compact.height,
                        )
                    } else compact
                    val alpha = if (e == StatusEvent) 1f else (1 - p * 2.5f).coerceAtLeast(0f)
                    // Вміст стоїть відносно камери й одразу має кінцеву ширину, щоб не перестрибував, поки острівець росте.
                    val left = lerp(pill.left.dp, full.left.dp, p) - (center - w / 2)
                    val (l0, r0) = g.sides(pill, Geometry.EDGE)
                    val (l1, r1) = g.sides(full, 22f)
                    val sides = l0 + (l1 - l0) * p to r0 + (r1 - r0) * p
                    Box(Modifier.offset(x = left).size(lerp(pill.width.dp, full.width.dp, p), strip).alpha(alpha)) {
                        val ends = g.stream(e)
                        if (ends != null && alpha > 0f) Stream(
                            1300, (Geometry.EDGE + ends.first).dp, (Geometry.EDGE + ends.second).dp, (s.heightDp * 0.14f).dp,
                            (e as? UploadEvent)?.pace ?: 3f, (e as? UploadEvent)?.flowing ?: true,
                            Modifier.matchParentSize(), reverse = (e as? UploadEvent)?.up == false, hole = g.holeIn(pill),
                        )
                        Compact(
                            e, cameraDp, s, lerp(Geometry.EDGE.dp, 22.dp, p), g.lines,
                            around.alert.takeIf { x.badge(s, around) }, g.badgeLeft(e), sides,
                            x.peek && e is NoteEvent && CompactSize.isOpen(e, s), if (x.peek) peekPop(clock.value) else 1f,
                        )
                    }
                }
            }
            if (event != null) {
                val button = event is MusicEvent || event is LiveEvent && event.kind == LiveKind.CALL && event.hangUp != null
                if (button && !ui.expanded) {
                    PlayZone(Modifier.align(Alignment.TopEnd), minOf((geometry.sides(target, 0f).second + Geometry.CAMERA_GAP / 2).dp, 48.dp), strip)
                }
            }
            lastNote[0]?.takeIf { k > 0.01f && p < 0.5f && CompactSize.isOpen(it, s) }?.let { note ->
                val big = geometry.peek(note)
                Box(
                    Modifier
                        .offset(x = big.left.dp - (center - w / 2), y = strip + 1.dp + 9.dp * (1 - k))
                        .wrapContentSize(Alignment.TopStart, unbounded = true)
                        .size(big.width.dp, (big.height - s.heightDp).dp)
                        .alpha((((k - 0.35f) / 0.65f) * (1 - p * 2)).coerceIn(0f, 1f))
                ) { PeekBody(note, s, Modifier) }
            }
            if (glow != null && !s.peekSpill && p < 1f) {
                PeekOutline(clock, glow, 30.dp, Modifier.matchParentSize().alpha(1 - p))
            }
            if (shown is NotesEvent && p > 0.001f) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .wrapContentSize(Alignment.TopCenter, unbounded = true)
                        .size(full.width.dp, strip)
                        .alpha(((p - 0.4f) / 0.6f).coerceIn(0f, 1f))
                ) { NotesHeader(shown) }
            }
            if (shown != null && p > 0.001f) {
                Box(
                    Modifier
                        .offset(y = strip)
                        .wrapContentSize(Alignment.TopCenter, unbounded = true)
                        .size(full.width.dp, (fullH - strip).coerceAtLeast(0.dp))
                        .alpha(((p - 0.4f) / 0.6f).coerceIn(0f, 1f))
                ) { CardContent(shown, rows, status, wave) }
            }
        }
    }
}

/** Затемнена обкладинка: фон розгорнутої музики. */
@Composable
fun Cover(art: Bitmap?, modifier: Modifier) {
    if (art == null) return
    Box(modifier) {
        Image(
            remember(art) { art.asImageBitmap() }, null,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xB3000000), Color(0xD9000000)))
            )
        )
    }
}

/** Друга подія. Дотик ставить її головною, змахування вгору прибирає, утримання відкриває застосунок. */
@Composable
private fun Bubble(e: Event?, at: Box4) {
    val last = remember { arrayOfNulls<Event>(1) }
    if (e != null) last[0] = e
    val shown = last[0] ?: return
    val p by animateFloatAsState(
        if (e == null) 0f else 1f, spring(dampingRatio = 0.7f, stiffness = 400f), label = "bubble",
    )
    val left by animateDpAsState(at.left.dp, spring(dampingRatio = 0.72f, stiffness = 380f), label = "bubbleLeft")
    if (p < 0.01f) return
    val context = LocalContext.current
    val view = LocalView.current
    val size = at.height.dp
    Box(
        Modifier
            // Кружечок ніби відділяється від острівця.
            .offset(left - size * (1 - p), at.top.dp)
            .size(size)
            .scale(p.coerceIn(0f, 1.1f))
            .clip(CircleShape)
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = {
                        Hub.ui.value.second?.let {
                            view.feel(HapticFeedbackConstants.LONG_PRESS)
                            Opener.open(context, it)
                        }
                    },
                    onTap = { Hub.swap() },
                )
            }
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { if (total < -6.dp.toPx()) Hub.dismissSecond() },
                ) { change, dy ->
                    change.consume()
                    total += dy
                }
            },
        contentAlignment = Alignment.Center,
    ) { BubbleContent(shown, size) }
}

/** Утримання всюди відкриває застосунок. */
@Composable
private fun Modifier.islandGestures(
    onPress: (Boolean) -> Unit, onTap: (y: Float) -> Unit, onSwipeUp: () -> Unit, onSwipeDown: () -> Unit = {},
): Modifier {
    val openApp = rememberOpenApp()
    val tap by rememberUpdatedState(onTap)
    return this
        .pointerInput(Unit) { 
            detectTapGestures(
                onPress = {
                    onPress(true)
                    tryAwaitRelease()
                    onPress(false)
                },
                onLongPress = { openApp() },
                onTap = { tap(it.y) },
            )
        }
        .pointerInput(Unit) {
            var total = 0f
            var done = false
            detectVerticalDragGestures(onDragStart = { total = 0f; done = false }) { change, dy ->
                change.consume()
                total += dy
                if (!done && total < -6.dp.toPx()) {
                    done = true
                    onSwipeUp()
                } else if (!done && total > 10.dp.toPx()) {
                    done = true
                    onSwipeDown()
                }
            }
        }
}

@Composable
private fun rememberOpenApp(): () -> Unit {
    val context = LocalContext.current
    val view = LocalView.current
    return remember(context, view) {
        {
            Hub.ui.value.event?.let {
                view.feel(HapticFeedbackConstants.LONG_PRESS)
                Opener.open(context, it)
            }
        }
    }
}

@Composable
private fun Compact(e: Event, camera: Dp, s: Settings, padding: Dp, lines: Int, alert: Alert?, badgeLeft: Boolean, sides: Pair<Float, Float>, peek: Boolean = false, pop: Float = 1f) {
    if (e is NotesEvent && e.notes.size == 1) return Compact(e.current, camera, s, padding, lines, alert, badgeLeft, sides)
    val badge = alert?.takeIf { it.active }
    Row(Modifier.fillMaxSize().padding(horizontal = padding), verticalAlignment = Alignment.CenterVertically) {
        Half(Alignment.Start, sides.first) {
            if (badge != null && badgeLeft) AlertSign(badge.state, CompactSize.BADGE.dp)
            when (e) {
                is AmbientEvent -> e.data.weather?.let { w ->
                    WeatherIcon(w, 20.dp)
                    Label(w.temp ?: "—", Color.White)
                }
                StatusEvent -> StatusSide(s.left)
                is MusicEvent -> {
                    Art(e.art, 20.dp, 5.dp)
                    Lines(e.title, Color.White, lines)
                }
                is UploadEvent -> Icon(R.drawable.ic_phone, Color.White, 18.dp, if (e.up) "Надсилання" else "Завантаження")
                is MeetingEvent -> {
                    Icon(R.drawable.ic_calendar, MeetingColor, 18.dp)
                    Lines(CompactSize.meetingName(e, s), Color.White, lines)
                }
                is BriefEvent -> {
                    if (e.alert != null) AlertSign(e.alert, 20.dp) else Icon(e.icon, Color(e.color), 18.dp)
                    e.name?.let { Lines(it, Color.White, lines) }
                }
                is ChargingEvent -> {
                    Icon(R.drawable.ic_bolt, ChargeColor, 18.dp)
                    if (e.remainingMs > 0) Lines(Format.duration(e.remainingMs), Muted, lines)
                }
                is LiveEvent -> {
                    LiveSign(e, 20.dp)
                    val since = e.startedAt
                    when (e.kind) {
                        LiveKind.INCOMING -> Lines(e.title, Color.White, lines)
                        LiveKind.CALL -> if (since == null) Lines(e.title, Color.White, lines) else Label(elapsed(since), ChargeColor)
                        LiveKind.NAV -> e.distance?.let { Label(it, Color.White) }
                        else -> Unit
                    }
                }
                is NotesEvent -> Icon(R.drawable.ic_bell, Color.White, 18.dp, "Сповіщення")
                is TimerEvent -> Icon(R.drawable.ic_timer, if (e.paused) Muted else TimerColor, 18.dp)
                is NoteEvent -> {
                    Box(Modifier.scale(pop)) { AppIcon(e.icon, 20.dp) }
                    if (CompactSize.notePreview(e, s) != null || CompactSize.notePicture(e, s) != null) {
                        Lines(e.sender, Color.White, lines)
                    }
                }
            }
        }
        Spacer(Modifier.width(camera + Geometry.CAMERA_GAP.dp))
        Half(Alignment.End, sides.second) {
            if (badge != null && !badgeLeft) AlertSign(badge.state, CompactSize.BADGE.dp)
            when (e) {
                is AmbientEvent -> e.data.alert?.let { a ->
                    a.since?.let { Label(it, Color.White, 12.sp) }
                    AlertSign(a.state, 20.dp)
                }
                StatusEvent -> StatusSide(s.right)
                is MusicEvent -> {
                    if (e.artist.isNotBlank()) Lines(e.artist, Muted, lines, TextAlign.End)
                    PlayIcon(e.playing, 20.dp)
                }
                is UploadEvent -> CloudSign(e.percent, 20.dp, 6.8.dp)
                is MeetingEvent -> meetingLeft(e).let { Label(it, if (it == "зараз") MeetingColor else Color.White) }
                is BriefEvent -> Label(e.short, if (e.kind == BriefKind.LOW_BATTERY || e.alert != null) Color(e.color) else Color.White)
                is ChargingEvent -> Label("${e.percent}%", ChargeColor)
                is LiveEvent -> when (e.kind) {
                    LiveKind.INCOMING -> Label("дзвонить", ChargeColor, 12.sp)
                    LiveKind.CALL -> if (e.hangUp != null) Icon(R.drawable.ic_call_end, EndColor, 20.dp, "Завершити")
                    LiveKind.NAV -> Lines(e.street, Muted, lines, TextAlign.End)
                    LiveKind.PROGRESS -> Label(e.percent.orEmpty(), Color.White)
                    LiveKind.DONE -> Label("Готово", ChargeColor)
                    LiveKind.OTHER -> Lines(e.chip ?: e.title.ifBlank { e.text }, Color.White, lines, TextAlign.End)
                }
                is NotesEvent -> Label("${e.notes.size}", Color.White)
                is TimerEvent -> Label(timerText(e), if (e.paused) Muted else TimerColor)
                is NoteEvent -> Crossfade(peek, animationSpec = tween(180), label = "right") { big ->
                    Row(
                        Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp, Alignment.End), Alignment.CenterVertically,
                    ) {
                        if (big) Label("щойно", Muted, 12.sp) else NoteSide(e, s, lines)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Half(side: Alignment.Horizontal, space: Float, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.weight(space),
    horizontalArrangement = Arrangement.spacedBy(6.dp, side),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

/** Дрібний текст в один або два рядки. */
@Composable
private fun RowScope.Lines(text: String, color: Color, lines: Int, align: TextAlign = TextAlign.Start) = Text(
    text, Modifier.weight(1f, fill = false), color = color, textAlign = align,
    fontSize = CompactSize.TEXT.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium,
    maxLines = lines, overflow = TextOverflow.Ellipsis,
)

/** Правий край музичного острівця: дотик керує паузою, утримання відкриває плеєр. */
@Composable
private fun PlayZone(modifier: Modifier, width: Dp, height: Dp) {
    val context = LocalContext.current
    val openApp = rememberOpenApp()
    Box(
        modifier
            .height(height)
            .width(width.coerceAtLeast(0.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { openApp() },
                    onTap = {
                        when (val e = Hub.ui.value.event) {
                            is MusicEvent -> MediaWatcher.togglePlay(e.playing)
                            is LiveEvent -> e.hangUp?.let { Opener.send(context, it) }
                            else -> Unit
                        }
                    },
                )
            }
    )
}

// ---------- Спільні елементи ----------

/** Скільки лишилося, оновлюється щосекунди. null, якщо відомий лише текст. */
@Composable
fun timerLeft(e: TimerEvent): Long? {
    val end = e.endAt ?: return e.pausedMs
    var left by remember(end) { mutableLongStateOf(end - System.currentTimeMillis()) }
    LaunchedEffect(end) {
        while (left > 0) {
            delay((left % 1000).coerceAtLeast(20))
            left = end - System.currentTimeMillis()
        }
    }
    return left
}

/** «15 хв» або «зараз», змінюється щохвилини. */
@Composable
fun meetingLeft(e: MeetingEvent): String {
    var now by remember(e.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(e.id) {
        while (now < e.begin) {
            delay(((e.begin - now - 1) % 60_000 + 20).coerceAtMost(5_000))
            now = System.currentTimeMillis()
        }
    }
    return Meetings.left(e.begin, now)
}

@Composable
fun timerText(e: TimerEvent): String =
    timerLeft(e)?.let { Format.countdown(it) } ?: e.text.orEmpty()

@Composable
fun Label(text: String, color: Color, size: TextUnit = 13.sp, modifier: Modifier = Modifier) = Text(
    text, modifier, color = color, fontSize = size, fontWeight = FontWeight.Medium,
    maxLines = 1, overflow = TextOverflow.Ellipsis,
)

@Composable
fun Icon(@DrawableRes id: Int, tint: Color, size: Dp, description: String? = null) = Image(
    painterResource(id), description, Modifier.size(size), colorFilter = ColorFilter.tint(tint),
)

@Composable
fun PlayIcon(playing: Boolean, size: Dp) = Icon(
    if (playing) R.drawable.ic_pause else R.drawable.ic_play, Color.White, size,
    if (playing) "Пауза" else "Грати",
)

@Composable
fun Art(art: Bitmap?, size: Dp, radius: Dp) {
    if (art != null) {
        Image(
            remember(art) { art.asImageBitmap() }, null,
            Modifier.size(size).clip(RoundedCornerShape(radius)), contentScale = ContentScale.Crop,
        )
    } else {
        Icon(R.drawable.ic_music, MusicColor, size)
    }
}

@Composable
fun AppIcon(icon: Bitmap?, size: Dp) {
    if (icon != null) Image(remember(icon) { icon.asImageBitmap() }, null, Modifier.size(size))
    else Box(Modifier.size(size).background(Color(0xFF85B7EB), CircleShape))
}

/** Значок стану тривоги. [big]: контурна бомба для розгорнутого вигляду. */
@Composable
fun AlertSign(state: AlertState, size: Dp, big: Boolean = false) = Image(
    painterResource(
        when (state) {
            AlertState.RED -> if (big) R.drawable.ic_alert_red_big else R.drawable.ic_alert_red
            AlertState.YELLOW -> R.drawable.ic_alert_yellow
            AlertState.CLEAR -> R.drawable.ic_alert_clear
            AlertState.UNKNOWN -> R.drawable.ic_alert_unknown
        }
    ),
    when (state) {
        AlertState.RED, AlertState.YELLOW -> "Тривога"
        AlertState.CLEAR -> "Тривоги немає"
        AlertState.UNKNOWN -> "Стан тривоги невідомий"
    },
    Modifier.size(size),
)

@Composable
fun WeatherIcon(w: Weather, size: Dp) {
    w.icon?.let { icon ->
        Image(
            remember(icon) { icon.asImageBitmap() }, null, Modifier.size(size),
            contentScale = ContentScale.Fit,
        )
    }
}

/** Права половина звичайного сповіщення: початок тексту або мініатюра. */
@Composable
private fun RowScope.NoteSide(e: NoteEvent, s: Settings, lines: Int) {
    val text = CompactSize.noteText(e, s)
    val picture = CompactSize.notePicture(e, s)
    if (text != null) Lines(text, Muted, lines)
    else if (picture == null) Label(CompactSize.noteName(e, s), Color.White)
    picture?.let { p ->
        Image(
            remember(p) { p.bitmap.asImageBitmap() }, if (p.sticker) "Наліпка" else "Фото",
            Modifier.size(CompactSize.THUMB.dp, 22.dp).clip(RoundedCornerShape(if (p.sticker) 0.dp else 6.dp)),
            contentScale = if (p.sticker) ContentScale.Fit else ContentScale.Crop,
        )
    }
}
