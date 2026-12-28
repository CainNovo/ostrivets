package ua.cainnovo.ostrivets

import android.app.AlarmManager
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings.Global
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.Date

/** Стежить лише за вибраними статусами. Дані оновлюються за сигналами системи, без опитування. */
class StatusWatcher(private val c: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var needed = emptySet<Status>()
    private var receiver: BroadcastReceiver? = null
    private var wifi: ConnectivityManager.NetworkCallback? = null
    private var vpn: ConnectivityManager.NetworkCallback? = null
    private var phone: Pair<TelephonyManager, TelephonyCallback>? = null

    fun watch(statuses: Set<Status>) {
        if (statuses == needed) return
        stop()
        needed = statuses
        if (statuses.isEmpty()) return
        listen()
        if (Status.WIFI in statuses) runCatching { watchWifi() }
        if (Status.MOBILE in statuses) runCatching { watchMobile() }
        if (Status.VPN in statuses) runCatching { watchVpn() }
        readAll()
    }

    fun stop() {
        needed = emptySet()
        receiver?.let { c.unregisterReceiver(it) }
        receiver = null
        wifi?.let { cb -> runCatching { connectivity().unregisterNetworkCallback(cb) } }
        wifi = null
        vpn?.let { cb -> runCatching { connectivity().unregisterNetworkCallback(cb) } }
        vpn = null
        phone?.let { (tm, cb) -> tm.unregisterTelephonyCallback(cb) }
        phone = null
    }

    /** Працює, поки корутину не скасують. */
    suspend fun measureSpeed() {
        var bytes = traffic()
        var at = SystemClock.elapsedRealtime()
        while (true) {
            delay(2_000)
            val b = traffic()
            val t = SystemClock.elapsedRealtime()
            val speed = (b - bytes).coerceAtLeast(0) * 1000 / (t - at).coerceAtLeast(1)
            state.update { it.copy(bytesPerSecond = speed) }
            bytes = b
            at = t
        }
    }

    private fun traffic() = TrafficStats.getTotalRxBytes() + TrafficStats.getTotalTxBytes()

    private fun connectivity() = c.getSystemService(ConnectivityManager::class.java)

    private fun listen() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_BATTERY_CHANGED -> readBattery(i)
                    TETHER_CHANGED -> {
                        val active = i.getStringArrayListExtra("tetherArray").orEmpty()
                        state.update { it.copy(hotspot = active.isNotEmpty()) }
                    }
                    DATA_SIM_CHANGED -> if (Status.MOBILE in needed) runCatching { watchMobile() }
                    else -> readAll()
                }
            }
        }
        c.registerReceiver(
            r,
            IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
                addAction(DATA_SIM_CHANGED)
                addAction(TETHER_CHANGED)
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED)
                addAction(LocationManager.MODE_CHANGED_ACTION)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            },
            Context.RECEIVER_EXPORTED,
        )
        receiver = r
    }

    private fun readBattery(i: Intent) {
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        state.update {
            it.copy(
                battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale,
                charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
            )
        }
    }

    private fun check(read: () -> Boolean) = runCatching(read).getOrDefault(false)

    /** Перечитує все, що не приходить окремими сигналами. */
    fun readAll() {
        val format = DateFormat.getTimeFormat(c)
        val filter = c.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        val dnd = filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        val sound = when (c.getSystemService(AudioManager::class.java).ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> Sound.SILENT
            AudioManager.RINGER_MODE_VIBRATE -> Sound.VIBRATE
            else -> Sound.ON
        }
        val airplane = Global.getInt(c.contentResolver, Global.AIRPLANE_MODE_ON, 0) != 0
        val nfc = check { NfcAdapter.getDefaultAdapter(c)?.isEnabled == true }
        val bluetooth = check { c.getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true }
        val dataSaver = check {
            connectivity().restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED
        }
        val location = check { c.getSystemService(LocationManager::class.java).isLocationEnabled }
        val powerSave = c.getSystemService(PowerManager::class.java).isPowerSaveMode
        val alarm = c.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime
        state.update {
            it.copy(
                time = format.format(Date()),
                sound = sound,
                dnd = dnd,
                airplane = airplane,
                nfc = nfc,
                bluetooth = bluetooth,
                dataSaver = dataSaver,
                location = location,
                powerSave = powerSave,
                alarm = alarm?.let { t -> format.format(Date(t)) },
            )
        }
    }

    private fun watchWifi() {
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                state.update { it.copy(wifi = level(caps.signalStrength)) }
            }

            override fun onLost(network: Network) {
                state.update { it.copy(wifi = null) }
            }
        }
        state.update { it.copy(wifi = null) }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        connectivity().registerNetworkCallback(request, cb, handler)
        wifi = cb
    }

    private fun watchVpn() {
        val active = mutableSetOf<Network>()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                active += network
                state.update { it.copy(vpn = true) }
            }

            override fun onLost(network: Network) {
                active -= network
                state.update { it.copy(vpn = active.isNotEmpty()) }
            }
        }
        state.update { it.copy(vpn = false) }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        connectivity().registerNetworkCallback(request, cb, handler)
        vpn = cb
    }

    private fun level(rssi: Int) = when {
        rssi == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED || rssi >= -55 -> 4
        rssi >= -66 -> 3
        rssi >= -77 -> 2
        rssi >= -88 -> 1
        else -> 0
    }

    private class MobileCallback : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
        override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
            state.update { it.copy(mobile = signalStrength.level.coerceIn(0, 4)) }
        }
    }

    /** Сигнал тієї SIM, що вибрана для мобільних даних. */
    private fun watchMobile() {
        phone?.let { (tm, cb) -> tm.unregisterTelephonyCallback(cb) }
        phone = null
        var tm = c.getSystemService(TelephonyManager::class.java)
        val sim = SubscriptionManager.getDefaultDataSubscriptionId()
        if (sim != SubscriptionManager.INVALID_SUBSCRIPTION_ID) tm = tm.createForSubscriptionId(sim)
        val cb = MobileCallback()
        tm.registerTelephonyCallback(c.mainExecutor, cb)
        phone = tm to cb
    }

    companion object {
        /** Точка доступу або USB-модем. Константа TetheringManager не публічна. */
        private const val TETHER_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"
        private const val DATA_SIM_CHANGED =
            "android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED"
        private val state = MutableStateFlow(StatusData())
        val data: StateFlow<StatusData> = state
    }
}
