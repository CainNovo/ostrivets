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
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Малює острівець поверх рядка стану. Вміст екрана не читає (canRetrieveWindowContent=false). */
class IslandService : AccessibilityService() {
    private lateinit var wm: WindowManager
    private var scope: CoroutineScope? = null
    private var owner: OverlayOwner? = null
    private var root: FrameLayout? = null
    private var receiver: BroadcastReceiver? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        tearDown()
        Prefs.load(this)
        wm = getSystemService(WindowManager::class.java)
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
        scope?.let { watchScreen(it) }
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
                (env.locked || pending && !env.landscape && s.hideFullscreen)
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
                    Hub.collapse()
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        r.setViewTreeLifecycleOwner(o)
        r.setViewTreeSavedStateRegistryOwner(o)
        val camera = camera()
        r.addView(ComposeView(this).apply { setContent { Island(camera) } })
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

        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        s.launch {
            combine(Hub.ui, Prefs.flow, ::Pair).collectLatest { (ui, settings) ->
                if (ui.event == null) {
                    r.rootSurfaceControl?.setTouchableRegion(Region())
                    delay(HIDE_ANIMATION_MS)
                    r.visibility = View.GONE
                } else {
                    r.visibility = View.VISIBLE
                    // Вікно ширше за острівець, але дотики ловить лише сам острівець.
                    val b = islandBounds(ui, settings, camera, density, resources.displayMetrics.widthPixels)
                    r.rootSurfaceControl?.setTouchableRegion(Region(b))
                }
            }
        }
    }

    private fun camera(): Camera {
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
                    Intent.ACTION_POWER_CONNECTED -> showCharging()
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

    private fun showCharging() {
        scope?.launch {
            // Телефон визначає швидкість заряджання не одразу.
            delay(1_500)
            if (!Prefs.now.charging) return@launch
            val bm = getSystemService(BatteryManager::class.java)
            if (!bm.isCharging) return@launch
            Hub.showTransient(
                ChargingEvent(
                    bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
                    bm.computeChargeTimeRemaining(),
                )
            )
        }
    }

    private fun tearDown() {
        Hub.probe = null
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
        const val WINDOW_HEIGHT_DP = 240
        const val HIDE_ANIMATION_MS = 500L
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
