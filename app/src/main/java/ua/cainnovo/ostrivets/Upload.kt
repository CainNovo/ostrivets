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
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * Передача файлу. Її видно за трафіком телефона, за сповіщенням застосунку або за обома.
 * Відсоток знає лише сповіщення, мегабайти й швидкість лише вимірювання.
 */
data class UploadEvent(
    val pkg: String,
    val app: String,
    val bytes: Long = 0,
    /** Байтів на секунду. */
    val speed: Long = 0,
    /** false: передача стихла, острівець ось-ось сховає подію. */
    val flowing: Boolean = true,
    /** true: від телефона до хмари, false: навпаки. */
    val up: Boolean = true,
    val percent: Int? = null,
    /** Сповіщення застосунку про цю передачу. */
    val note: LiveEvent? = null,
    /** Номер, якщо застосунок веде кілька передач одразу. */
    val number: Int = 0,
) : Event {
    override val id get() = "transfer:$pkg:$number"

    /** Застосунок готує файл, наприклад стискає відео. */
    val preparing get() = note != null && percent == null && bytes == 0L

    /** Швидкість для потоку, МБ/с. Без вимірювання потік тече рівно. */
    val pace get() = if (preparing) 0.3f else if (bytes == 0L) 3f else speed / (1024f * 1024f)

    companion object {
        /** Сповіщення й вимірювання того самого застосунку стають однією подією. */
        fun of(note: LiveEvent, measured: UploadEvent?, number: Int): UploadEvent {
            val same = measured?.takeIf { it.pkg == note.pkg && it.up == note.up && number == 0 }
            return UploadEvent(
                note.pkg, note.title.ifBlank { note.text }, same?.bytes ?: 0, same?.speed ?: 0,
                flowing = true, up = note.up == true, percent = note.progress?.let { (it * 100).toInt() },
                note = note, number = number,
            )
        }
    }
}

/**
 * Вирішує за трафіком, чи йде передача. Дивиться на останні 3 секунди загалом: система може
 * оновлювати лічильник раз на секунду, і тоді дані приходять стрибками.
 */
class TransferMeter {
    private class Sample(val at: Long, val sent: Long, val got: Long)

    private val samples = ArrayDeque<Sample>()
    private var lastFast = 0L
    var active = false
        private set
    var up = true
        private set
    var flowing = false
        private set
    var bytes = 0L
        private set
    var speed = 0L
        private set

    /** [sent] і [got]: байти від попереднього виклику, [now]: мілісекунди. */
    fun step(sent: Long, got: Long, now: Long, canUp: Boolean = true, canDown: Boolean = true) {
        samples += Sample(now, sent.coerceAtLeast(0), got.coerceAtLeast(0))
        while (now - samples.first().at >= WINDOW) samples.removeFirst()
        if (!active) {
            val recent = samples.filter { now - it.at < BURST }
            val out = recent.sumOf { it.sent }
            val into = samples.sumOf { it.got }
            // Завантаження саме породжує трохи вихідного трафіку: підтвердження отриманого.
            val isUp = canUp && out >= UP_BURST && out > recent.sumOf { it.got } / 10
            val isDown = canDown && into >= DOWN_WINDOW && into > samples.sumOf { it.sent } &&
                samples.count { it.got >= DOWN_STEP } >= 2
            if (!isUp && !isDown) return
            active = true
            up = isUp && (!isDown || out > into)
            bytes = if (up) out else into
            lastFast = now
        } else {
            val part = if (up) sent else got
            bytes += part.coerceAtLeast(0)
            if (part >= if (up) UP_STEP else DOWN_STEP / 4) lastFast = now
        }
        flowing = now - lastFast < DRAIN
        val covered = (now - samples.first().at + STEP).coerceIn(1_000, WINDOW)
        speed = samples.sumOf { if (up) it.sent else it.got } * 1000 / covered
        if (now - lastFast >= QUIET) {
            active = false
            flowing = false
            samples.clear()
        }
    }

    fun reset() {
        active = false
        flowing = false
        bytes = 0
        speed = 0
        samples.clear()
    }

