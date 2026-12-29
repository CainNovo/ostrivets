package ua.cainnovo.ostrivets

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [second]: ще одна подія, стоїть кружечком поруч. [short]: подія зникне сама за кілька секунд.
 */
data class Ui(
    val event: Event? = null,
    val expanded: Boolean = false,
    val second: Event? = null,
    val short: Boolean = false,
) {
    /** Чи стоїть поруч значок тривоги. */
    fun badge(s: Settings, around: Ambient): Boolean =
        around.alarm && event !is AmbientEvent && (event as? BriefEvent)?.kind != BriefKind.ALERT &&
            // Поруч із числом сповіщень значок читався б як кількість тривог.
            (event as? NotesEvent)?.let { it.notes.size > 1 } != true &&
            (event == StatusEvent || s.badgeAlways)
}

/** Умови екрана. Острівець видно, лише коли [hiddenBecause] дорівнює null. */
data class Env(
    val running: Boolean = false,
    val screenOn: Boolean = false,
    val locked: Boolean = false,
    val landscape: Boolean = false,
    val fullscreen: Boolean = false,
    /** Відкритий застосунок. */
    val app: String? = null,
    val kind: AppKind = AppKind.OTHER,
) {
    /** Гра, фото, відео на весь екран або застосунок, де людина сама сховала острівець. */
    fun hidingApp(s: Settings): Boolean = s.hideIn[app] ?: when (kind) {
        AppKind.GAME, AppKind.PHOTO -> true
        AppKind.VIDEO -> fullscreen || landscape
        AppKind.OTHER -> false
    }

    fun hiddenBecause(s: Settings): String? = when {
        !running -> "службу не ввімкнено"
        locked -> "екран заблоковано"
        hidingApp(s) -> "відкрито гру, фото, відео або застосунок, де острівець ховається"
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
    private const val ASK = "ask"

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

    val claudeDiagnostics = MutableStateFlow<List<String>>(emptyList())

    /** Робота Duet і голосовий режим, поки тривають. */
    private val assistants = linkedMapOf<String, AssistantEvent>()
    private val assistantsDismissed = mutableSetOf<String>()

    /** Відкрито повідомлення Claude: після нього до інших сповіщень не переходимо. */
    private var assistantOpen = false

    /** Відкрито поле запитання. */
    private var asking = false

    /** Недописане запитання. */
    var question = ""

    fun setAssistant(e: AssistantEvent) {
        assistants[e.note.key] = e
        refresh()
    }

    fun removeAssistant(key: String) {
        liveDismissed -= key
        if (assistants.remove(key) != null) refresh()
    }

    fun openAsk() {
        if (_ui.value.event == null || _ui.value.expanded) return
        handler.removeCallbacks(endTransient)
        transient = null
        asking = true
        _reply.value = ASK
        refresh()
        if (_ui.value.event == AskEvent) _ui.value = _ui.value.copy(expanded = true)
    }

    private var upload: UploadEvent? = null
    private var uploadDismissed = false

    val inCall get() = live.values.any { it.kind == LiveKind.CALL || it.kind == LiveKind.INCOMING }

    fun setUpload(e: UploadEvent?) {
        if (e == upload) return
        if (upload == null) chosen = null
        // Приховане лишається прихованим, доки не скінчиться саме ця передача.
        if (e == null) uploadDismissed = false
        upload = e
        refresh()
    }

    fun dismissUpload(e: UploadEvent) {
        dismiss(e)
        _ui.value = _ui.value.copy(expanded = false)
        refresh()
    }

    /** Подія календаря, яку час показувати. */
    var meeting: MeetingEvent? = null
        private set
    val meetingsDismissed = MutableStateFlow<Set<String>>(emptySet())

    fun setMeeting(e: MeetingEvent?) {
        if (e == meeting) return
        // Подію перенесли або скасували, поки вона на екрані.
        if (transient is MeetingEvent) transient = e
        meeting = e
        refresh()
    }

    fun dismissMeeting(e: MeetingEvent) {
        meetingsDismissed.value += e.id
        if (transient is MeetingEvent) transient = null
        if (meeting?.id == e.id) meeting = null
        _ui.value = _ui.value.copy(expanded = false)
        refresh()
    }

    /** Короткі події, які не можна загубити: чекають, доки острівець стане видимим. */
    private val _waiting = MutableStateFlow<Set<BriefKind>>(emptySet())
    val waiting: StateFlow<Set<BriefKind>> = _waiting

    fun setWaiting(kind: BriefKind, on: Boolean) {
        val next = if (on) _waiting.value + kind else _waiting.value - kind
        if (next == _waiting.value) return
        _waiting.value = next
        refresh()
    }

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

    fun setLive(e: LiveEvent) {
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
        assistants.clear()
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
            is AssistantEvent -> if (e.kind.live) liveDismissed += e.note.key else assistantsDismissed += e.version
            is UploadEvent -> {
                e.note?.let { liveDismissed += it.key }
                if (upload?.pkg == e.pkg) uploadDismissed = true
            }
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
            val shown = if (!s.live) emptyList() else live.values.filter {
                it.key !in liveDismissed && (it.pkg !in s.blocked || it.kind == LiveKind.INCOMING)
            }
            val (moving, rest) = shown.partition { it.kind == LiveKind.PROGRESS && it.up != null }
            addAll(rest)
            moving.groupBy { it.pkg }.values.forEach { list ->
                list.forEachIndexed { i, note -> add(UploadEvent.of(note, upload, i)) }
            }
            upload?.takeIf { u ->
                !uploadDismissed && moving.none { it.pkg == u.pkg } &&
                    live.values.none { it.pkg == u.pkg && it.up != null && it.key in liveDismissed }
            }?.let(::add)
            if (s.claude) addAll(
                notes.filter { it.assist != null && it.pkg !in s.blocked }.map { AssistantEvent(it, it.assist!!) }
                    .filter { it.version !in assistantsDismissed }
            )
            if (s.claudeLive) addAll(
                assistants.values.filter { it.note.key !in liveDismissed && it.note.pkg !in s.blocked }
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
        if (asking) return collapse()
        _reply.value = null
    }

    fun viewNote(key: String) {
        if (!notesOpen || viewed == key) return
        viewed = key
        refresh()
    }

    private fun shownNotes(s: Settings): List<NoteEvent> {
        if (assistantOpen) return notes.filter { it.key == viewed && it.assist != null }
        return if (s.notes) notes.filter { it.pkg !in s.blocked && !(s.claude && it.assist != null) } else emptyList()
    }

    /** Показує подію на кілька секунд. Коли острівець схований або розгорнутий, подію пропускаємо й повертаємо false. */
    fun showTransient(e: Event): Boolean {
        probe?.invoke()
        if (_env.value.hiddenBecause(Prefs.now) != null) return false
        if (e is BriefEvent && _ui.value.expanded && _ui.value.event?.id != e.id) return false
        // Кілька секунд, поки показано початок чи відбій тривоги, решта її не витісняє.
        if ((transient as? BriefEvent)?.kind == BriefKind.ALERT && (e as? BriefEvent)?.kind != BriefKind.ALERT) return false
        // Панель статусів поступається подіям, решта розгорнутого не переривається.
        if (_ui.value.event.let { it == StatusEvent || it is AmbientEvent }) {
            _ui.value = _ui.value.copy(expanded = false)
        }
        if (_ui.value.expanded && _ui.value.event?.id != e.id) return false
        transient = e
        handler.removeCallbacks(endTransient)
        if (!_ui.value.expanded) handler.postDelayed(endTransient, TRANSIENT_MS)
        refresh()
        return true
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
        val shown = (transient as? NoteEvent)?.key ?: (transient as? AssistantEvent)?.note?.key
        if (shown == key && !_ui.value.expanded) {
            handler.removeCallbacks(endTransient)
            endTransient.run()
        }
    }

    fun expand() {
        val e = _ui.value.event ?: return
        handler.removeCallbacks(endTransient)
        if (e is AssistantEvent && !e.kind.live && notes.any { it.key == e.note.key }) {
            assistantOpen = true
            viewed = e.note.key
        }
        val key = (e as? NoteEvent)?.key ?: (e as? AssistantEvent)?.note?.key ?: (e as? NotesEvent)?.notes?.firstOrNull()?.key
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
        assistantOpen = false
        asking = false
        refresh()
    }

    fun swipeUp() {
        if (_ui.value.expanded) return collapse()
        when (val e = _ui.value.event) {
            null, StatusEvent, AskEvent, is AmbientEvent -> return
            is MusicEvent, is TimerEvent, is UploadEvent -> dismiss(e)
            is LiveEvent -> if (e === transient) transient = null else dismiss(e)
            is NotesEvent -> notesDismissed = true
            is MeetingEvent -> return dismissMeeting(e)
            is AssistantEvent -> {
                transient = null
                dismiss(e)
            }
            is ChargingEvent, is NoteEvent, is BriefEvent -> {
                handler.removeCallbacks(endTransient)
                transient = null
            }
        }
        refresh()
    }

    /** Повідомлення Claude, яке зараз розгорнуто: кружечком його не повторюємо. */
    private fun Event.isOpenNote() = assistantOpen && (this as? AssistantEvent)?.note?.key == viewed

    fun refresh() {
        val s = Prefs.now
        val lasting = lasting(s)
        val list = shownNotes(s)
        val around = Widgets.state.value
        val ambient = AmbientEvent(around).takeIf { around.connected }
        val idle = meeting ?: when (s.idle) {
            Idle.STATUS -> StatusEvent
            Idle.NOTES -> if (list.isEmpty() || notesDismissed) ambient else NotesEvent(list, viewed)
            // Тривогу видно навіть тоді, коли решту вимкнено.
            Idle.NOTHING -> ambient.takeIf { around.alarm }
        }
        if (_env.value.hiddenBecause(s) != null) {
            notesOpen = false
            assistantOpen = false
            asking = false
            _reply.value = null
            handler.removeCallbacks(endTransient)
            transient = null
            _pending.value = lasting.isNotEmpty() || idle != null || _waiting.value.isNotEmpty()
            // У грі чи відео видно лише вхідний дзвінок.
            val env = _env.value
            val call = lasting.find { (it as? LiveEvent)?.kind == LiveKind.INCOMING }
                ?.takeIf { env.running && !env.locked && env.hidingApp(s) }
            val old = _ui.value
            _ui.value = Ui(call, old.expanded && call != null && call.id == old.event?.id)
            return
        }
        if (list.isEmpty()) {
            notesOpen = false
            assistantOpen = false
        }
        val incoming = lasting.find { (it as? LiveEvent)?.kind == LiveKind.INCOMING }
        val order = listOfNotNull(
            incoming,
            if (asking) AskEvent else null,
            transient,
            if (notesOpen) NotesEvent(list, viewed) else null,
        ) + (lasting - setOfNotNull(incoming))
        val event = order.firstOrNull() ?: idle
        // Кружечком стоїть лише те, що триває: дві короткі події поруч нічого не дають.
        val second = order.drop(1).firstOrNull { it in lasting && it.id != event?.id && !(notesOpen && it.isOpenNote()) }
        if (event != AskEvent) asking = false
        _pending.value = event != null || _waiting.value.isNotEmpty()
        val old = _ui.value
        if (!asking && (!notesOpen || list.none { it.key == _reply.value })) _reply.value = null
        _ui.value = Ui(
            event, old.expanded && event != null && event.id == old.event?.id, second,
            short = event != null && event === transient,
        )
    }
}
