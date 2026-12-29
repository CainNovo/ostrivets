package ua.cainnovo.ostrivets

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay

/** Види сповіщень Claude і Duet. Визначаються за каналом, а не за текстом. [live]: триває. */
enum class Assist(val label: String, val live: Boolean = false) {
    ANSWER("Відповідь готова"),
    RESEARCH("Дослідження готове"),
    ROUTINE("Заплановане завдання"),
    DISPATCH("Dispatch"),
    CODE("Code"),
    DUET("Повідомлення Duet"),
    WORKING("Виконує", live = true),
    VOICE("Голос", live = true);

    /** Чи показувати цей вид окремо, а не як звичайне сповіщення. */
    fun enabled(s: Settings) = if (live) s.claudeLive else s.claude

    companion object {
        const val CLAUDE_APP = "com.anthropic.claude"
        const val DUET_APP = "com.anthropic.aibo"
        val apps = listOf(CLAUDE_APP to "Claude", DUET_APP to "Duet")

        fun of(pkg: String, channel: String?): Assist? {
            val c = channel ?: return null
            // Номер версії в кінці каналу може змінитися з оновленням застосунку.
            val voice = c.startsWith("voice_mode")
            return when (pkg) {
                CLAUDE_APP -> when {
                    voice -> VOICE
                    c.startsWith("completion") -> ANSWER
                    c.startsWith("compass") -> RESEARCH
                    c.startsWith("routines") -> ROUTINE
                    c.startsWith("dispatch") -> DISPATCH
                    c.startsWith("bogosort") -> CODE
                    else -> null
                }
                DUET_APP -> when {
                    voice -> VOICE
                    c.startsWith("aibo_activity") -> WORKING
                    c.startsWith("bogosort") -> DUET
                    else -> null
                }
                else -> null
            }
        }

        fun installed(c: Context) =
            apps.filter { (pkg, _) -> c.packageManager.getLaunchIntentForPackage(pkg) != null }
    }
}

/** Сповіщення Claude або Duet: непрочитане чекає в острівці, робота видна, доки триває. */
data class AssistantEvent(val note: NoteEvent, val kind: Assist, val startedAt: Long? = null) : Event {
    override val id get() = "claude:${note.key}"

    /** Нове повідомлення в тому самому сповіщенні має інший час. */
    val version get() = "${note.key}@${note.time}"

    /** Що написати ліворуч і праворуч у компактному. */
    fun parts(s: Settings): Pair<String?, String> {
        val privacy = s.privacy(note.pkg)
        if (privacy == Privacy.APP_ONLY) return null to note.app.ifBlank { "Claude" }
        val open = privacy == Privacy.FULL && s.compactText
        if (!open) return null to kind.label
        val named = note.sender.takeIf { it.isNotBlank() && it != note.app }
        val text = note.text.replace(Regex("\\s+"), " ").trim().take(90)
        return if (kind.live) kind.label to text.ifEmpty { named.orEmpty() }
        else (named ?: kind.label) to text.ifEmpty { if (named == null) "" else kind.label }
    }
}

/** Поле запитання. Відповідь буде в застосунку: інтернету в острівця немає. */
data object AskEvent : Event {
    override val id get() = "ask"
}

private val Glass = Color(0x29FFFFFF)
private val Soft = Color(0xBFFFFFFF)

/** Світлий відрізок біжить уздовж низу, поки застосунок працює. */
@Composable
fun WorkLine(color: Color, modifier: Modifier) {
    val at by rememberInfiniteTransition(label = "work").animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1_900, easing = CubicBezierEasing(0.45f, 0.05f, 0.4f, 0.95f)), RepeatMode.Restart),
        label = "at",
    )
    Canvas(modifier) {
        val part = size.width * 0.4f
        val h = 2.dp.toPx()
        drawRoundRect(
            color, Offset(-part + (size.width + part) * at, size.height - h), Size(part, h), CornerRadius(h / 2),
        )
    }
}

/** Розгорнута робота, що триває. Непрочитані повідомлення розгортаються як звичайні сповіщення. */
@Composable
fun AssistantCard(e: AssistantEvent) = Column {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(e.note.icon, 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Label(e.note.sender.ifBlank { e.kind.label }, Color.White, 16.sp)
            val text = e.note.text.ifBlank { e.kind.label }
            Text(text, color = Soft, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        e.startedAt?.let { Label(elapsed(it), Color.White, 16.sp) }
    }
    val actions = e.note.actions.filter { !it.reply }
    if (actions.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.forEach { a ->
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
fun AskCard() = Column {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focused = LocalWindowInfo.current.isWindowFocused
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf(Hub.question) }
    val apps = remember {
        Assist.installed(context).map { (pkg, name) ->
            val icon: Bitmap? = runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96) }.getOrNull()
            Triple(pkg, name, icon)
        }
    }
    LaunchedEffect(focused) {
        if (focused) {
            focus.requestFocus()
            delay(80)
            keyboard?.show()
        }
    }
    Row(
        Modifier.fillMaxWidth().height(42.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            text,
            { text = it; Hub.question = it },
            Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(Glass)
                .padding(horizontal = 16.dp).focusRequester(focus),
            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
            cursorBrush = SolidColor(Color.White),
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Label("Запитай…", Soft, 15.sp)
                    field()
                }
            },
        )
        Box(
            Modifier.width(42.dp).height(42.dp).clip(CircleShape).background(Glass).clickable { Hub.collapse() },
            contentAlignment = Alignment.Center,
        ) { Icon(R.drawable.ic_close, Color.White, 18.dp, "Закрити") }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        apps.forEach { (pkg, name, icon) ->
            Row(
                Modifier.weight(1f).height(42.dp).clip(CircleShape).background(Glass)
                    .clickable { Opener.ask(context, pkg, text) },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(icon, 20.dp)
                Label(name, Color.White, 14.sp)
            }
        }
    }
}
