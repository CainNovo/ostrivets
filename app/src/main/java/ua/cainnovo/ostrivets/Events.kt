package ua.cainnovo.ostrivets

import android.app.PendingIntent
import android.graphics.Bitmap
import android.os.Bundle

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
    /** 0, якщо невідома: наприклад, радіо. */
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    /** Коли плеєр повідомив позицію (SystemClock.elapsedRealtime). */
    val positionTime: Long = 0,
    val speed: Float = 1f,
    val seekable: Boolean = false,
    /** Додаткові кнопки плеєра: вподобати, перемішати тощо. */
    val actions: List<MusicAction> = emptyList(),
) : Event {
    override val id get() = "music"

    fun positionAt(now: Long): Long {
        val moved = if (playing) ((now - positionTime).coerceAtLeast(0) * speed).toLong() else 0
        return (positionMs + moved).coerceIn(0, durationMs.coerceAtLeast(0))
    }
}

data class MusicAction(val id: String, val name: String, val icon: Bitmap, val extras: Bundle?)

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
    val time: Long = 0,
    val actions: List<NoteAction> = emptyList(),
) : Event {
    override val id get() = "note:$key"
}

/** [reply]: дія просить ввести текст, поки що відкриває застосунок. */
data class NoteAction(val title: String, val intent: PendingIntent, val reply: Boolean)

/** Сповіщення зі шторки, найновіші спочатку. [viewed]: ключ того, що зараз гортають. */
data class NotesEvent(val notes: List<NoteEvent>, val viewed: String?) : Event {
    override val id get() = "notes"
    val index get() = notes.indexOfFirst { it.key == viewed }.coerceAtLeast(0)
    val current get() = notes[index]
}
