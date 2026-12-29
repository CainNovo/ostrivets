package ua.cainnovo.ostrivets

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var access by mutableStateOf(Access())
    private var watching: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Prefs.load(this)
        Widgets.start(this)
        setContent {
            val dark = isSystemInDarkTheme()
            val c = LocalContext.current
            MaterialTheme(if (dark) dynamicDarkColorScheme(c) else dynamicLightColorScheme(c)) {
                Surface(Modifier.fillMaxSize()) {
                    var page by rememberSaveable { mutableStateOf(Page.HOME) }
                    BackHandler(page != Page.HOME) { page = page.parent }
                    // Кожен розділ починається згори.
                    key(page) {
                        if (page == Page.APPS) AppsScreen { page = page.parent }
                        else if (page == Page.UPLOAD) UploadAppsScreen { page = page.parent }
                        else MainScreen(access, ::connect, ::configure, page) { page = it }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        access = Access.read(this)
        // Поки налаштування відкриті, напис угорі має показувати справжній стан.
        watching = lifecycleScope.launch {
            while (true) {
                Hub.probe?.invoke()
                delay(1_000)
            }
        }
    }

    /** Крок 1: дозвіл на віджет. Система питає його один раз. */
    private fun connect(kind: WidgetKind) {
        if (!Widgets.isInstalled(kind)) {
            toast("Спершу встанови «${kind.title}»")
            return
        }
        val id = Widgets.allocate()
        joining = Joining(kind, id, isNew = true)
        if (Widgets.bind(kind, id)) return afterBind()
        runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, kind.provider),
                BIND,
            )
        }.onFailure { cancelJoining("Телефон не дозволив під'єднати віджет") }
    }

    /** Крок 2: для тривоги треба вибрати громаду. */
    private fun afterBind() {
        val j = joining ?: return
        if (j.kind == WidgetKind.ALERT) openConfig(j) else finishJoining()
    }

    private fun configure(kind: WidgetKind) {
        openConfig(Joining(kind, Widgets.id(kind), isNew = false).also { joining = it })
    }

    private fun openConfig(j: Joining) {
        runCatching {
            Widgets.host()!!.startAppWidgetConfigureActivityForResult(this, j.id, 0, CONFIGURE, null)
        }.onFailure { cancelJoining("Не вдалося відкрити вибір громади") }
    }

    private fun finishJoining() {
        joining?.let { Widgets.attach(it.kind, it.id) }
        joining = null
    }

    private fun cancelJoining(message: String?) {
        joining?.let { if (it.isNew) Widgets.discard(it.id) }
        joining = null
        message?.let(::toast)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    @Deprecated("Вибір громади в віджеті працює лише через цей виклик")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            BIND -> if (resultCode == RESULT_OK) afterBind() else cancelJoining(null)
            CONFIGURE -> if (resultCode == RESULT_OK) finishJoining() else cancelJoining(null)
        }
    }

    private data class Joining(val kind: WidgetKind, val id: Int, val isNew: Boolean)

    private companion object {
        const val BIND = 1
        const val CONFIGURE = 2
        var joining: Joining? = null
    }

    override fun onPause() {
        watching?.cancel()
        super.onPause()
    }
}

/** Розділи налаштувань. */
enum class Page(val title: String) {
    HOME("Острівець"), PERMISSIONS("Дозволи"), NOTES("Сповіщення"), EVENTS("Події"),
    IDLE("Коли немає подій"), LOOK("Вигляд"), CHECK("Діагностика"), APPS("Застосунки"), UPLOAD("Надсилання й завантаження"), CLAUDE("Claude і Duet");

    val parent
        get() = when (this) {
            APPS -> NOTES
            UPLOAD -> EVENTS
            else -> HOME
        }
}

data class Access(
    val notifications: Boolean = false,
    val accessibility: Boolean = false,
    val battery: Boolean = false,
    /** Потрібен лише для календаря, тому в загальний список не входить. */
    val calendar: Boolean = false,
) {
    val all get() = notifications && accessibility && battery

    companion object {
        fun read(c: Context): Access {
            val island = ComponentName(c, IslandService::class.java)
            val enabled = SystemSettings.Secure
                .getString(c.contentResolver, SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == island }
            return Access(
                notifications = c.getSystemService(NotificationManager::class.java)
                    .isNotificationListenerAccessGranted(ComponentName(c, NotifService::class.java)),
                accessibility = enabled,
                battery = c.getSystemService(PowerManager::class.java)
                    .isIgnoringBatteryOptimizations(c.packageName),
                calendar = Meetings.granted(c),
            )
        }
    }
}

