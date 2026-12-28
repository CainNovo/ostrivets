package ua.cainnovo.ostrivets

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Камера в пікселях екрана: центр і діаметр. */
data class Camera(val cx: Int, val cy: Int, val diameter: Int)

private val Muted = Color(0xFFB3B3B3)
private val MusicColor = Color(0xFFF0997B)
private val ChargeColor = Color(0xFF97C459)
private val TimerColor = Color(0xFFEF9F27)

private const val NOTE_WIDTH_DP = 236
private const val EXPANDED_MAX_DP = 380
private const val EXPANDED_MARGIN_DP = 20

private fun expandedHeightDp(e: Event) = when (e) {
    StatusEvent -> 0
    is MusicEvent -> 168
    is ChargingEvent -> 122
    is TimerEvent -> if (e.actions.isEmpty()) 104 else 148
    is NoteEvent -> 148
}

/** Розмір острівця в dp для поточного стану. */
private fun sizeDp(ui: Ui, s: Settings, screenDp: Float, rows: Int): Pair<Float, Float> {
    val e = ui.event
    return when {
        e == null -> 0f to 0f
        ui.expanded && e == StatusEvent -> {
            val n = rows.coerceAtLeast(1)
            minOf(screenDp - EXPANDED_MARGIN_DP, maxOf(Status.PANEL_WIDTH, s.widthDp).toFloat()) to
                (s.heightDp + 6 + n * PANEL_ROW + (n - 1) * PANEL_ROW_GAP + 14).toFloat()
        }
        ui.expanded -> minOf(screenDp - EXPANDED_MARGIN_DP, EXPANDED_MAX_DP.toFloat()) to
            expandedHeightDp(e).toFloat()
        e is NoteEvent -> maxOf(NOTE_WIDTH_DP, s.widthDp).toFloat() to s.heightDp.toFloat()
        else -> s.widthDp.toFloat() to s.heightDp.toFloat()
    }
}

private fun topPx(s: Settings, camera: Camera, density: Float) =
    (camera.cy - s.heightDp * density / 2 + s.offsetYDp * density).coerceAtLeast(0f)

/** Де острівець стоїть на екрані: за цим прямокутником служба ловить дотики. */
fun islandBounds(
    ui: Ui, s: Settings, camera: Camera, density: Float, screenPx: Int, rows: Int,
): Rect {
    val (w, h) = sizeDp(ui, s, screenPx / density, rows)
    val left = centerX(ui, s, camera, density, screenPx) - w * density / 2
    val top = topPx(s, camera, density)
    return Rect(
        left.roundToInt(), top.roundToInt(),
        (left + w * density).roundToInt(), (top + h * density).roundToInt(),
    )
}

private fun centerX(ui: Ui, s: Settings, camera: Camera, density: Float, screenPx: Int): Float =
    if (ui.expanded) screenPx / 2f else camera.cx + s.offsetXDp * density

