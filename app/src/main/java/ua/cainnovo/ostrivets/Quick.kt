package ua.cainnovo.ostrivets

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

enum class QuickAction(val title: String, val icon: Int) {
    SHOT("Знімок екрана", R.drawable.ic_shot),
    SPLIT("Розділений екран", R.drawable.ic_split),
    TORCH("Ліхтарик", R.drawable.ic_torch),
    SOUND("Режим звуку", R.drawable.ic_sound_on),
    LOCK("Заблокувати", R.drawable.ic_lock),
}

/** Панель швидких дій. */
data object QuickEvent : Event {
    override val id get() = "quick"
}

private class Torch(c: Context) {
    private val manager = c.getSystemService(CameraManager::class.java)
    private val id = runCatching {
        manager.cameraIdList.firstOrNull {
            val x = manager.getCameraCharacteristics(it)
            x.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                x.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
    }.getOrNull()
    var on by mutableStateOf(false)
        private set
    private val callback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == id) on = enabled
        }
    }

    fun start() = manager.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
    fun stop() = manager.unregisterTorchCallback(callback)
    fun toggle() {
        id?.let { runCatching { manager.setTorchMode(it, !on) } }
    }
}

@Composable
fun QuickCard() {
    val s by Prefs.flow.collectAsState()
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val torch = remember { Torch(context) }
    var ringer by remember { mutableIntStateOf(audio.ringerMode) }
    DisposableEffect(torch) {
        torch.start()
        onDispose { torch.stop() }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            ringer = audio.ringerMode
        }
    }
    Column(Modifier.fillMaxWidth()) {
        if (s.actions.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                QuickAction.entries.filter { it in s.actions }.forEach { a ->
                    val quiet = ringer != AudioManager.RINGER_MODE_NORMAL
                    val on = a == QuickAction.TORCH && torch.on || a == QuickAction.SOUND && quiet
                    val icon = if (a == QuickAction.SOUND && quiet) R.drawable.ic_vibrate else a.icon
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .background(if (on) Color.White else Color(0x29FFFFFF))
                            .clickable {
                                when (a) {
                                    QuickAction.SHOT -> Hub.screenshot()
                                    QuickAction.SPLIT -> Hub.global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
                                    QuickAction.LOCK -> Hub.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                                    QuickAction.TORCH -> torch.toggle()
                                    QuickAction.SOUND -> {
                                        // Беззвучний режим потребує окремого дозволу, тому лише звук або вібрація.
                                        runCatching {
                                            audio.ringerMode = if (quiet) AudioManager.RINGER_MODE_NORMAL
                                            else AudioManager.RINGER_MODE_VIBRATE
                                        }
                                        ringer = audio.ringerMode
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Icon(icon, if (on) Color.Black else Color.White, 22.dp, a.title) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Volume(audio)
    }
}

@Composable
private fun Volume(audio: AudioManager) {
    val stream = AudioManager.STREAM_MUSIC
    val max = remember { audio.getStreamMaxVolume(stream).coerceAtLeast(1) }
    fun read() = audio.getStreamVolume(stream).toFloat() / max
    var level by remember { mutableFloatStateOf(read()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(dragging) {
        while (!dragging) {
            delay(500)
            level = read()
        }
    }
    fun set(part: Float) {
        level = part.coerceIn(0f, 1f)
        runCatching { audio.setStreamVolume(stream, (level * max).roundToInt(), 0) }
    }
    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (level == 0f) R.drawable.ic_sound_off else R.drawable.ic_sound_on, Color.White, 20.dp, "Гучність медіа")
        Spacer(Modifier.width(12.dp))
        Canvas(
            Modifier.weight(1f).height(36.dp)
                .pointerInput(Unit) { detectTapGestures { set(it.x / size.width) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, _ ->
                        change.consume()
                        set(change.position.x / size.width)
                    }
                }
        ) {
            val h = 8.dp.toPx()
            val top = (size.height - h) / 2
            val round = CornerRadius(h / 2)
            drawRoundRect(Color(0x40FFFFFF), Offset(0f, top), Size(size.width, h), round)
            drawRoundRect(Color.White, Offset(0f, top), Size(size.width * level, h), round)
            val r = 9.dp.toPx()
            drawCircle(Color.White, r, Offset((size.width * level).coerceIn(r, size.width - r), size.height / 2))
        }
    }
}