private fun Context.go(action: String, uri: Uri? = null, extras: Intent.() -> Unit = {}) {
    runCatching { startActivity(Intent(action, uri).apply(extras)) }
        .onFailure { runCatching { startActivity(Intent(SystemSettings.ACTION_SETTINGS)) } }
}

@SuppressLint("BatteryLife")
@Composable
private fun Permissions(access: Access) {
    val c = LocalContext.current
    val pkgUri = Uri.fromParts("package", c.packageName, null)
    Section("Дозволи") {
        Step("1. Доступ до сповіщень", access.notifications) {
            c.go(SystemSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS) {
                putExtra(
                    SystemSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(c, NotifService::class.java).flattenToString(),
                )
            }
        }
        Step("2. Спеціальні можливості", access.accessibility) {
            c.go(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)
        }
        Step("3. Робота без обмежень батареї", access.battery) {
            c.go(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
        }
        if (!access.notifications || !access.accessibility) {
            Hint(
                "Якщо перемикач сірий: відкрий відомості про застосунок, натисни ⋮ угорі " +
                    "й вибери «Дозволити обмежені налаштування»."
            )
            TextButton({ c.go(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri) }) {
                Text("Відомості про застосунок")
            }
        }
    }
}

@Composable
private fun MainScreen(
    access: Access,
    connect: (WidgetKind) -> Unit,
    configure: (WidgetKind) -> Unit,
    page: Page,
    open: (Page) -> Unit,
) {
    val c = LocalContext.current
    val s by Prefs.flow.collectAsState()
    val env by Hub.env.collectAsState()
    val notice by Widgets.notice.collectAsState()
    val joined by Widgets.connected.collectAsState()
    val widgetInfo by Widgets.diagnostics.collectAsState()
    val liveInfo by Hub.liveDiagnostics.collectAsState()
    val timerInfo by Hub.timerDiagnostics.collectAsState()
    fun set(change: (Settings) -> Settings) = Prefs.update(c, change)
    var sampleBlocked by remember { mutableStateOf(false) }
    if (sampleBlocked) {
        SampleBlockedDialog(
            env, s, access,
            openAccessibility = { c.go(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS) },
            keepOnFullscreen = { set { it.copy(hideFullscreen = false) } },
            close = { sampleBlocked = false },
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (page == Page.HOME) {
            Text("Острівець", style = MaterialTheme.typography.headlineMedium)
            val why = env.hiddenBecause(s)
            Text(
                if (why == null) "Працює" else "Зараз не показується: $why",
                color = if (why == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        } else {
            TextButton({ open(page.parent) }) { Text("‹ Назад") }
            Text(page.title, style = MaterialTheme.typography.headlineMedium)
        }

        when (page) {
            Page.HOME -> {
                if (access.all) Card(Modifier.fillMaxWidth()) {
                    Entry(R.drawable.ic_info, "Дозволи", "Усі надано") { open(Page.PERMISSIONS) }
                } else Permissions(access)
                Card(Modifier.fillMaxWidth()) {
                    Entry(R.drawable.ic_bell, "Сповіщення", "Застосунки, приватність") { open(Page.NOTES) }
                    Entry(R.drawable.ic_bolt, "Події", "Музика, таймер, календар, заряд") { open(Page.EVENTS) }
                    Entry(R.drawable.ic_send, "Claude і Duet", "Відповіді, робота наживо, запитання") { open(Page.CLAUDE) }
                    Entry(R.drawable.ic_cloud, "Коли немає подій", "Погода й тривога, статуси") { open(Page.IDLE) }
                    Entry(R.drawable.ic_tune, "Вигляд", "Ширина, положення, вібрація") { open(Page.LOOK) }
                    Entry(R.drawable.ic_info, "Діагностика", "Перевірки, версія ${BuildConfig.VERSION_NAME}") { open(Page.CHECK) }
                }
            }
            Page.PERMISSIONS -> Permissions(access)
            Page.NOTES -> {
        Section("Сповіщення") {
            Toggle("Показувати сповіщення", s.notes) { v -> set { it.copy(notes = v) } }
            if (s.notes) {
                Toggle("Показувати текст у компактному", s.compactText) { v -> set { it.copy(compactText = v) } }
            }
            OutlinedButton({ open(Page.APPS) }, Modifier.fillMaxWidth()) { Text("Застосунки й приватність") }
        }
            }
            Page.EVENTS -> {
        Section("Які події показувати") {
            Toggle("Музика", s.music) { v -> set { it.copy(music = v) } }
            Toggle("Таймер", s.timer) { v -> set { it.copy(timer = v) } }
            Toggle("Живі події", s.live) { v -> set { it.copy(live = v) } }
            Toggle("Заряджання", s.charging) { v -> set { it.copy(charging = v) } }
            Toggle("Навушники", s.headphones) { v -> set { it.copy(headphones = v) } }
            Toggle("Режим звуку", s.soundMode) { v -> set { it.copy(soundMode = v) } }
            Toggle("Низький заряд", s.lowBattery) { v -> set { it.copy(lowBattery = v) } }
            Hint("Живі події: дзвінки, навігація, завантаження та інше, що триває.")
        }
                Section("Надсилання й завантаження") {
                    Toggle("Надсилання", s.upload) { v -> set { it.copy(upload = v) } }
                    Toggle("Завантаження", s.download) { v -> set { it.copy(download = v) } }
                    if (s.upload || s.download) {
                        OutlinedButton({ open(Page.UPLOAD) }, Modifier.fillMaxWidth()) { Text("Вибрати застосунки") }
                    }
                    Hint(
                        "Потік частинок з'являється, коли у вибраному застосунку телефон активно передає чи отримує дані. " +
                            "Рахується трафік усього телефона. Відео, яке ти дивишся, теж завантаження. " +
                            "Відсоток видно, лише якщо застосунок сам його повідомляє."
                    )
                }
                CalendarSection(access)
            }
            Page.CLAUDE -> {
                Section("Claude і Duet") {
                    Toggle("Відповіді й повідомлення", s.claude) { v -> set { it.copy(claude = v) } }
                    Toggle("Робота наживо", s.claudeLive) { v -> set { it.copy(claudeLive = v) } }
                    Toggle("Запитувати утриманням острівця", s.claudeAsk) { v -> set { it.copy(claudeAsk = v) } }
                    Hint(
                        "Непрочитане стоїть в острівці, доки не відкриєш його або не змахнеш угору. Поки щось інше на " +
                            "головному місці, воно чекає кружечком."
                    )
                    Hint(
                        "Наживо видно хід завдань Duet і голосовий режим. Утримання працює на острівці з погодою, " +
                            "кількістю сповіщень або статусами: запитання відкриється в застосунку, надсилаєш його вже там."
                    )
                    Hint(
                        "Острівець бере все зі сповіщень. У Claude мають бути ввімкнені сповіщення про готові відповіді. " +
                            "Текст можна приховати: «Сповіщення» → «Застосунки й приватність»."
                    )
                }
            }
            Page.IDLE -> {
        Section("Коли немає подій") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Idle.entries.forEach { x ->
                    FilterChip(s.idle == x, { set { it.copy(idle = x) } }, { Text(x.title) })
                }
            }
            when (s.idle) {
                Idle.NOTES -> Hint(
                    "Одне сповіщення показується саме, кілька показуються числом. Дотик розгортає, " +
                        "гортання вбік перемикає, проведення вниз відкриває шторку. Без сповіщень видно погоду й тривогу, якщо їх під'єднано."
                )
                Idle.STATUS -> Hint(
                    "Дотик розгортає панель, проведення вниз відкриває шторку, утримання відкриває поле запитання " +
                        "до Claude або, якщо його вимкнено, ці налаштування."
                )
                Idle.NOTHING -> Hint("Острівець з'являється лише для подій.")
            }
            if (s.idle == Idle.STATUS) {
                StatusPicker("Зліва від камери", Status.forCompact, s.left) { x ->
                    set { it.copy(left = Status.toggle(it.left, x), right = it.right - x) }
                }
                StatusPicker("Справа від камери", Status.forCompact, s.right) { x ->
                    set { it.copy(right = Status.toggle(it.right, x), left = it.left - x) }
                }
                Hint(
                    "З кожного боку до двох статусів. Швидкість, час і будильник займають обидва місця. " +
                        "Зайві значки Samsung по краях вимикаються в Good Lock → QuickStar."
                )
                StatusPicker("Що показувати в розгорнутому", Status.forPanel, s.panel) { x ->
                    set { it.copy(panel = if (x in it.panel) it.panel - x else it.panel + x) }
                }
                Hint("У панелі видно лише те, що зараз увімкнено, і без того, що вже є біля камери.")
            }
        }

        Section("Погода й тривога") {
            notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            WidgetKind.entries.forEach { k ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(k.title, Modifier.weight(1f))
                    if (k in joined) {
                        if (k == WidgetKind.ALERT) TextButton({ configure(k) }) { Text("Громада") }
                        TextButton({ Widgets.detach(k) }) { Text("Від'єднати") }
                    } else {
                        Button({ connect(k) }) { Text("Під'єднати") }
                    }
                }
            }
            Hint(
                "Видно, коли немає сповіщень. " +
                    "«?» означає, що свіжих даних немає."
            )
            Hint("Острівець лише дублює. Орієнтуйся на сирену й застосунок «Повітряна тривога».")
        }

        if (WidgetKind.ALERT in joined) Section("Значок тривоги") {
            Choice(
                listOf(false to "Лише коли острівець неактивний", true to "Завжди, поруч із подією"), s.badgeAlways,
            ) { v -> set { it.copy(badgeAlways = v) } }
            Hint(
                "Неактивний: немає ні подій, ні сповіщень, видно погоду або статуси. Поруч із числом сповіщень " +
                    "значка немає ніколи. Початок і відбій тривоги острівець коротко показує завжди, коли його видно."
            )
        }

            }
            Page.LOOK -> {
        Section("Ширина") {
            Choice(Spread.entries.map { it to it.title }, s.spread) { v -> set { it.copy(spread = v) } }
            Hint(
                "Нерівномірно: кожен бік від камери росте лише під свій вміст. Короткі події зникають самі: " +
                    "нове сповіщення, заряджання, навушники, режим звуку. «Найменша ширина» діє лише для рівного острівця."
            )
        }

        Section("Розмір і положення") {
            Size("Найменша ширина", s.widthDp, 100..260) { v -> set { it.copy(widthDp = v) } }
            Size("Найбільша ширина", s.maxWidthDp, 160..340) { v -> set { it.copy(maxWidthDp = v) } }
            Size("Висота", s.heightDp, 24..44) { v -> set { it.copy(heightDp = v) } }
            Size("Зсув по горизонталі", s.offsetXDp, -20..20) { v -> set { it.copy(offsetXDp = v) } }
            Size("Зсув по вертикалі", s.offsetYDp, -12..20) { v -> set { it.copy(offsetYDp = v) } }
            Button(
                {
                    if (Hub.env.value.hiddenBecause(s) != null) sampleBlocked = true
                    else Hub.showTransient(
                        NoteEvent(
                            "sample", c.packageName, "Відправник",
                            "Так виглядає текст сповіщення, коли острівець розгорнуто.",
                            runCatching { c.packageManager.getApplicationIcon(c.packageName).toBitmap(96, 96) }
                                .getOrNull(),
                            null, false,
                        )
                    )
                },
                Modifier.fillMaxWidth(),
            ) { Text("Показати приклад") }
            TextButton({
                val d = Settings()
                set {
                    it.copy(
                        widthDp = d.widthDp, maxWidthDp = d.maxWidthDp, heightDp = d.heightDp,
                        offsetXDp = d.offsetXDp, offsetYDp = d.offsetYDp,
                    )
                }
            }) { Text("Повернути стандартні") }
        }

        Section("Поведінка") {
            Toggle("Ховати на повному екрані", s.hideFullscreen) { v -> set { it.copy(hideFullscreen = v) } }
            Hint(
                "В іграх, фото й відео на весь екран острівець ховається завжди, крім вхідного дзвінка. " +
                    "Змінити це для застосунку: «Сповіщення» → «Застосунки»."
            )
            Toggle("Вібрація на дотик", s.haptics) { v -> set { it.copy(haptics = v) } }
        }
            }
            Page.CHECK -> {
        Section("Перевірка таймера") {
            Hint(
                "Таймер Samsung не підтримується: він не передає час іншим застосункам. " +
                    "Запускай таймер у «Годиннику» від Google, будильники можуть лишатися в Samsung."
            )
            Hint(
                if (timerInfo.isEmpty()) "Тут з'являться дані, коли запустиш таймер."
                else "Якщо таймер Google не з'являється в острівці, скопіюй дані й надішли в чат із Claude."
            )
            timerInfo.forEach { (pkg, info) ->
                Text(
                    if (pkg == "com.google.android.deskclock") "Google Годинник" else "Годинник Samsung",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(info, style = MaterialTheme.typography.bodySmall)
                OutlinedButton({
                    c.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("timer", info))
                }) { Text("Скопіювати") }
            }
        }
        Section("Перевірка Claude") {
            val list by Hub.claudeDiagnostics.collectAsState()
            Hint(
                if (list.isEmpty()) "Тут з'являться сповіщення Claude і Duet."
                else "Що надіслали Claude і Duet. Тут є тексти сповіщень: перед надсиланням у чат зайве зітри."
            )
            if (list.isNotEmpty()) {
                val all = "v${BuildConfig.VERSION_NAME}\n" + list.joinToString("\n\n")
                Text(all, style = MaterialTheme.typography.bodySmall)
                OutlinedButton({
                    c.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("claude", all))
                }) { Text("Скопіювати") }
            }
        }
        Section("Перевірка передачі") {
            val log by UploadWatcher.log.collectAsState()
            val other by UploadWatcher.other.collectAsState()
            Hint(
                "Скільки телефон передав (↑) й отримав (↓) за секунду, поки відкрито вибраний застосунок. " +
                    "Якщо потік не з'явився або з'явився дарма, скопіюй дані й надішли в чат із Claude."
            )
            val all = "v${BuildConfig.VERSION_NAME} надсилання=${s.upload} завантаження=${s.download}\n" +
                "останній не вибраний застосунок: ${other ?: "немає"}\n" +
                if (log.isEmpty()) "вимірювань ще не було" else log.joinToString("\n")
            Text(all, style = MaterialTheme.typography.bodySmall)
            OutlinedButton({
                c.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("transfer", all))
            }) { Text("Скопіювати") }
        }
        if (liveInfo.isNotEmpty()) Section("Перевірка живих подій") {
            Hint(
                "Дзвінки, навігація, завантаження. Якщо щось показується неправильно, скопіюй дані й надішли " +
                    "в чат із Claude. Тут є імена й тексти зі сповіщень: зайве можна стерти."
            )
            val all = liveInfo.entries.joinToString("\n\n") { "v${BuildConfig.VERSION_NAME} ${it.key}\n${it.value}" }
            Text(all, style = MaterialTheme.typography.bodySmall)
            OutlinedButton({
                c.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("live", all))
            }) { Text("Скопіювати") }
        }
        if (widgetInfo.isNotEmpty()) Section("Перевірка віджетів") {
            Hint("Якщо погода чи тривога показуються неправильно, скопіюй дані й надішли в чат із Claude.")
            val all = widgetInfo.entries.joinToString("\n\n") { "v${BuildConfig.VERSION_NAME} ${it.key}\n${it.value}" }
            Text(all, style = MaterialTheme.typography.bodySmall)
            OutlinedButton({
                c.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("widgets", all))
            }) { Text("Скопіювати") }
        }
        Hint("Версія ${BuildConfig.VERSION_NAME}")
            }
            Page.APPS, Page.UPLOAD -> Unit
        }
    }
}