@Composable
fun Island(camera: Camera) {
    val ui by Hub.ui.collectAsState()
    val s by Prefs.flow.collectAsState()
    val density = LocalDensity.current.density
    val context = LocalContext.current
    val view = LocalView.current
    val screenPx = context.resources.displayMetrics.widthPixels

    val event = ui.event
    val status by StatusWatcher.data.collectAsState()
    val rows = Status.panelRows(s, status)
    val (tw, th) = sizeDp(ui, s, screenPx / density, rows.size)
    val cameraDp = camera.diameter / density
    val bounce = spring<Dp>(dampingRatio = 0.72f, stiffness = 380f)
    val w by animateDpAsState(if (event == null) cameraDp.dp else tw.dp, bounce, label = "width")
    val h by animateDpAsState(if (event == null) cameraDp.dp else th.dp, bounce, label = "height")
    val centeredTop = topPx(s, camera, density)
    val top by animateDpAsState(
        (if (event == null) (camera.cy - camera.diameter / 2f) else centeredTop).div(density).dp,
        bounce, label = "top",
    )
    val cx by animateDpAsState(
        (if (event == null) camera.cx.toFloat() else centerX(ui, s, camera, density, screenPx))
            .div(density).dp,
        bounce, label = "center",
    )

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .offset {
                    IntOffset(((cx - w / 2).toPx()).roundToInt(), top.toPx().roundToInt().coerceAtLeast(0))
                }
                .size(w.coerceAtLeast(0.dp), h.coerceAtLeast(0.dp))
                .clip(RoundedCornerShape(minOf(h / 2, 32.dp).coerceAtLeast(0.dp)))
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onLongPress = {
                            Hub.ui.value.event?.let {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                Opener.open(context, it)
                            }
                        },
                        onTap = {
                            val now = Hub.ui.value
                            when {
                                !now.expanded -> Hub.expand()
                                now.event == StatusEvent -> Hub.collapse()
                                else -> now.event?.let { Opener.open(context, it) }
                            }
                        },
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
                            Hub.swipeUp()
                        }
                        if (!done && total > 10.dp.toPx() && Hub.ui.value.event == StatusEvent) {
                            done = true
                            Hub.collapse()
                            Hub.openShade?.invoke()
                        }
                    }
                },
        ) {
            if (event is MusicEvent) Waves(event.art, event.playing, Modifier.matchParentSize())
            if (event != null) {
                if (ui.expanded && event == StatusEvent) {
                    Box(Modifier.fillMaxWidth().height(s.heightDp.dp)) { Compact(event, cameraDp.dp, s) }
                    Box(Modifier.fillMaxWidth().padding(top = (s.heightDp + 6).dp)) { StatusPanel(rows, status) }
                } else if (ui.expanded) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(start = 18.dp, end = 18.dp, top = (s.heightDp + 6).dp, bottom = 12.dp)
                    ) { Expanded(event) }
                } else {
                    Compact(event, cameraDp.dp, s)
                    if (event is MusicEvent) PlayZone(Modifier.align(Alignment.CenterEnd), (w - cameraDp.dp) / 2)
                }
            }
        }
    }
}

// ---------- Компактний вигляд ----------

@Composable
private fun PlayIcon(playing: Boolean, size: Dp) = Icon(
    if (playing) R.drawable.ic_pause else R.drawable.ic_play, Color.White, size,
    if (playing) "Пауза" else "Грати",
)

/** Увесь правий край музичного острівця: дотик керує паузою, утримання відкриває плеєр. */
@Composable
private fun PlayZone(modifier: Modifier, width: Dp) {
    val context = LocalContext.current
    val view = LocalView.current
    Box(
        modifier
            .fillMaxHeight()
            .width(width.coerceAtLeast(0.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = {
                        Hub.ui.value.event?.let {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            Opener.open(context, it)
                        }
                    },
                    onTap = {
                        (Hub.ui.value.event as? MusicEvent)?.let { MediaWatcher.togglePlay(it.playing) }
                    },
                )
            }
    )
}

@Composable
private fun Compact(e: Event, camera: Dp, s: Settings) {
    Row(Modifier.fillMaxSize().padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            when (e) {
                StatusEvent -> StatusSide(s.left)
                is MusicEvent -> Art(e.art, 20.dp, 5.dp)
                is ChargingEvent -> Icon(R.drawable.ic_bolt, ChargeColor, 18.dp)
                is TimerEvent -> Icon(R.drawable.ic_timer, if (e.paused) Muted else TimerColor, 18.dp)
                is NoteEvent -> AppIcon(e.icon, 20.dp)
            }
        }
        Spacer(Modifier.width(camera + 6.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            when (e) {
                StatusEvent -> StatusSide(s.right)
                is MusicEvent -> PlayIcon(e.playing, 20.dp)
                is ChargingEvent -> Label("${e.percent}%", ChargeColor)
                is TimerEvent -> Label(timerText(e), if (e.paused) Muted else TimerColor)
                is NoteEvent -> Label(e.sender, Color.White)
            }
        }
    }
}

