package ua.cainnovo.ostrivets

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

val Muted = Color(0xFFB3B3B3)
val MusicColor = Color(0xFFF0997B)
val ChargeColor = Color(0xFF97C459)
val TimerColor = Color(0xFFEF9F27)

private const val CARD_MS = 320

@Composable
fun Island(camera: Camera) {
    val ui by Hub.ui.collectAsState()
    val s by Prefs.flow.collectAsState()
    val status by StatusWatcher.data.collectAsState()
    val density = LocalDensity.current
    val screenPx = LocalContext.current.resources.displayMetrics.widthPixels
    val geometry = Geometry(s, camera, density.density, density.fontScale, screenPx)
    val rows = Status.panelRows(s, status)
    val event = ui.event
    val wave = waveColorOf((event as? MusicEvent)?.art)

    // Подія картки лишається, поки картка закривається.
    val last = remember { arrayOfNulls<Event>(1) }
    if (ui.expanded && event != null) last[0] = event
    val shown = last[0]
    val open = ui.expanded && event != null
    val progress by animateFloatAsState(
        if (open) 1f else 0f, tween(CARD_MS, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)),
        label = "card",
    )

    Box(Modifier.fillMaxSize()) {
        if (shown != null && progress > 0.001f) {
            Card(shown, geometry.pill(shown), geometry.card(shown, rows.size), progress, rows, status, wave)
        }
        Pill(event, if (event == null) geometry.hidden() else geometry.pill(event), camera, s, wave)
    }
}

/** Картка виростає з острівця: форма рухається одразу, вміст проявляється трохи згодом. */
@Composable
private fun Card(
    e: Event, from: Box4, to: Box4, p: Float,
    rows: List<List<Status>>, status: StatusData, wave: Color,
) {
    val context = LocalContext.current
    val height by animateDpAsState(to.height.dp, tween(200), label = "cardHeight")
    val w = lerp(from.width.dp, to.width.dp, p)
    val h = lerp(from.height.dp, height, p)
    Box(
        Modifier
            .offset(lerp(from.left.dp, to.left.dp, p), lerp(from.top.dp, to.top.dp, p))
            .size(w, h)
            .alpha((p * 1.6f).coerceAtMost(1f))
            .clip(RoundedCornerShape(minOf(h / 2, 30.dp)))
            .background(Color.Black)
            .islandGestures(
                onTap = {
                    val now = Hub.ui.value
                    if (now.event == StatusEvent) Hub.collapse()
                    else now.event?.let { Opener.open(context, it) }
                },
                onSwipeUp = { Hub.collapse() },
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            Modifier
                .requiredSize(to.width.dp, height)
                .alpha(((p - 0.4f) / 0.6f).coerceIn(0f, 1f))
        ) { CardContent(e, rows, status, wave) }
    }
}

@Composable
private fun Pill(event: Event?, target: Box4, camera: Camera, s: Settings, wave: Color) {
    val density = LocalDensity.current.density
    val bounce = spring<Dp>(dampingRatio = 0.72f, stiffness = 380f)
    val w by animateDpAsState(target.width.dp, bounce, label = "width")
    val h by animateDpAsState(target.height.dp, bounce, label = "height")
    val top by animateDpAsState(target.top.dp, bounce, label = "top")
    val cx by animateDpAsState((target.left + target.width / 2).dp, bounce, label = "center")
    val cameraDp = (camera.diameter / density).dp

    Box(
        Modifier
            .offset(cx - w / 2, top.coerceAtLeast(0.dp))
            .size(w.coerceAtLeast(0.dp), h.coerceAtLeast(0.dp))
            .clip(CircleShape)
            .background(Color.Black)
            .islandGestures(
                onTap = { if (Hub.ui.value.expanded) Hub.collapse() else Hub.expand() },
                onSwipeUp = { Hub.swipeUp() },
                onSwipeDown = {
                    if (Hub.ui.value.event == StatusEvent) {
                        Hub.collapse()
                        Hub.openShade?.invoke()
                    }
                },
            ),
    ) {
        if (event is MusicEvent) Waves(wave, event.playing, Modifier.matchParentSize())
        if (event != null) {
            Compact(event, cameraDp, s)
            if (event is MusicEvent) PlayZone(Modifier.align(Alignment.CenterEnd), (w - cameraDp) / 2)
        }
    }
}

/** Утримання всюди відкриває застосунок. */
@Composable
private fun Modifier.islandGestures(
    onTap: () -> Unit, onSwipeUp: () -> Unit, onSwipeDown: () -> Unit = {},
): Modifier {
    val openApp = rememberOpenApp()
    return this
        .pointerInput(Unit) { detectTapGestures(onLongPress = { openApp() }, onTap = { onTap() }) }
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
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                Opener.open(context, it)
            }
        }
    }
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

/** Увесь правий край музичного острівця: дотик керує паузою, утримання відкриває плеєр. */
@Composable
private fun PlayZone(modifier: Modifier, width: Dp) {
    val openApp = rememberOpenApp()
    Box(
        modifier
            .fillMaxHeight()
            .width(width.coerceAtLeast(0.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { openApp() },
                    onTap = {
                        (Hub.ui.value.event as? MusicEvent)?.let { MediaWatcher.togglePlay(it.playing) }
                    },
                )
            }
    )
}

// ---------- Спільні елементи ----------

@Composable
fun timerText(e: TimerEvent): String {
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
