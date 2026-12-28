package ua.cainnovo.ostrivets

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [second]: ще одна подія, стоїть кружечком поруч. */
data class Ui(val event: Event? = null, val expanded: Boolean = false, val second: Event? = null)

/** Умови екрана. Острівець видно, лише коли [hiddenBecause] дорівнює null. */
data class Env(
    val running: Boolean = false,
    val screenOn: Boolean = false,
    val locked: Boolean = false,
    val landscape: Boolean = false,
    val fullscreen: Boolean = false,
    /** Острівець на мить сховано, щоб не потрапив у знімок екрана. */
    val shooting: Boolean = false,
) {
    fun hiddenBecause(s: Settings): String? = when {
        !running -> "службу не ввімкнено"
        shooting -> "знімок екрана"
        locked -> "екран заблоковано"
        landscape -> "горизонтальне положення"
        fullscreen && s.hideFullscreen -> "повноекранний режим"
        else -> null
    }
}

/**
 * Єдине місце, де вирішується, що показувати.
 * Порядок: вхідний дзвінок, тимчасова подія (сповіщення, заряджання), навігація, дзвінок,
 * таймер, прогрес, музика. Дві найважливіші видно одночасно.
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

    /** Відкрито панель швидких дій. */
    private var quick = false

    /** Системні дії служби: знімок, розділений екран, блокування. */
    var perform: ((Int) -> Unit)? = null
    private val live = linkedMapOf<String, LiveEvent>()
    private val liveDismissed = mutableSetOf<String>()

    /** Подія, яку людина сама поставила головною дотиком до кружечка. */
    private var chosen: String? = null

    /** Що пишуть застосунки в постійних сповіщеннях, лише в пам'яті: для перевірки. */
    val liveDiagnostics = MutableStateFlow<Map<String, String>>(emptyMap())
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
        val old = timer?.key
        timer = if (left != null && left <= 0) null else t
        if (t != null && t.key != old) chosen = null
        if (timer == null) timerDismissed = null
        else if (left != null) handler.postDelayed(endTimer, left)
        refresh()
    }

    fun openQuick() {
        if (_ui.value.event == null || _ui.value.expanded) return
        handler.removeCallbacks(endTransient)
        transient = null
        quick = true
        refresh()
        if (_ui.value.event == QuickEvent) _ui.value = _ui.value.copy(expanded = true)
    }

    fun global(action: Int) {
        collapse()
        handler.postDelayed({ perform?.invoke(action) }, 350)
    }

    fun screenshot() {
        collapse()
        setEnv { it.copy(shooting = true) }
        handler.postDelayed({ perform?.invoke(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }, 750)
        handler.postDelayed({ setEnv { it.copy(shooting = false) } }, 1_600)
    }

    private fun rule(s: Settings) = s.rules[Apps.current.value] ?: Rule.NORMAL

    fun setLive(e: LiveEvent) {
        if (e.kind == LiveKind.INCOMING) quick = false
        val old = live.put(e.key, e)
        if (old == null) chosen = null
        val shown = _ui.value
        // Відповіли на дзвінок: велике вікно з кнопками більше не потрібне.
        if (old?.kind == LiveKind.INCOMING && e.kind != LiveKind.INCOMING && shown.event?.id == e.id) {
            _ui.value = shown.copy(expanded = false)
        }
        refresh()
        if (e.kind == LiveKind.INCOMING && old?.kind != LiveKind.INCOMING && _ui.value.event?.id == e.id) {
            _ui.value = _ui.value.copy(expanded = true)
        }
    }

    fun removeLive(key: String) {
        val old = live.remove(key) ?: return
        liveDismissed -= key
        refresh()
        if (old.kind == LiveKind.PROGRESS && (old.progress ?: 0f) >= 0.95f) {
            showTransient(old.copy(kind = LiveKind.DONE, key = "$key:done", text = "Готово", progress = null))
        }
    }

    fun clearLive() {
        live.clear()
        liveDismissed.clear()
        refresh()
    }

    /** Дотик до кружечка: події міняються місцями. */
    fun swap() {
        val second = _ui.value.second ?: return
        chosen = second.id
        handler.removeCallbacks(endTransient)
        transient = null
        refresh()
    }

    private fun dismiss(e: Event) {
        when (e) {
            is MusicEvent -> musicDismissed = true
            is TimerEvent -> timerDismissed = e.key
            is LiveEvent -> if (e.kind != LiveKind.INCOMING) liveDismissed += e.key
            else -> Unit
        }
    }

    fun dismissSecond() {
        _ui.value.second?.let(::dismiss)
        refresh()
    }

    /** Усе, що триває, за важливістю. Вибране людиною стоїть першим. */
    private fun lasting(s: Settings): List<Event> {
        val all = buildList {
            if (s.live) addAll(
                live.values.filter { it.key !in liveDismissed && (it.pkg !in s.blocked || it.kind == LiveKind.INCOMING) }
            )
            timer?.takeIf { s.timer && it.key != timerDismissed }?.let(::add)
            music?.takeIf { s.music && musicShown && !musicDismissed }?.let(::add)
        }.sortedBy { LiveText.rank(it) }
        val first = all.find { it.id == chosen }
        if (first == null) chosen = null
        return if (first == null) all else listOf(first) + (all - first)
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
        if (_env.value.hiddenBecause(Prefs.now) != null || rule(Prefs.now) != Rule.NORMAL) return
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
            _ui.value = Ui(NotesEvent(shownNotes(Prefs.now), key), expanded = true, second = _ui.value.second)
            return
        }
        _ui.value = _ui.value.copy(expanded = true)
    }

    fun collapse() {
        if (!_ui.value.expanded) return
        _ui.value = _ui.value.copy(expanded = false)
        transient = null
        notesOpen = false
        quick = false
        refresh()
    }

    fun swipeUp() {
        if (_ui.value.expanded) return collapse()
        when (val e = _ui.value.event) {
            null, StatusEvent, QuickEvent, is AmbientEvent -> return
            is MusicEvent, is TimerEvent -> dismiss(e)
            is LiveEvent -> if (e === transient) transient = null else dismiss(e)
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
        val rule = rule(s)
        val lasting = lasting(s).filter { e ->
            when (rule) {
                Rule.NORMAL -> true
                Rule.IMPORTANT -> e is TimerEvent || e is LiveEvent && LiveText.rank(e) <= 2
                // Вхідний дзвінок видно завжди: спливні вікна телефона можуть бути вимкнені.
                Rule.HIDE -> (e as? LiveEvent)?.kind == LiveKind.INCOMING
            }
        }
        val list = shownNotes(s)
        val around = Widgets.state.value
        val ambient = AmbientEvent(around).takeIf { around.connected }
        val idle = if (rule != Rule.NORMAL) {
            AmbientEvent(Ambient(alert = around.alert)).takeIf { around.alarm }
        } else when (s.idle) {
            Idle.STATUS -> StatusEvent
            Idle.NOTES -> if (list.isEmpty() || notesDismissed) ambient else NotesEvent(list, viewed)
            // Тривогу видно навіть тоді, коли решту вимкнено.
            Idle.NOTHING -> ambient.takeIf { around.alarm }
        }
        if (_env.value.hiddenBecause(s) != null) {
            notesOpen = false
            quick = false
            _reply.value = null
            handler.removeCallbacks(endTransient)
            transient = null
            _pending.value = lasting.isNotEmpty() || idle != null
            _ui.value = Ui()
            return
        }
        if (list.isEmpty()) notesOpen = false
        val incoming = lasting.find { (it as? LiveEvent)?.kind == LiveKind.INCOMING }
        val order = listOfNotNull(
            incoming,
            if (quick) QuickEvent else null,
            transient,
            if (notesOpen) NotesEvent(list, viewed) else null,
        ) + (lasting - setOfNotNull(incoming))
        val event = order.firstOrNull() ?: idle
        // Кружечком стоїть лише те, що триває: дві короткі події поруч нічого не дають.
        val second = order.drop(1).firstOrNull { it in lasting }
        _pending.value = event != null
        val old = _ui.value
        if (!notesOpen || list.none { it.key == _reply.value }) _reply.value = null
        _ui.value = Ui(event, old.expanded && event != null && event.id == old.event?.id, second)
    }
}