/** Пояснює, чому приклад не з'явився, і веде туди, де це виправити. */
@Composable
private fun SampleBlockedDialog(
    env: Env,
    s: Settings,
    access: Access,
    openAccessibility: () -> Unit,
    keepOnFullscreen: () -> Unit,
    close: () -> Unit,
) {
    val why = env.hiddenBecause(s)
    val text: String
    val action: Pair<String, () -> Unit>?
    when {
        why == null -> {
            text = "Тепер острівець може з'явитися. Натисни «Показати приклад» ще раз."
            action = null
        }
        !env.running && access.accessibility -> {
            text = "Дозвіл надано, але служба не працює. Вимкни «Острівець» у спеціальних " +
                "можливостях і ввімкни знову."
            action = "Відкрити" to openAccessibility
        }
        !env.running -> {
            text = "Немає дозволу «Спеціальні можливості». Знайди там «Острівець» серед " +
                "установлених застосунків і ввімкни."
            action = "Надати" to openAccessibility
        }
        env.fullscreen && !env.locked && !env.landscape -> {
            text = "Телефон повідомляє про повноекранний режим, а в ньому острівець ховається."
            action = "Не ховати" to keepOnFullscreen
        }
        else -> {
            text = "Причина: $why."
            action = null
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (why == null) "Готово" else "Острівець зараз схований") },
        text = { Text(text) },
        confirmButton = {
            if (action != null) Button({ close(); action.second() }) { Text(action.first) }
            else TextButton(close) { Text("Зрозуміло") }
        },
        dismissButton = action?.let { { TextButton(close) { Text("Закрити") } } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusPicker(
    title: String,
    options: List<Status>,
    chosen: Collection<Status>,
    onToggle: (Status) -> Unit,
) {
    Column {
        Text(title)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { x ->
                FilterChip(x in chosen, { onToggle(x) }, { Text(x.title) })
            }
        }
    }
}

private data class AppRow(val pkg: String, val name: String, val icon: ImageBitmap?, val kind: AppKind)

/** Застосунки телефона. */
@Composable
private fun loadApps(): State<List<AppRow>?> {
    val c = LocalContext.current
    return produceState<List<AppRow>?>(null) {
        val recent = Hub.recentNotes.toMap()
        value = withContext(Dispatchers.IO) {
            val pm = c.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != c.packageName }
                .map { a ->
                    AppRow(
                        a.packageName, pm.getApplicationLabel(a).toString(),
                        runCatching { pm.getApplicationIcon(a).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
                        Apps.kind(a.packageName, a.category),
                    )
                }
                // Застосунки з нещодавніми сповіщеннями йдуть першими.
                .sortedWith(
                    compareByDescending<AppRow> { recent[it.pkg] ?: 0L }.thenBy { it.name.lowercase() }
                )
        }
    }
}

@Composable
private fun UploadAppsScreen(back: () -> Unit) {
    val c = LocalContext.current
    val s by Prefs.flow.collectAsState()
    val apps by loadApps()
    // Вибрані стоять угорі, але під час вибору рядки не перескакують.
    val first = remember { s.uploadApps }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        TextButton(back) { Text("‹ Назад") }
        Text("Де показувати потік", style = MaterialTheme.typography.titleLarge)
        val list = apps?.let { all -> remember(all) { all.sortedByDescending { it.pkg in first } } }
        if (list == null) Hint("Завантажую список…")
        else LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(list, key = { it.pkg }) { a ->
                Toggle(a.name, a.pkg in s.uploadApps) { v ->
                    Prefs.update(c) { it.copy(uploadApps = if (v) it.uploadApps + a.pkg else it.uploadApps - a.pkg) }
                }
            }
        }
    }
}

