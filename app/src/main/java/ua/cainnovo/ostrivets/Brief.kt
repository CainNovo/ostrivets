package ua.cainnovo.ostrivets

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.DrawableRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

enum class BriefKind { HEADPHONES, SOUND, LOW_BATTERY }

/** Коротка подія: навушники, режим звуку, низький заряд. */
data class BriefEvent(
    val kind: BriefKind,
    @param:DrawableRes val icon: Int,
    val color: Int,
    /** Текст праворуч у компактному вигляді. */
    val short: String,
    /** Текст ліворуч біля значка. */
    val name: String? = null,
    val title: String,
    val detail: String,
    /** Bluetooth, а не дріт: від цього залежить, які налаштування відкривати. */
    val wireless: Boolean = false,
) : Event {
    override val id get() = "brief:$kind"
}

/** Коли попереджати про заряд: один раз на 20% і один раз на 10%, лише без зарядки. */
class LowBattery {
    private var level: Int? = null

    /** true, якщо щойно перейшли поріг. Перше значення після запуску лише запам'ятовується. */
    fun update(percent: Int, plugged: Boolean): Boolean {
        val now = if (percent <= 10) 10 else if (percent <= 20) 20 else 100
        val old = level
        // Без зарядки поріг лише знижується, щоб коливання 20–21% не повторювало попередження.
        level = if (plugged || old == null) now else minOf(old, now)
        return !plugged && old != null && now < old
    }
}

enum class SoundState { ON, VIBRATE, SILENT, DND }

/** Стежить за навушниками, режимом звуку й зарядом. Нових дозволів не потребує. */
class BriefWatcher(private val c: Context, private val scope: CoroutineScope) {
    private val audio = c.getSystemService(AudioManager::class.java)
    private val battery = LowBattery()
    private var receiver: BroadcastReceiver? = null

    private val sound = MutableStateFlow(readSound())
    private var shownSound = sound.value

    /** Уже під'єднані пристрої, щоб не показувати їх під час запуску. */
    private val known = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.id }.toMutableSet()
    private var lastDevice: Pair<String, Long>? = null
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            val fresh = added.filter { known.add(it.id) }
            fresh.firstOrNull { it.type in WIRELESS || it.type in WIRED }?.let(::onHeadphones)
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            removed.forEach { known -= it.id }
        }
    }

    fun start() {
        audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, i: Intent) {
                if (i.action == Intent.ACTION_BATTERY_CHANGED) onBattery(i) else sound.value = readSound()
            }
        }
        c.registerReceiver(
            r,
            IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            },
            Context.RECEIVER_EXPORTED,
        )
        receiver = r
        scope.launch {
            sound.collectLatest { s ->
                // «Не турбувати» може заодно змінити й режим дзвінка: чекаємо, доки все вляжеться.
                delay(400)
                if (s == shownSound) return@collectLatest
                shownSound = s
                if (Prefs.now.soundMode) Hub.showTransient(soundEvent(s))
            }
        }
        scope.launch {
            // Попередження про заряд не губиться: чекає, доки острівець стане видимим і вільним.
            combine(Hub.lowBattery, Hub.env, Hub.ui, Prefs.flow) { low, env, ui, s ->
                low && env.hiddenBecause(s) == null && !ui.expanded
            }.distinctUntilChanged().collectLatest { ready ->
                if (!ready) return@collectLatest
                delay(700)
                val (percent, plugged) = readBattery() ?: return@collectLatest
                val stale = plugged || percent > 20 || !Prefs.now.lowBattery
                if (stale || Hub.showTransient(lowEvent(percent))) Hub.setLowBattery(false)
            }
        }
    }

    fun stop() {
        audio.unregisterAudioDeviceCallback(devices)
        receiver?.let { c.unregisterReceiver(it) }
        receiver = null
        Hub.setLowBattery(false)
    }

    private fun onHeadphones(d: AudioDeviceInfo) {
        if (!Prefs.now.headphones) return
        val wireless = d.type in WIRELESS
        // Для дротових система віддає назву самого телефона.
        val name = d.productName?.toString()?.trim()
            ?.takeIf { wireless && it.isNotEmpty() && it != Build.MODEL } ?: "Навушники"
        val now = SystemClock.elapsedRealtime()
        val last = lastDevice
        lastDevice = name to now
        // Один пристрій може оголосити себе кілька разів поспіль.
        if (last != null && last.first == name && now - last.second < REPEAT_MS) return
        Hub.showTransient(
            BriefEvent(
                BriefKind.HEADPHONES, R.drawable.ic_headphones, 0xFF85B7EB.toInt(),
                "Під'єднано", name, name, if (wireless) "Під'єднано через Bluetooth" else "Під'єднано дротом", wireless,
            )
        )
    }

    private fun onBattery(i: Intent) {
        val (percent, plugged) = parse(i)
        if (battery.update(percent, plugged)) Hub.setLowBattery(Prefs.now.lowBattery)
        else if (plugged) Hub.setLowBattery(false)
    }

    private fun readBattery() = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::parse)

    private fun parse(i: Intent): Pair<Int, Boolean> {
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale to
            (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }

    private fun readSound(): SoundState {
        val filter = c.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        return when {
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> SoundState.DND
            audio.ringerMode == AudioManager.RINGER_MODE_SILENT -> SoundState.SILENT
            audio.ringerMode == AudioManager.RINGER_MODE_VIBRATE -> SoundState.VIBRATE
            else -> SoundState.ON
        }
    }

    private fun soundEvent(s: SoundState): BriefEvent {
        fun event(icon: Int, color: Long, text: String, detail: String) =
            BriefEvent(BriefKind.SOUND, icon, color.toInt(), text, title = text, detail = detail)
        return when (s) {
            SoundState.ON -> event(R.drawable.ic_sound_on, 0xFFFFFFFF, "Звук", "Дзвінки й сповіщення зі звуком")
            SoundState.VIBRATE -> event(R.drawable.ic_vibrate, 0xFFEF9F27, "Вібрація", "Дзвінки й сповіщення без звуку")
            SoundState.SILENT -> event(R.drawable.ic_sound_off, 0xFFB3B3B3, "Без звуку", "Дзвінки й сповіщення беззвучні")
            SoundState.DND -> event(R.drawable.ic_dnd, 0xFFAFA9EC, "Не турбувати", "Сигнали лише за твоїми винятками")
        }
    }

    private fun lowEvent(percent: Int) = BriefEvent(
        BriefKind.LOW_BATTERY, R.drawable.ic_battery_low, if (percent <= 10) 0xFFF09595.toInt() else 0xFFEF9F27.toInt(),
        "$percent%", title = "$percent%", detail = "Низький заряд",
    )

    private companion object {
        const val REPEAT_MS = 10_000L
        val WIRELESS = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET)
        val WIRED = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }
}
