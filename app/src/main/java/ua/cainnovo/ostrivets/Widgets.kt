package ua.cainnovo.ostrivets

import android.annotation.SuppressLint
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class WidgetKind(val title: String, val provider: ComponentName, val widthDp: Int, val heightDp: Int) {
    WEATHER(
        "Погода Samsung",
        ComponentName("com.sec.android.daemonapp", "com.sec.android.daemonapp.appwidget.WeatherAppWidget2x1"),
        170, 90,
    ),
    // За такого розміру віджет показує стан, час початку й рівень загрози окремими рядками.
    ALERT(
        "Тривога Віджет",
        ComponentName("se.muntian.uaalertwidget", "se.muntian.uaalertwidget.AlertWidgetProvider"),
        220, 230,
    ),
}

/**
 * Тримає чужі віджети, як це робить домашній екран, і читає з них текст.
 * Самі віджети на екрані не показуються, тож інтернет «Острівцю» не потрібен.
 */
@SuppressLint("StaticFieldLeak")
object Widgets {
    private const val HOST_ID = 7001
    private const val CRASHES = "crashes"

    /** Віджет тривоги оновлюється приблизно раз на 5 хвилин. Мовчить довше: стан невідомий. */
    private const val ALERT_FRESH_MS = 10 * 60_000L
    private const val ALERT_REFRESH_MS = 6 * 60_000L
    private const val REFRESH_GAP_MS = 60_000L

    // Не «handler»: у View є властивість з такою самою назвою, і поза екраном вона дорівнює null.
    private val mainQueue = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(Ambient())
    val state: StateFlow<Ambient> = _state
    val connected = MutableStateFlow<Set<WidgetKind>>(emptySet())
    val diagnostics = MutableStateFlow<Map<WidgetKind, String>>(emptyMap())

    /** Що сталося з віджетами, для налаштувань. */
    val notice = MutableStateFlow<String?>(null)

    private lateinit var app: Context
    private var host: Host? = null
    private val views = mutableMapOf<WidgetKind, Reader>()
    private var alert: Alert? = null
    private var alertAt: Long? = null
    private var askedAt = 0L

    private fun prefs() = app.getSharedPreferences("widgets", Context.MODE_PRIVATE)
    private fun manager() = AppWidgetManager.getInstance(app)
    fun id(kind: WidgetKind) = prefs().getInt(kind.name, 0)

    fun start(c: Context) {
        if (host != null) return
        app = c.applicationContext
        val h = Host(app)
        host = h
        // Двічі поспіль не дожили до кінця запуску: винні, найімовірніше, віджети.
        val crashes = prefs().getInt(CRASHES, 0)
        if (crashes >= 2) {
            WidgetKind.entries.forEach { detach(it) }
            prefs().edit { putInt(CRASHES, 0) }
            notice.value = "Віджети від'єднано: через них застосунок кілька разів падав."
        } else if (WidgetKind.entries.any { id(it) != 0 }) {
            guard(crashes + 1)
        }
        runCatching { h.startListening() }
        WidgetKind.entries.forEach { k ->
            val id = id(k)
            if (id != 0) {
                if (manager().getAppWidgetInfo(id) != null) show(k, id) else detach(k)
            }
        }
    }

    private val calm = Runnable { prefs().edit { putInt(CRASHES, 0) } }

    /** Лічильник скидається, якщо застосунок пропрацював з віджетами пів хвилини. */
    private fun guard(count: Int) {
        prefs().edit(commit = true) { putInt(CRASHES, count) }
        mainQueue.removeCallbacks(calm)
        mainQueue.postDelayed(calm, 30_000)
    }

    fun host(): AppWidgetHost? = host
    fun allocate(): Int = host?.allocateAppWidgetId() ?: 0
    fun discard(id: Int) {
        if (id != 0) host?.deleteAppWidgetId(id)
    }

    fun isInstalled(kind: WidgetKind) =
        runCatching { app.packageManager.getPackageInfo(kind.provider.packageName, 0) }.isSuccess

