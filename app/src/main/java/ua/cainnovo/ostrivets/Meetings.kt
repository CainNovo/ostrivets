package ua.cainnovo.ostrivets

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Подія календаря, яка скоро почнеться або щойно почалася. */
data class MeetingEvent(
    val eventId: Long,
    val begin: Long,
    val end: Long,
    val title: String,
    val place: String = "",
    /** Посилання на відеозустріч. */
    val link: String? = null,
) : Event {
    override val id get() = "meeting:$eventId:$begin"
}

object Meetings {
    /** Скільки після початку ще видно «зараз». */
    const val AFTER_MS = 5 * 60_000L

    private fun MeetingEvent.hidesAt() = begin + AFTER_MS

    /** Найближча подія, яку вже час показувати. */
    fun current(all: List<MeetingEvent>, now: Long, leadMs: Long, dismissed: Set<String>): MeetingEvent? =
        all.filter { it.id !in dismissed && now >= it.begin - leadMs && now < it.hidesAt() }.minByOrNull { it.begin }

    /** Коли наступного разу щось зміниться. */
    fun nextChange(all: List<MeetingEvent>, now: Long, leadMs: Long): Long? =
        all.flatMap { listOf(it.begin - leadMs, it.hidesAt()) }.filter { it > now }.minOrNull()

    fun left(begin: Long, now: Long): String =
        if (now >= begin) "зараз" else "${(begin - now + 59_999) / 60_000} хв"

    // Адреса сервісу має стояти саме на місці сайту, щоб схоже посилання не видавало себе за зустріч.
    private val links = Regex(
        """https://(?:[\w-]+\.)*(?:meet\.google\.com/|zoom\.(?:us|com)/(?:j|my|w|s)/|""" +
            """teams\.microsoft\.com/(?:l/meetup-join|meet)/|teams\.live\.com/meet/)[^\s"'<>\]]+""",
        RegexOption.IGNORE_CASE,
    )

    fun link(vararg texts: String?): String? = texts.firstNotNullOfOrNull { t ->
        t?.let { links.find(it.replace("&amp;", "&"))?.value?.trimEnd('.', ',', ';', ')') }
    }

    fun granted(c: Context) =
        c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Видимі календарі телефона: номер і назва. */
    fun calendars(c: Context): List<Pair<String, String>> = runCatching {
        c.contentResolver.query(
            Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME),
            "${Calendars.VISIBLE} = 1", null, Calendars.CALENDAR_DISPLAY_NAME,
        )?.use { q ->
            buildList {
                while (q.moveToNext()) {
                    val name = q.getString(1).orEmpty()
                    val account = q.getString(2).orEmpty()
                    add(q.getString(0) to if (name == account || account.isBlank()) name else "$name ($account)")
                }
            }
        }
    }.getOrNull().orEmpty()

    fun load(c: Context, now: Long, hidden: Set<String>): List<MeetingEvent> = runCatching {
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now - AFTER_MS)
            ContentUris.appendId(it, now + 24 * 3_600_000L)
        }.build()
        c.contentResolver.query(
            uri,
            arrayOf(
                Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.EVENT_LOCATION,
                Instances.DESCRIPTION, Instances.CALENDAR_ID, Instances.SELF_ATTENDEE_STATUS, Instances.STATUS,
            ),
            "${Instances.VISIBLE} = 1 AND ${Instances.ALL_DAY} = 0", null, "${Instances.BEGIN} ASC",
        )?.use { q ->
            buildList {
                while (q.moveToNext()) {
                    if (q.getString(6) in hidden) continue
                    if (q.getInt(7) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    if (!q.isNull(8) && q.getInt(8) == CalendarContract.Events.STATUS_CANCELED) continue
                    val where = q.getString(4).orEmpty().trim()
                    add(
                        MeetingEvent(
                            q.getLong(0), q.getLong(1), q.getLong(2),
                            q.getString(3)?.trim().orEmpty().ifEmpty { "Без назви" },
                            where.takeUnless { "://" in it }.orEmpty(), link(where, q.getString(5)),
                        )
                    )
                }
            }
        }
    }.getOrNull().orEmpty().distinctBy { it.title to it.begin }
}

/** Стежить за найближчою подією, лише поки екран увімкнено. */
class MeetingWatcher(private val c: Context, private val scope: CoroutineScope) {
    private data class Wish(val on: Boolean, val leadMs: Long, val hidden: Set<String>)

    private val changes = MutableStateFlow(0)
    private val announced = mutableSetOf<String>()
    private var watching = false
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            changes.value++
        }
    }

    fun start() {
        scope.launch {
            combine(
                changes, Hub.env.map { it.screenOn }.distinctUntilChanged(), Hub.meetingsDismissed,
                Prefs.flow.map { Wish(it.calendar, it.calendarLead * 60_000L, it.calendarsHidden) }.distinctUntilChanged(),
            ) { _, screenOn, dismissed, wish -> Triple(screenOn, dismissed, wish) }
                .collectLatest { (screenOn, dismissed, wish) ->
                    if (!wish.on || !Meetings.granted(c)) return@collectLatest show(null)
                    if (!screenOn) return@collectLatest
                    observe()
                    // Синхронізація міняє календар кілька разів поспіль.
                    delay(300)
                    while (true) {
                        val all = withContext(Dispatchers.IO) {
                            Meetings.load(c, System.currentTimeMillis(), wish.hidden)
                        }
                        val now = System.currentTimeMillis()
                        show(Meetings.current(all, now, wish.leadMs, dismissed))
                        val next = Meetings.nextChange(all, now, wish.leadMs) ?: Long.MAX_VALUE
                        delay((next - now).coerceIn(500, RELOAD_MS))
                    }
                }
        }
    }

    private fun observe() {
        if (watching) return
        watching = runCatching {
            c.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        }.isSuccess
    }

    private fun show(e: MeetingEvent?) {
        Hub.setMeeting(e)
        if (e == null) Hub.setWaiting(BriefKind.MEETING, false)
        else if (announced.add(e.id)) Hub.setWaiting(BriefKind.MEETING, true)
    }

    fun stop() {
        if (watching) c.contentResolver.unregisterContentObserver(observer)
        watching = false
        Hub.setMeeting(null)
    }

    private companion object {
        const val RELOAD_MS = 30 * 60_000L
    }
}
