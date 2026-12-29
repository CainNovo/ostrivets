package ua.cainnovo.ostrivets

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Region
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Малює острівець поверх рядка стану. Вміст екрана не читає (canRetrieveWindowContent=false). */
class IslandService : AccessibilityService() {
    private lateinit var wm: WindowManager
    private var scope: CoroutineScope? = null
    private var owner: OverlayOwner? = null
    private var root: FrameLayout? = null
    private var receiver: BroadcastReceiver? = null
    private var statuses: StatusWatcher? = null
    private var briefs: BriefWatcher? = null
    private var meetings: MeetingWatcher? = null
    private var uploads: UploadWatcher? = null

    /** Коли під'єднали зарядку, якщо її ще не показано. */
    private var pluggedAt: Long? = null

    /** У горизонтальному положенні вирізу вгорі немає, і острівець стає посередині. */
    private val camera = MutableStateFlow(Camera(0, 0, 0))

    /** Беремо лише назву вікна, що відкрилося. Текст події не читаємо. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        if (Hub.env.value.running) Apps.onWindow(this, pkg, cls)
    }

    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        tearDown()
        Prefs.load(this)
        wm = getSystemService(WindowManager::class.java)
        Widgets.start(this)
        addIsland()
        listen()
        Hub.setEnv {
            Env(
                running = true,
                screenOn = getSystemService(PowerManager::class.java).isInteractive,
                locked = isLocked(),
                landscape = isLandscape(resources.configuration),
                fullscreen = isFullscreen(),
            )
        }
        Hub.probe = ::probe
        Hub.openShade = { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) }
        scope?.let { watchScreen(it); watchCharging(it); watchStatuses(it); watchWidgets(it); watchReply(it) }
        briefs = scope?.let { BriefWatcher(this, it) }?.also { it.start() }
        meetings = scope?.let { MeetingWatcher(this, it) }?.also { it.start() }
        uploads = scope?.let { UploadWatcher(this, it) }?.also { it.start() }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        tearDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        tearDown()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (root != null) camera.value = readCamera()
        Hub.setEnv { it.copy(landscape = isLandscape(newConfig)) }
    }

    private fun isLandscape(c: Configuration) = c.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun isLocked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
        !getSystemService(PowerManager::class.java).isInteractive

    private fun params(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(
        width, height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0)
    }

    /**
     * Чи сховано рядок стану. Питаємо систему про стан екрана загалом: вікну, що лежить вище
     * за рядок стану (як острівець), Android про нього не повідомляє.
     */
    private fun isFullscreen() = runCatching {
        !wm.currentWindowMetrics.windowInsets.isVisible(WindowInsets.Type.statusBars())
    }.getOrDefault(false)

    private fun probe() {
        val locked = isLocked()
        val fullscreen = isFullscreen()
        Hub.setEnv { it.copy(locked = locked, fullscreen = fullscreen) }
    }

    /** Раз на секунду, поки екран увімкнено і є що показувати або чекаємо на розблокування. */
    private fun watchScreen(scope: CoroutineScope) = scope.launch {
        combine(Hub.env, Hub.pending, Prefs.flow) { env, pending, s ->
            env.running && env.screenOn &&
                (env.locked || pending && !env.landscape && (s.hideFullscreen || env.kind == AppKind.VIDEO))
        }.distinctUntilChanged().collectLatest { needed ->
            while (needed) {
                probe()
                delay(1_000)
            }
        }
    }

