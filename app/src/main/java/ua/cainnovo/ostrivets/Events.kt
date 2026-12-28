package ua.cainnovo.ostrivets

import android.app.PendingIntent
import android.graphics.Bitmap

/** Подія, яку показує острівець. [id] однаковий для оновлень тієї самої події. */
sealed interface Event {
    val id: String
}

/** Постійний острівець зі статусами: коли показувати більше нічого. */
data object StatusEvent : Event {
    override val id get() = "status"
}

data class MusicEvent(
    val pkg: String,
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val playing: Boolean,
) : Event {
    override val id get() = "music"
}

data class TimerEvent(
    val key: String,
    val pkg: String,
    /** Час завершення (System.currentTimeMillis) або null, якщо відомий лише текст. */
    val endAt: Long?,
    val text: String?,
    val paused: Boolean,
    val actions: List<TimerAction>,
    val open: PendingIntent?,
) : Event {
    override val id get() = "timer:$key"
}

data class TimerAction(val title: String, val intent: PendingIntent)

data class ChargingEvent(val percent: Int, val remainingMs: Long) : Event {
    override val id get() = "charging"
}

data class NoteEvent(
    val key: String,
    val pkg: String,
    val sender: String,
    val text: String,
    val icon: Bitmap?,
    val open: PendingIntent?,
    val autoCancel: Boolean,
) : Event {
    override val id get() = "note:$key"
}
