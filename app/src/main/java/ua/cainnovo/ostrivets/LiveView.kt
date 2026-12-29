package ua.cainnovo.ostrivets

import android.app.PendingIntent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

val NavColor = Color(0xFF5DCAA5)
val StreamColor = Color(0xFF5FD8DC)
val EndColor = Color(0xFFE24B4A)
private val Track = Color(0x33FFFFFF)
private val Glass = Color(0x29FFFFFF)
private val Soft = Color(0xBFFFFFFF)

/** Кільце прогресу зі значком усередині. */
@Composable
fun Ring(part: Float, color: Color, size: Dp, inside: @Composable () -> Unit) =
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = 2.5.dp.toPx()
            val at = Offset(w / 2, w / 2)
            val box = Size(this.size.width - w, this.size.height - w)
            drawArc(Track, 0f, 360f, false, at, box, style = Stroke(w))
            drawArc(color, -90f, 360f * part.coerceIn(0f, 1f), false, at, box, style = Stroke(w, cap = StrokeCap.Round))
        }
        inside()
    }

/**
 * Хмара. Без відсотка суцільна. З відсотком темніє й заповнюється знизу, щоб біле число читалося.
 * Розмір [text] у dp: число має вміститися за будь-якого розміру шрифту в телефоні.
 */
@Composable
fun CloudSign(percent: Int?, size: Dp, text: Dp) {
    val known by animateFloatAsState(if (percent == null) 0f else 1f, tween(350), label = "cloud")
    val level by animateFloatAsState((percent ?: 0) / 100f, tween(700), label = "level")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Icon(R.drawable.ic_cloud, lerp(StreamColor, Color(0xFF143B3E), known), size, if (percent == null) "Хмара" else null)
        if (known > 0f) Box(
            Modifier.alpha(known).drawWithContent {
                // У значку 24×24 сама хмара займає висоту від 4 до 20.
                clipRect(top = this.size.height * (20 - 16 * level) / 24) { this@drawWithContent.drawContent() }
            }
        ) { Icon(R.drawable.ic_cloud, Color(0xFF1D8A90), size) }
        if (percent != null) Text(
            "$percent%",
            Modifier.wrapContentSize(unbounded = true).offset(y = size * 0.045f).alpha(known),
            color = Color.White, softWrap = false, maxLines = 1, fontWeight = FontWeight.Medium,
            fontSize = with(LocalDensity.current) { (if (percent > 99) text * 0.84f else text).toSp() },
        )
    }
}

/** Скільки вже триває, наприклад дзвінок. */
@Composable
fun elapsed(since: Long): String {
    var now by remember(since) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(since) {
        while (true) {
            delay(1_000 - (System.currentTimeMillis() - since).mod(1_000L))
            now = System.currentTimeMillis()
        }
    }
    return Format.clock((now - since).coerceAtLeast(0))
}

/** Маленький значок події: для лівої половини й для кружечка поруч. */
@Composable
fun LiveSign(e: LiveEvent, size: Dp) {
    when (e.kind) {
        LiveKind.INCOMING, LiveKind.CALL -> Icon(R.drawable.ic_call, ChargeColor, size, "Дзвінок")
        LiveKind.NAV -> {
            val picture = e.picture
            if (picture == null) Icon(R.drawable.ic_nav, NavColor, size, "Навігація")
            else Image(
                remember(picture) { picture.asImageBitmap() }, "Навігація",
                Modifier.size(size), contentScale = ContentScale.Fit,
            )
        }
        LiveKind.PROGRESS -> Ring(e.progress ?: 0f, Color(e.color), size) {
            Icon(R.drawable.ic_arrow_down, Color.White, size * 0.6f, "Прогрес")
        }
        LiveKind.DONE -> AlertSign(AlertState.CLEAR, size)
        LiveKind.OTHER -> AppIcon(e.icon, size)
    }
}

/** Друга подія кружечком. */
@Composable
fun BubbleContent(e: Event, size: Dp) {
    val inner = size * 0.62f
    when (e) {
        is LiveEvent -> LiveSign(e, inner)
        is AssistantEvent -> AppIcon(e.note.icon, inner)
        is UploadEvent -> Icon(
            if (e.up) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down, StreamColor, inner,
            if (e.up) "Надсилання" else "Завантаження",
        )
        is MusicEvent -> {
            val art = e.art
            if (art == null) Icon(R.drawable.ic_music, MusicColor, inner)
            else Image(
                remember(art) { art.asImageBitmap() }, "Музика",
                Modifier.size(size * 0.78f).clip(CircleShape), contentScale = ContentScale.Crop,
            )
        }
        is TimerEvent -> {
            val left = timerLeft(e)
            val color = if (e.paused) Muted else TimerColor
            Ring(
                if (left == null || e.totalMs <= 0) 1f else left.toFloat() / e.totalMs, color, size * 0.72f,
            ) { Icon(R.drawable.ic_timer, color, size * 0.38f, "Таймер") }
        }
        else -> Unit
    }
}

@Composable
fun LiveCard(e: LiveEvent) = Column {
    val context = LocalContext.current
    val call = e.kind == LiveKind.CALL || e.kind == LiveKind.INCOMING
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val picture = e.picture
        when {
            picture != null -> Image(
                remember(picture) { picture.asImageBitmap() }, null,
                Modifier.size(48.dp).let { if (call) it.clip(CircleShape) else it },
                contentScale = if (call) ContentScale.Crop else ContentScale.Fit,
            )
            e.kind == LiveKind.OTHER || e.kind == LiveKind.PROGRESS -> AppIcon(e.icon, 44.dp)
            else -> LiveSign(e, 40.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Label(e.title.ifBlank { e.text }, Color.White, 16.sp)
            val since = e.startedAt
            val second = when {
                e.kind == LiveKind.CALL && since != null -> elapsed(since)
                e.title.isBlank() -> ""
                else -> e.text
            }
            if (second.isNotBlank()) {
                Text(
                    second, color = Soft, fontSize = 13.sp, lineHeight = 17.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        e.percent?.let { Label(it, Color.White, 18.sp) }
    }
    e.progress?.let { p ->
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Track)) {
            Box(Modifier.fillMaxWidth(p.coerceIn(0f, 1f)).fillMaxHeight().background(Color.White))
        }
    }
    if (call) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            e.hangUp?.let {
                CallButton(R.drawable.ic_call_end, if (e.kind == LiveKind.INCOMING) "Відхилити" else "Завершити", EndColor, it, Modifier.weight(1f))
            }
            if (e.kind == LiveKind.INCOMING) e.answer?.let {
                CallButton(R.drawable.ic_call, "Відповісти", Color(0xFF639922), it, Modifier.weight(1f))
            }
        }
    } else if (e.actions.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            e.actions.forEach { a ->
                Box(
                    Modifier.weight(1f).height(38.dp).clip(CircleShape).background(Glass)
                        .clickable { Opener.send(context, a.intent) }.padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Label(a.title, Color.White, 12.sp) }
            }
        }
    }
}

@Composable
private fun CallButton(icon: Int, title: String, color: Color, intent: PendingIntent, modifier: Modifier) {
    val context = LocalContext.current
    Row(
        modifier.height(44.dp).clip(CircleShape).background(color).clickable {
            Opener.send(context, intent)
            Hub.collapse()
        },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, Color.White, 20.dp)
        Label(title, Color.White, 14.sp)
    }
}