    private fun addIsland() {
        val o = OverlayOwner()
        val r = object : FrameLayout(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    // Дотики до клавіатури теж приходять сюди, тож під час відповіді їх пропускаємо.
                    if (Hub.reply.value == null) {
                        if (Hub.ui.value.expanded) feel()
                        Hub.collapse()
                    }
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        r.setViewTreeLifecycleOwner(o)
        r.setViewTreeSavedStateRegistryOwner(o)
        camera.value = readCamera()
        r.addView(ComposeView(this).apply { setContent { Island(camera.collectAsState().value) } })
        o.resume()

        val density = resources.displayMetrics.density
        r.visibility = View.GONE
        wm.addView(
            r,
            params(
                WindowManager.LayoutParams.MATCH_PARENT, (WINDOW_HEIGHT_DP * density).toInt(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            ).apply { title = "Ostrivets" },
        )
        root = r
        owner = o
        r.findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT,
        ) { if (Hub.reply.value != null) Hub.endReply() else Hub.collapse() }

        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        s.launch {
            val fontScale = resources.configuration.fontScale
            val measure = PaintMeasure(density, fontScale)
            combine(Hub.ui, Prefs.flow, StatusWatcher.data, Widgets.state, camera) { ui, settings, d, around, camera ->
                ui.event?.let { e ->
                    val g = geometryOf(
                        ui, settings, camera, density, fontScale, resources.displayMetrics.widthPixels, d, measure, around,
                    )
                    if (ui.expanded) {
                        listOf(g.card(e, Status.panelRows(settings, d).size))
                    } else if (ui.peek && e is NoteEvent) {
                        listOf(g.peek(e))
                    } else {
                        val pill = g.pill(e)
                        listOfNotNull(pill, if (ui.second != null) g.bubble(pill) else null)
                    }.map { it.toPx(density) }
                }
            }.distinctUntilChanged().collectLatest { bounds ->
                if (bounds == null) {
                    r.rootSurfaceControl?.setTouchableRegion(Region())
                    delay(HIDE_ANIMATION_MS)
                    r.visibility = View.GONE
                } else {
                    r.visibility = View.VISIBLE
                    // Вікно ширше за острівець, але дотики ловить лише сам острівець.
                    r.rootSurfaceControl?.setTouchableRegion(
                        Region().apply { bounds.forEach { op(it, Region.Op.UNION) } }
                    )
                }
            }
        }
    }

    /** Клавіатура дістається острівцю, лише поки пишуть відповідь. */
    private fun watchReply(scope: CoroutineScope) = scope.launch {
        Hub.reply.map { it != null }.distinctUntilChanged().collect { writing ->
            val r = root ?: return@collect
            val p = r.layoutParams as? WindowManager.LayoutParams ?: return@collect
            val flag = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            val flags = if (writing) p.flags and flag.inv() else p.flags or flag
            if (flags == p.flags) return@collect
            p.flags = flags
            wm.updateViewLayout(r, p)
        }
    }

    /** Поки телефоном користуються, стежимо, щоб дані тривоги були свіжі. */
    private fun watchWidgets(scope: CoroutineScope) = scope.launch {
        Hub.env.map { it.running && it.screenOn && !it.locked }.distinctUntilChanged()
            .collectLatest { active ->
                while (active) {
                    Widgets.tick()
                    delay(30_000)
                }
            }
    }

    private fun watchStatuses(scope: CoroutineScope) {
        val w = StatusWatcher(this)
        statuses = w
        scope.launch {
            Prefs.flow.map { if (it.idle == Idle.STATUS) (it.left + it.right + it.panel).toSet() else emptySet() }
                .distinctUntilChanged().collect { w.watch(it) }
        }
        scope.launch {
            combine(Hub.ui, Prefs.flow) { ui, s ->
                ui.event == StatusEvent &&
                    (Status.SPEED in s.left + s.right || ui.expanded && Status.SPEED in s.panel)
            }.distinctUntilChanged().collectLatest { if (it) w.measureSpeed() }
        }
        scope.launch {
            // Поки панель відкрита, перечитуємо стани: не про всі зміни система сповіщає.
            Hub.ui.map { it.expanded && it.event == StatusEvent }.distinctUntilChanged()
                .collectLatest { open ->
                    while (open) {
                        w.readAll()
                        delay(2_000)
                    }
                }
        }
    }

    private fun readCamera(): Camera {
        val density = resources.displayMetrics.density
        val width = resources.displayMetrics.widthPixels
        val rect = getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)?.cutout?.boundingRectTop
        if (rect == null || rect.isEmpty || rect.width() > width / 3) {
            return Camera(width / 2, (20 * density).toInt(), (14 * density).toInt())
        }
        // Виріз часто починається від краю екрана, тож центр камери рахуємо від його низу.
        val d = minOf(rect.width(), rect.height())
        return Camera(rect.centerX(), rect.bottom - d / 2, d)
    }