@Composable
private fun AppsScreen(back: () -> Unit) {
    val c = LocalContext.current
    val s by Prefs.flow.collectAsState()
    val apps by loadApps()
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        TextButton(back) { Text("‹ Назад") }
        Text("Застосунки й приватність", style = MaterialTheme.typography.titleLarge)
        Hint(
            "Дотик відкриває вибір: що видно в компактному острівці й чи ховати його, поки застосунок відкрито. " +
                "У розгорнутому завжди повний текст. " +
                "Шторку й заблокований екран налаштовує сам телефон."
        )
        Hint(
            "Щоб сповіщення не дублювалося, натисни «Вікно» біля застосунку й вимкни там вигляд " +
                "«Спливне». Звук і шторку залиш увімкненими."
        )
        val list = apps
        if (list == null) Hint("Завантажую список…")
        else LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(list, key = { it.pkg }) { a ->
                val now = s.privacy(a.pkg)
                var menu by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { menu = true }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    a.icon?.let { Image(remember(it) { it }, null, Modifier.size(32.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.name)
                        Text(
                            now.title + (hiding(s.hideIn[a.pkg], a.kind)?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall,
                            color = if (now == Privacy.FULL) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.primary,
                        )
                        Box {
                            DropdownMenu(menu, { menu = false }) {
                                @Composable
                                fun item(title: String, chosen: Boolean, change: (Settings) -> Settings) =
                                    DropdownMenuItem(
                                        { Text(title) },
                                        {
                                            menu = false
                                            Prefs.update(c, change)
                                        },
                                        leadingIcon = { Text(if (chosen) "✓" else "") },
                                    )
                                MenuTitle("Сповіщення в острівці")
                                Privacy.entries.forEach { x ->
                                    item(x.title, x == now) { it.withPrivacy(a.pkg, x) }
                                }
                                MenuTitle("Острівець, поки застосунок відкрито")
                                val rule = s.hideIn[a.pkg]
                                item("Автоматично: ${hiding(null, a.kind) ?: "видно"}", rule == null) {
                                    it.copy(hideIn = it.hideIn - a.pkg)
                                }
                                item("Ховати", rule == true) { it.copy(hideIn = it.hideIn + (a.pkg to true)) }
                                item("Не ховати", rule == false) { it.copy(hideIn = it.hideIn + (a.pkg to false)) }
                            }
                        }
                    }
                    TextButton({
                        c.go(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS) {
                            putExtra(SystemSettings.EXTRA_APP_PACKAGE, a.pkg)
                        }
                    }) { Text("Вікно") }
                }
            }
        }
    }
}

