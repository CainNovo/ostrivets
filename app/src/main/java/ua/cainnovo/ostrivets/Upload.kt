package ua.cainnovo.ostrivets

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Телефон активно передає дані, поки відкрито вибраний застосунок. Розмір файлу невідомий. */
data class UploadEvent(
    val pkg: String,
    val app: String,
    val bytes: Long,
    /** Байтів на секунду. */
    val speed: Long,
    /** false: передача стихла, острівець ось-ось сховає подію. */
    val flowing: Boolean = true,
) : Event {
    override val id get() = "upload"
    val megabytes get() = speed / (1024f * 1024f)
}

/** Вирішує за трафіком, чи йде передача. Викликається щосекунди. */
class UploadMeter {
    var active = false
        private set
    var bytes = 0L
        private set
    var speed = 0L
        private set
    val flowing get() = quiet < 2
    private var fast = 0
    private var quiet = 0

    fun step(sent: Long, ms: Long) {
        val rate = sent.coerceAtLeast(0) * 1000 / ms.coerceAtLeast(1)
        if (!active) {
            if (rate < START) return reset()
            bytes += sent
            speed = rate
            active = ++fast >= 2
            return
        }
        bytes += sent.coerceAtLeast(0)
        speed = (speed + rate) / 2
        quiet = if (rate < STOP) quiet + 1 else 0
        if (quiet >= 3) reset()
    }

    fun reset() {
        active = false
        bytes = 0
        speed = 0
        fast = 0
        quiet = 0
    }

    companion object {
        const val START = 300 * 1024L
        const val STOP = 60 * 1024L
    }
}

class UploadWatcher(private val c: Context, private val scope: CoroutineScope) {
    private val meter = UploadMeter()
    private val active = MutableStateFlow(false)
    private var owner = "" to ""
    private val network = c.getSystemService(ConnectivityManager::class.java)

    fun start() {
        scope.launch {
            combine(Hub.env, Prefs.flow, active) { env, s, active ->
                val chosen = env.app != null && env.app in s.uploadApps
                if (chosen && !active && owner.first != env.app) owner = env.app!! to name(env.app)
                s.upload && env.running && env.screenOn && !env.locked && (chosen || active)
            }.distinctUntilChanged().collectLatest { needed ->
                if (!needed) return@collectLatest stop()
                var last = sent()
                var at = SystemClock.elapsedRealtime()
                while (true) {
                    delay(1_000)
                    val now = sent()
                    val time = SystemClock.elapsedRealtime()
                    // Перемкнулися з Wi-Fi на мобільну мережу: лічильник інший, різниця нічого не значить.
                    val moved = if (now.first == last.first) now.second - last.second else 0
                    // Дзвінок теж передає дані, але це не файл.
                    if (Hub.inCall) meter.reset() else meter.step(moved, time - at)
                    last = now
                    at = time
                    Hub.setUpload(
                        if (meter.active) UploadEvent(owner.first, owner.second, meter.bytes, meter.speed, meter.flowing)
                        else null
                    )
                    active.value = meter.active
                }
            }
        }
    }

    fun stop() {
        meter.reset()
        Hub.setUpload(null)
        active.value = false
    }

    private fun name(pkg: String) = runCatching {
        c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("Вивантаження")

    /** Мережі й скільки байтів через них пішло. Трафік VPN не рахуємо двічі. */
    @Suppress("DEPRECATION")
    private fun sent(): Pair<Set<String>, Long> {
        val names = runCatching {
            network.allNetworks.filter { n ->
                network.getNetworkCapabilities(n)?.let {
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                } == true
            }.mapNotNull { network.getLinkProperties(it)?.interfaceName }.toSet()
        }.getOrDefault(emptySet())
        val counts = names.map { TrafficStats.getTxBytes(it) }
        return if (counts.isEmpty() || counts.any { it < 0 }) emptySet<String>() to TrafficStats.getTotalTxBytes()
        else names to counts.sum()
    }
}