    private fun listen() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> Hub.setEnv { it.copy(screenOn = false, locked = true) }
                    Intent.ACTION_SCREEN_ON -> Hub.setEnv { it.copy(screenOn = true, locked = isLocked()) }
                    Intent.ACTION_USER_PRESENT -> Hub.setEnv { it.copy(locked = false) }
                    Intent.ACTION_POWER_CONNECTED -> onPowerConnected()
                }
            }
        }
        registerReceiver(
            r,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_POWER_CONNECTED)
            },
            // USER_PRESENT надсилає «Інтерфейс системи», а не ядро, тож NOT_EXPORTED його відкидає.
            // Усі ці сигнали захищені: сторонній застосунок надіслати їх не може.
            Context.RECEIVER_EXPORTED,
        )
        receiver = r
    }

    /** Стан заряджання або null, якщо живлення не під'єднано. */
    private fun readCharging(): ChargingEvent? {
        // BatteryManager.isCharging не годиться: нижче 90% він стає true із запізненням до 15 хвилин.
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0) return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return ChargingEvent(
            level * 100 / scale,
            getSystemService(BatteryManager::class.java).computeChargeTimeRemaining(),
        )
    }

    private fun onPowerConnected() {
        pluggedAt = SystemClock.elapsedRealtime()
        scope?.launch {
            delay(1_000)
            probe()
            // Заблоковано: подія дочекається розблокування в watchCharging.
            if (!Hub.env.value.locked) showCharging()
        }
    }

    private fun showCharging() {
        pluggedAt = null
        if (Prefs.now.charging) readCharging()?.let { Hub.showTransient(it) }
    }

    private fun watchCharging(scope: CoroutineScope) {
        scope.launch {
            Hub.env.map { it.running && !it.locked }.distinctUntilChanged().collectLatest { unlocked ->
                val at = pluggedAt
                if (!unlocked || at == null) return@collectLatest
                if (SystemClock.elapsedRealtime() - at > UNLOCK_WINDOW_MS) {
                    pluggedAt = null
                    return@collectLatest
                }
                delay(700)
                if (pluggedAt != null) showCharging()
            }
        }
        scope.launch {
            Hub.ui.map { it.expanded && it.event is ChargingEvent }.distinctUntilChanged()
                .collectLatest { open ->
                    while (open) {
                        Hub.updateCharging(readCharging())
                        delay(2_000)
                    }
                }
        }
    }

    private fun tearDown() {
        Hub.probe = null
        Hub.openShade = null
        statuses?.stop()
        statuses = null
        briefs?.stop()
        briefs = null
        meetings?.stop()
        meetings = null
        uploads?.stop()
        uploads = null
        Hub.setEnv { Env() }
        scope?.cancel()
        scope = null
        receiver?.let { unregisterReceiver(it) }
        receiver = null
        owner?.destroy()
        owner = null
        root?.let { wm.removeViewImmediate(it) }
        root = null
    }

    private companion object {
        const val WINDOW_HEIGHT_DP = 420
        const val HIDE_ANIMATION_MS = 500L
        const val UNLOCK_WINDOW_MS = 30_000L
    }
}

/** Compose поза Activity потребує власного життєвого циклу. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = saved.savedStateRegistry

    init {
        saved.performRestore(null)
    }

    fun resume() {
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
