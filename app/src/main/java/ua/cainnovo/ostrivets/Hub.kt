package ua.cainnovo.ostrivets

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Ui(val event: Event? = null, val expanded: Boolean = false)

/** Умови екрана. Острівець видно, лише коли [hiddenBecause] дорівнює null. */
data class Env(
    val running: Boolean = false,
    val screenOn: Boolean = false,
    val locked: Boolean = false,
    val landscape: Boolean = false,
    val fullscreen: Boolean = false,
) {
    fun hiddenBecause(s: Settings): String? = when {
        !running -> "службу не ввімкнено"
        locked -> "екран заблоковано"
        landscape -> "горизонтальне положення"
        fullscreen && s.hideFullscreen -> "повноекранний режим"
        else -> null
    }
}

/**
 * Єдине місце, де вирішується, що показувати.
 * Порядок: тимчасова подія (сповіщення, заряджання), потім таймер, потім музика.
 * Усі методи викликаються з головного потоку. Нічого не зберігається на диск.
 */
object Hub {
    private const val TRANSIENT_MS = 5_000L
    private const val PAUSED_MUSIC_MS = 30_000L

    private val handler = Handler(Looper.getMainLooper())
    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    private val _env = MutableStateFlow(Env())
    val env: StateFlow<Env> = _env
    private val _pending = MutableStateFlow(false)

    /** Є подія для показу, навіть якщо зараз острівець схований. */
    val pending: StateFlow<Boolean> = _pending

    /** Служба ставить сюди перевірку блокування й повного екрана. */
    var probe: (() -> Unit)? = null

    /** Відкриває шторку сповіщень. */
    var openShade: (() -> Unit)? = null

    /** Дані останнього таймера кожного годинника (пакет -> опис), лише в пам'яті. */
    val timerDiagnostics = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Коли застосунок востаннє надсилав сповіщення, лише в пам'яті: для порядку в списку. */
    val recentNotes = mutableMapOf<String, Long>()

    private var music: MusicEvent? = null
    private var musicShown = false
    private var musicDismissed = false
    private var timer: TimerEvent? = null
    private var timerDismissed: String? = null
    private var transient: Event? = null

    private val endTransient = Runnable { transient = null; refresh() }
    private val endTimer = Runnable { timer = null; refresh() }
    private val hidePausedMusic: Runnable = object : Runnable {
        override fun run() {
            if (_ui.value.expanded && _ui.value.event is MusicEvent) {
                handler.postDelayed(this, PAUSED_MUSIC_MS)
            } else {
                musicShown = false
                refresh()
            }
        }
    }

    fun setEnv(change: (Env) -> Env) {
        val next = change(_env.value)
        if (next == _env.value) return
        _env.value = next
        refresh()
    }

    fun setMusic(m: MusicEvent?) {
        val wasPlaying = music?.playing == true
        music = m
        when {
            m == null -> {
                handler.removeCallbacks(hidePausedMusic)
                musicShown = false
            }
            m.playing -> {
                handler.removeCallbacks(hidePausedMusic)
                if (!wasPlaying) musicDismissed = false
                musicShown = true
            }
            wasPlaying -> {
                handler.removeCallbacks(hidePausedMusic)
                handler.postDelayed(hidePausedMusic, PAUSED_MUSIC_MS)
            }
        }
        refresh()
    }

    fun setTimer(t: TimerEvent?) {
        handler.removeCallbacks(endTimer)
        val left = t?.endAt?.minus(System.currentTimeMillis())
        timer = if (left != null && left <= 0) null else t
        if (timer == null) timerDismissed = null
        else if (left != null) handler.postDelayed(endTimer, left)
        refresh()
    }

    fun removeTimer(key: String) {
        if (timer?.key == key) setTimer(null)
    }

    /** Показує подію на кілька секунд. Коли острівець схований або розгорнутий, подію пропускаємо. */
    fun showTransient(e: Event) {
        probe?.invoke()
        if (_env.value.hiddenBecause(Prefs.now) != null) return
        // Панель статусів поступається подіям, решта розгорнутого не переривається.
        if (_ui.value.event == StatusEvent) _ui.value = _ui.value.copy(expanded = false)
        if (_ui.value.expanded && _ui.value.event?.id != e.id) return
        transient = e
        handler.removeCallbacks(endTransient)
        if (!_ui.value.expanded) handler.postDelayed(endTransient, TRANSIENT_MS)
        refresh()
    }

    /** Оновлює заряджання, якщо воно зараз на екрані. null означає, що зарядку від'єднано. */
    fun updateCharging(e: ChargingEvent?) {
        if (transient !is ChargingEvent) return
        handler.removeCallbacks(endTransient)
        transient = e
        if (e != null && !_ui.value.expanded) handler.postDelayed(endTransient, TRANSIENT_MS)
        refresh()
    }

    fun removeNote(key: String) {
        if ((transient as? NoteEvent)?.key == key && !_ui.value.expanded) {
            handler.removeCallbacks(endTransient)
            endTransient.run()
        }
    }

    fun expand() {
        if (_ui.value.event == null) return
        handler.removeCallbacks(endTransient)
        _ui.value = _ui.value.copy(expanded = true)
    }

    fun collapse() {
        if (!_ui.value.expanded) return
        _ui.value = _ui.value.copy(expanded = false)
        transient = null
        refresh()
    }

    fun swipeUp() {
        if (_ui.value.expanded) return collapse()
        when (val e = _ui.value.event) {
            null, StatusEvent -> return
            is MusicEvent -> musicDismissed = true
            is TimerEvent -> timerDismissed = e.key
            is ChargingEvent, is NoteEvent -> {
                handler.removeCallbacks(endTransient)
                transient = null
            }
        }
        refresh()
    }

    fun refresh() {
        val s = Prefs.now
        val lasting = timer?.takeIf { s.timer && it.key != timerDismissed }
            ?: music?.takeIf { s.music && musicShown && !musicDismissed }
        if (_env.value.hiddenBecause(s) != null) {
            handler.removeCallbacks(endTransient)
            transient = null
            _pending.value = lasting != null || s.always
            _ui.value = Ui()
            return
        }
        val event = transient ?: lasting ?: StatusEvent.takeIf { s.always }
        _pending.value = event != null
        val old = _ui.value
        _ui.value = Ui(event, old.expanded && event != null && event.id == old.event?.id)
    }
}