    companion object {
        const val STEP = 500L
        private const val WINDOW = 3_000L
        private const val BURST = 1_500L
        private const val DRAIN = 1_800L
        private const val QUIET = 3_000L
        private const val UP_BURST = 80 * 1024L
        private const val UP_STEP = 20 * 1024L
        private const val DOWN_WINDOW = 900 * 1024L
        private const val DOWN_STEP = 150 * 1024L
    }
}

class UploadWatcher(private val c: Context, private val scope: CoroutineScope) {
    private val meter = TransferMeter()
    private val active = MutableStateFlow(false)
    private var owner = "" to ""
    private val network = c.getSystemService(ConnectivityManager::class.java)
    private var names = emptySet<String>()
    private var namesAt = 0L

    fun start() {
        scope.launch {
            combine(Hub.env, Prefs.flow, active) { env, s, active ->
                val app = env.app
                val chosen = app != null && app in s.uploadApps
                if (chosen && !active && owner.first != app) owner = app!! to name(app)
                if (app != null && !chosen && app != c.packageName) other.value = app
                (s.upload || s.download) && env.running && env.screenOn && !env.locked && (chosen || active)
            }.distinctUntilChanged().collectLatest { needed ->
                if (!needed) return@collectLatest stop()
                note("стежу: ${owner.first}")
                var last = count()
                var pending = Triple(0L, 0L, SystemClock.elapsedRealtime())
                while (true) {
                    delay(TransferMeter.STEP)
                    val now = count()
                    val time = SystemClock.elapsedRealtime()
                    // Перемкнулися з Wi-Fi на мобільну мережу: лічильник інший, різниця нічого не значить.
                    val same = now.names == last.names
                    val sent = if (same) (now.sent - last.sent).coerceAtLeast(0) else 0
                    val got = if (same) (now.got - last.got).coerceAtLeast(0) else 0
                    last = now
                    val was = meter.active
                    // Дзвінок теж передає дані, але це не файл.
                    if (Hub.inCall) meter.reset()
                    else meter.step(sent, got, time, Prefs.now.upload, Prefs.now.download)
                    pending = Triple(pending.first + sent, pending.second + got, pending.third)
                    if (time - pending.third >= 1_000 || was != meter.active) {
                        val (a, b, _) = pending
                        val state = when {
                            Hub.inCall -> "дзвінок"
                            meter.active -> if (meter.up) "надсилання" else "завантаження"
                            else -> "замало"
                        }
                        if (a + b >= 5 * 1024 || was != meter.active) note("↑${a / 1024} ↓${b / 1024} КБ: $state")
                        pending = Triple(0L, 0L, time)
                    }
                    Hub.setUpload(
                        if (meter.active) UploadEvent(
                            owner.first, owner.second, meter.bytes, meter.speed, meter.flowing, meter.up,
                        ) else null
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

    private fun note(text: String) {
        log.value = (log.value + "${LocalTime.now().truncatedTo(ChronoUnit.SECONDS)} $text").takeLast(60)
    }

    private fun name(pkg: String) = runCatching {
        c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("Передача")

    private class Count(val names: Set<String>, val sent: Long, val got: Long)

    /** Скільки байтів пройшло через мережі телефона. Трафік VPN не рахуємо двічі. */
    @Suppress("DEPRECATION")
    private fun count(): Count {
        val time = SystemClock.elapsedRealtime()
        if (names.isEmpty() || time - namesAt > 5_000) {
            namesAt = time
            names = runCatching {
                network.allNetworks.filter { n ->
                    network.getNetworkCapabilities(n)?.let {
                        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    } == true
                }.mapNotNull { network.getLinkProperties(it)?.interfaceName }.toSet()
            }.getOrDefault(emptySet())
        }
        val sent = names.map { TrafficStats.getTxBytes(it) }
        val got = names.map { TrafficStats.getRxBytes(it) }
        return if (names.isEmpty() || (sent + got).any { it < 0 }) {
            Count(emptySet(), TrafficStats.getTotalTxBytes(), TrafficStats.getTotalRxBytes())
        } else Count(names, sent.sum(), got.sum())
    }

    companion object {
        /** Остання хвилина вимірювань, лише в пам'яті: для «Діагностики». */
        val log = MutableStateFlow<List<String>>(emptyList())

        /** Останній відкритий застосунок, якого немає у списку. */
        val other = MutableStateFlow<String?>(null)
    }
}