/** Як острівець поводиться у відкритому застосунку. null: видно, як звичайно. */
private fun hiding(rule: Boolean?, kind: AppKind): String? = when {
    rule == true -> "ховається"
    rule == false -> null
    kind == AppKind.GAME || kind == AppKind.PHOTO -> "ховається"
    kind == AppKind.VIDEO -> "ховається на весь екран"
    else -> null
}

@Composable
private fun MenuTitle(text: String) = Text(
    text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarSection(access: Access) {
    val c = LocalContext.current
    val s by Prefs.flow.collectAsState()
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refused = !ok
        if (ok) Prefs.update(c) { it.copy(calendar = true) }
    }
    fun set(change: (Settings) -> Settings) = Prefs.update(c, change)
    val on = s.calendar && access.calendar
    Section("Календар") {
        Toggle("Показувати події календаря", on) { v ->
            if (v && !Meetings.granted(c)) ask.launch(Manifest.permission.READ_CALENDAR)
            else set { it.copy(calendar = v) }
        }
        if (refused && !access.calendar) {
            Hint("Без дозволу «Календар» подій не видно. Надати його можна у відомостях про застосунок.")
            TextButton({
                c.go(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))
            }) { Text("Відомості про застосунок") }
        }
        if (on) {
            Text("За скільки хвилин")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 30).forEach { n ->
                    FilterChip(s.calendarLead == n, { set { it.copy(calendarLead = n) } }, { Text("$n") })
                }
            }
            Toggle("Приховати назву в компактному", s.calendarNoName) { v -> set { it.copy(calendarNoName = v) } }
            val list by produceState<List<Pair<String, String>>?>(null) {
                value = withContext(Dispatchers.IO) { Meetings.calendars(c) }
            }
            list?.let { all ->
                Text("З яких календарів")
                if (all.isEmpty()) Hint("На телефоні немає видимих календарів.")
                all.forEach { (id, name) ->
                    Toggle(name, id !in s.calendarsHidden) { v ->
                        set { it.copy(calendarsHidden = if (v) it.calendarsHidden - id else it.calendarsHidden + id) }
                    }
                }
            }
        }
        Hint(
            "Подія стоїть у неактивному острівці й зникає через 5 хвилин після початку. Події на весь день і " +
                "відхилені не показуються. Якщо вона дублюється, вибери для календаря «Не показувати» " +
                "в «Застосунки й приватність»."
        )
    }
}

@Composable
private fun Entry(icon: Int, title: String, detail: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, MaterialTheme.colorScheme.primary, 24.dp)
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Hint(detail)
    }
    Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Один варіант із кількох. */
@Composable
private fun <T> Choice(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = Column {
    options.forEach { (x, title) ->
        Row(Modifier.fillMaxWidth().clickable { onChoose(x) }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(x == chosen, { onChoose(x) })
            Text(title, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Step(title: String, done: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        if (done) TextButton(onClick) { Text("Надано") } else Button(onClick) { Text("Надати") }
    }
}

@Composable
private fun Toggle(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!value) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f))
        Switch(value, onChange)
    }
}

@Composable
private fun Size(title: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Column {
        Text("$title: $value")
        Slider(
            value.toFloat(), { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
}

@Composable
private fun Hint(text: String) = Text(
    text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)
