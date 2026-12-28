package ua.cainnovo.ostrivets

import android.os.Bundle
import android.os.SystemClock

/**
 * Таймер зі сповіщення Notification.MetricStyle (Android 17), яким користується Google Годинник.
 * Поля читаємо з extras напряму, тож збірка з SDK 36 теж працює.
 */
class TimerMetric private constructor(val endAt: Long?, val pausedMs: Long?) {
    companion object {
        private const val METRICS = "android.metrics"

        private fun list(x: Bundle): List<Bundle> = runCatching {
            x.getParcelableArrayList(METRICS, Bundle::class.java)
        }.getOrNull().orEmpty().filterNotNull()

        @Suppress("DEPRECATION")
        private fun Bundle.long(key: String): Long? = (get(key) as? Number)?.toLong()

        fun read(x: Bundle): TimerMetric? = list(x).firstNotNullOfOrNull { metric ->
            val v = metric.getBundle("value")?.takeIf { it.getBoolean("countDown") }
                ?: return@firstNotNullOfOrNull null
            val left = v.long("zeroElapsedRealtime")?.minus(SystemClock.elapsedRealtime())
            val paused = v.long("pausedDuration")
            when {
                left != null && left > 0 -> TimerMetric(System.currentTimeMillis() + left, null)
                paused != null && paused > 0 -> TimerMetric(null, paused)
                else -> null
            }
        }

        @Suppress("DEPRECATION")
        fun describe(x: Bundle): String = list(x).joinToString { m ->
            val v = m.getBundle("value")
            "[label=${m.get("label")} value=${v?.keySet()?.associateWith { v.get(it) }}]"
        }
    }
}