    fun bind(kind: WidgetKind, id: Int): Boolean =
        runCatching { manager().bindAppWidgetIdIfAllowed(id, kind.provider) }.getOrDefault(false)

    fun attach(kind: WidgetKind, id: Int) {
        val old = id(kind)
        if (old != 0 && old != id) discard(old)
        prefs().edit { putInt(kind.name, id) }
        notice.value = null
        guard(1)
        show(kind, id)
    }

    fun detach(kind: WidgetKind) {
        discard(id(kind))
        prefs().edit { remove(kind.name) }
        views -= kind
        connected.update { it - kind }
        diagnostics.update { it - kind }
        if (kind == WidgetKind.ALERT) {
            alert = null
            alertAt = null
        } else {
            _state.update { it.copy(weather = null) }
        }
        publish()
    }

    private fun show(kind: WidgetKind, id: Int) {
        val info = manager().getAppWidgetInfo(id) ?: return
        manager().updateAppWidgetOptions(id, Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, kind.widthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, kind.widthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, kind.heightDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, kind.heightDp)
        })
        val v = runCatching { host?.createView(app, id, info) as? Reader }.getOrElse { e ->
            notice.value = "Віджет «${kind.title}» не під'єднався: ${e.javaClass.simpleName}."
            null
        } ?: return
        v.kind = kind
        views[kind] = v
        connected.update { it + kind }
        // Збережений системою вигляд може бути давнім, тож стан тривоги чекає на справжнє оновлення.
        if (kind == WidgetKind.ALERT) alertAt = null
        read(v)
        v.live = true
        publish()
        tick()
    }

    /** Викликається раз на пів хвилини, поки телефоном користуються. */
    fun tick() {
        val v = views[WidgetKind.ALERT] ?: return
        val now = SystemClock.elapsedRealtime()
        val age = alertAt?.let { now - it }
        if ((age == null || age > ALERT_REFRESH_MS) && now - askedAt > REFRESH_GAP_MS) {
            askedAt = now
            // Дотик до цього віджета означає «оновити зараз».
            find(v, "refresh")?.let { find(v, "root")?.callOnClick() }
        }
        publish()
    }

    /** Відкриває застосунок віджета так, як це зробив би дотик на домашньому екрані. */
    fun click(kind: WidgetKind) {
        views[kind]?.let { v -> all(v).firstOrNull { it.hasOnClickListeners() }?.callOnClick() }
    }

    private fun publish() {
        val at = alertAt
        val fresh = at != null && SystemClock.elapsedRealtime() - at <= ALERT_FRESH_MS
        val shown = when {
            WidgetKind.ALERT !in connected.value -> null
            fresh -> alert
            else -> Alert(AlertState.UNKNOWN, place = alert?.place.orEmpty())
        }
        _state.update { it.copy(alert = shown) }
        Hub.refresh()
    }

    private class Host(c: Context) : AppWidgetHost(c, HOST_ID) {
        override fun onCreateView(c: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView = Reader(c)
    }

    private class Reader(c: Context) : AppWidgetHostView(c) {
        var kind: WidgetKind? = null
        var live = false

        override fun updateAppWidget(remoteViews: RemoteViews?) {
            val shown = runCatching { super.updateAppWidget(remoteViews) }
            if (!live || remoteViews == null) return
            mainQueue.post { shown.exceptionOrNull()?.let { fail(this, it) } ?: onUpdate(this) }
        }
    }

    private fun onUpdate(v: Reader) {
        if (views[v.kind] !== v) return
        if (v.kind == WidgetKind.ALERT) alertAt = SystemClock.elapsedRealtime()
        read(v)
        publish()
    }

    private fun read(v: Reader) {
        val kind = v.kind ?: return
        runCatching {
            // Віджет не на екрані, тому розміри задаємо самі: від них залежить, що він покаже.
            val d = app.resources.displayMetrics.density
            val w = (kind.widthDp * d).toInt()
            val h = (kind.heightDp * d).toInt()
            repeat(2) {
                v.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                v.layout(0, 0, w, h)
            }
            when (kind) {
                WidgetKind.ALERT -> readAlert(v)
                WidgetKind.WEATHER -> _state.update { it.copy(weather = readWeather(v, w)) }
            }
            diagnostics.update { it + (kind to describe(v)) }
        }.onFailure { fail(v, it) }
    }

    /** Чужий віджет не прочитався: погода стає «—», тривога «?». */
    private fun fail(v: Reader, e: Throwable) {
        val kind = v.kind ?: return
        if (views[kind] !== v) return
        if (kind == WidgetKind.ALERT) alert = Alert(AlertState.UNKNOWN)
        else _state.update { it.copy(weather = Weather(null, null, emptyList())) }
        diagnostics.update { it + (kind to "помилка: ${e.javaClass.simpleName}: ${e.message}") }
        publish()
    }

    private fun readAlert(v: Reader) {
        fun text(name: String) = (find(v, name) as? TextView)?.text?.toString().orEmpty()
        val since = text("since")
        val next = Alert.parse(text("title"), since, text("second"), text("city"))
        val old = alert
        // Під час оновлення віджет ненадовго пише «Оновлення…» замість часу: лишаємо попередній.
        alert = if (next.since == null && old?.state == next.state && since.trimEnd().endsWith("…")) {
            old.copy(place = next.place)
        } else {
            next
        }
    }

    private val degrees = Regex("""[-−–]?\d{1,2}\s?°""")

    private fun readWeather(v: Reader, width: Int): Weather {
        val shown = all(v).filter { it.isVisibleIn(v) }
        val texts = shown.filterIsInstance<TextView>().filter { !it.text.isNullOrBlank() }
        val main = texts.filter { degrees.matches(it.text.toString().trim().trimEnd('C', 'F')) }
            .maxByOrNull { it.textSize }
        val temp = main?.text?.toString()?.trim()
            ?: shown.firstNotNullOfOrNull { x -> x.contentDescription?.let { degrees.find(it)?.value } }
        val icon = shown.filterIsInstance<ImageView>()
            .filter { it.drawable != null && it.width in 1..(width * 6 / 10) && it.height > 0 }
            .filterNot { x -> name(x).let { "bg" in it || "background" in it || "refresh" in it || "setting" in it } }
            .maxByOrNull { it.width * it.height }
        return Weather(
            temp = temp?.replace(" ", ""),
            icon = icon?.let { x ->
                Bitmap.createBitmap(x.width, x.height, Bitmap.Config.ARGB_8888).also { x.draw(Canvas(it)) }
            },
            // Стан погоди віджет не пише, а лише озвучує в описі значка.
            details = (listOfNotNull(icon?.contentDescription?.toString()) +
                texts.filter { it !== main }.map { it.text.toString() })
                .map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(3),
        )
    }

    // ---------- Дерево віджета ----------

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun name(v: View): String =
        runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("-")

    private fun find(v: View, name: String): View? = all(v).firstOrNull { name(it) == name }

    private fun View.isVisibleIn(root: View): Boolean {
        var x: View? = this
        while (x != null && x !== root) {
            if (x.visibility != View.VISIBLE) return false
            x = x.parent as? View
        }
        return true
    }

    private fun describe(root: Reader): String = all(root).drop(1).mapNotNull { x ->
        val text = (x as? TextView)?.text?.toString()
        val said = x.contentDescription?.toString()
        if (text == null && said == null && x !is ImageView) return@mapNotNull null
        buildString {
            append("${x.javaClass.simpleName} ${name(x)} ${x.width}x${x.height}")
            if (!x.isVisibleIn(root)) append(" схований")
            text?.let { append(" text=$it") }
            said?.let { append(" desc=$it") }
        }
    }.take(40).joinToString("\n").ifEmpty { "порожньо" }
}
