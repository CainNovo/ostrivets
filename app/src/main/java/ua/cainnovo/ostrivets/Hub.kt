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
    private var notes: List<NoteEvent> = emptyList()
    private var notesDismissed = false

    /** Поки сповіщення гортають, музика чи таймер їх не витісняють. */
    private var notesOpen = false
    private var viewed: String? = null

    /** Сповіщення, на яке зараз пишуть відповідь. */
    private val _reply = MutableStateFlow<String?>(null)
    val reply: StateFlow<String?> = _reply

    /** Недописані відповіді: живуть, доки сповіщення є в шторці. */
    val drafts = mutableMapOf<String, String>()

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

    /** Усе, що можна змахнути зі шторки, найновіше спочатку. [arrived]: з'явилося нове. */
    fun setNotes(list: List<NoteEvent>, arrived: Boolean) {
        notes = list
        drafts.keys.retainAll(list.map { it.key }.toSet())
        if (arrived) notesDismissed = false
        refresh()
    }

    fun startReply(key: String) {
        if (_ui.value.expanded && notesOpen) _reply.value = key
    }

    fun endReply() {
        _reply.value = null
    }

    fun viewNote(key: String) {
        if (!notesOpen || viewed == key) return
        viewed = key
        refresh()
    }

    private fun shownNotes(s: Settings) =
        if (s.notes) notes.filter { it.pkg !in s.blocked } else emptyList()

    /** Показує подію на кілька секунд. Коли острівець схований або розгорнутий, подію пропускаємо. */
    fun showTransient(e: Event) {
        probe?.invoke()
        if (_env.value.hiddenBecause(Prefs.now) != null) return
        // Панель статусів поступається подіям, решта розгорнутого не переривається.
        if (_ui.value.event.let { it == StatusEvent || it is AmbientEvent }) {
            _ui.value = _ui.value.copy(expanded = false)
        }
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
        val e = _ui.value.event ?: return
        handler.removeCallbacks(endTransient)
        val key = (e as? NoteEvent)?.key ?: (e as? NotesEvent)?.notes?.firstOrNull()?.key
        if (key != null && shownNotes(Prefs.now).any { it.key == key }) {
            // Від одного сповіщення можна гортати до інших.
            transient = null
            notesOpen = true
            viewed = key
            _ui.value = Ui(NotesEvent(shownNotes(Prefs.now), key), expanded = true)
            return
        }
        _ui.value = _ui.value.copy(expanded = true)
    }

    fun collapse() {
        if (!_ui.value.expanded) return
        _ui.value = _ui.value.copy(expanded = false)
        transient = null
        notesOpen = false
        refresh()
    }

    fun swipeUp() {
        if (_ui.value.expanded) return collapse()
        when (val e = _ui.value.event) {
            null, StatusEvent, is AmbientEvent -> return
            is MusicEvent -> musicDismissed = true
            is TimerEvent -> timerDismissed = e.key
            is NotesEvent -> notesDismissed = true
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
        val list = shownNotes(s)
        val around = Widgets.state.value
        val ambient = AmbientEvent(around).takeIf { around.connected }
        val idle = when (s.idle) {
            Idle.STATUS -> StatusEvent
            Idle.NOTES -> if (list.isEmpty() || notesDismissed) ambient else NotesEvent(list, viewed)
            // Тривогу видно навіть тоді, коли решту вимкнено.
            Idle.NOTHING -> ambient.takeIf { around.alarm }
        }
        if (_env.value.hiddenBecause(s) != null) {
            notesOpen = false
            _reply.value = null
            handler.removeCallbacks(endTransient)
            transient = null
            _pending.value = (lasting ?: idle) != null
            _ui.value = Ui()
            return
        }
        if (list.isEmpty()) notesOpen = false
        val event = transient
            ?: (if (notesOpen) NotesEvent(list, viewed) else null)
            ?: lasting
            ?: idle
        _pending.value = event != null
        val old = _ui.value
        if (!notesOpen || list.none { it.key == _reply.value }) _reply.value = null
        _ui.value = Ui(event, old.expanded && event != null && event.id == old.event?.id)
    }
}