@Composable
private fun timerText(e: TimerEvent): String {
    val end = e.endAt ?: return e.text.orEmpty()
    var left by remember(end) { mutableLongStateOf(end - System.currentTimeMillis()) }
    LaunchedEffect(end) {
        while (left > 0) {
            delay((left % 1000).coerceAtLeast(20))
            left = end - System.currentTimeMillis()
        }
    }
    return Format.countdown(left)
}

// ---------- Розгорнутий вигляд ----------

@Composable
private fun Expanded(e: Event) = when (e) {
    StatusEvent -> Unit
    is MusicEvent -> ExpandedMusic(e)
    is ChargingEvent -> ExpandedCharging(e)
    is TimerEvent -> ExpandedTimer(e)
    is NoteEvent -> ExpandedNote(e)
}

@Composable
private fun ExpandedMusic(e: MusicEvent) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art(e.art, 52.dp, 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Label(e.title, Color.White, 15.sp)
                if (e.artist.isNotBlank()) Label(e.artist, Muted, 13.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Control(R.drawable.ic_prev, "Попередній трек") {
                MediaWatcher.current?.transportControls?.skipToPrevious()
            }
            Spacer(Modifier.width(20.dp))
            Control(if (e.playing) R.drawable.ic_pause else R.drawable.ic_play, if (e.playing) "Пауза" else "Грати") {
                MediaWatcher.togglePlay(e.playing)
            }
            Spacer(Modifier.width(20.dp))
            Control(R.drawable.ic_next, "Наступний трек") {
                MediaWatcher.current?.transportControls?.skipToNext()
            }
        }
    }
}

@Composable
private fun ExpandedCharging(e: ChargingEvent) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(R.drawable.ic_bolt, ChargeColor, 24.dp)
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
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color(0xFF444444))) {
            Box(Modifier.fillMaxWidth(e.percent.coerceIn(0, 100) / 100f).fillMaxHeight().background(ChargeColor))
        }
    }
}

@Composable
private fun ExpandedTimer(e: TimerEvent) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(if (e.paused) "Таймер на паузі" else "Таймер", Color.White, 15.sp)
            Spacer(Modifier.weight(1f))
            Label(timerText(e), if (e.paused) Muted else TimerColor, 32.sp)
        }
        if (e.actions.isNotEmpty()) {
            val context = LocalContext.current
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                e.actions.forEach { a ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2C2C2C))
                            .clickable { Opener.send(context, a.intent) },
                        contentAlignment = Alignment.Center,
                    ) { Label(a.title, Color.White, 14.sp) }
                }
            }
        }
    }
}

@Composable
private fun ExpandedNote(e: NoteEvent) {
    Row(Modifier.fillMaxSize()) {
        AppIcon(e.icon, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Label(e.sender, Color.White, 15.sp)
            Text(
                e.text, color = Muted, fontSize = 13.sp, lineHeight = 17.sp,
                maxLines = 4, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------- Дрібні елементи ----------

@Composable
private fun Label(text: String, color: Color, size: TextUnit = 13.sp) = Text(
    text, color = color, fontSize = size, fontWeight = FontWeight.Medium,
    maxLines = 1, overflow = TextOverflow.Ellipsis,
)

@Composable
private fun Icon(@DrawableRes id: Int, tint: Color, size: Dp, description: String? = null) = Image(
    painterResource(id), description, Modifier.size(size), colorFilter = ColorFilter.tint(tint),
)

@Composable
private fun Control(@DrawableRes id: Int, description: String, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
) { Icon(id, Color.White, 30.dp, description) }

@Composable
private fun Art(art: Bitmap?, size: Dp, radius: Dp) {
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
private fun AppIcon(icon: Bitmap?, size: Dp) {
    if (icon != null) Image(remember(icon) { icon.asImageBitmap() }, null, Modifier.size(size))
    else Box(Modifier.size(size).background(Color(0xFF85B7EB), CircleShape))
}
