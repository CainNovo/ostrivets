package ua.cainnovo.ostrivets

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.core.graphics.drawable.toBitmap

/** Стежить за тим, що грає на телефоні, і передає це в [Hub]. */
class MediaWatcher(private val context: Context) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val component = ComponentName(context, NotifService::class.java)
    private val handler = Handler(Looper.getMainLooper())

    // Кожен запит метаданих у системи дає нову копію обкладинки, тому тримаємо останню.
    private val metadataOf = mutableMapOf<MediaSession.Token, MediaMetadata?>()
    private val icons = mutableMapOf<String, Bitmap?>()
    private val tracked = mutableMapOf<MediaController, MediaController.Callback>()

    private val sessionsChanged =
        MediaSessionManager.OnActiveSessionsChangedListener { track(it.orEmpty()) }

    fun start() {
        try {
            manager.addOnActiveSessionsChangedListener(sessionsChanged, component, handler)
            track(manager.getActiveSessions(component))
        } catch (_: SecurityException) {
            // Доступ до сповіщень щойно забрали.
        }
    }

    fun stop() {
        manager.removeOnActiveSessionsChangedListener(sessionsChanged)
        track(emptyList())
    }

    private fun track(list: List<MediaController>) {
        tracked.forEach { (c, cb) -> c.unregisterCallback(cb) }
        tracked.clear()
        metadataOf.keys.retainAll(list.map { it.sessionToken }.toSet())
        list.forEach { c ->
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    metadataOf[c.sessionToken] = metadata
                    publish()
                }
                override fun onSessionDestroyed() = publish()
            }
            c.registerCallback(cb, handler)
            tracked[c] = cb
        }
        publish()
    }

    private fun publish() {
        val list = tracked.keys.toList()
        val c = list.firstOrNull { it.isPlaying() }
            ?: list.firstOrNull { it.sessionToken == current?.sessionToken }
        current = c
        val meta = c?.let { metadataOf.getOrPut(it.sessionToken) { it.metadata } }
        val state = c?.playbackState
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.description?.title?.toString()
        if (c == null || title.isNullOrBlank()) return Hub.setMusic(null)
        Hub.setMusic(
            MusicEvent(
                pkg = c.packageName,
                title = title,
                artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: meta?.description?.subtitle?.toString().orEmpty(),
                art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: meta?.description?.iconBitmap,
                playing = c.isPlaying(),
                durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0,
                positionMs = state?.position?.coerceAtLeast(0) ?: 0,
                positionTime = state?.lastPositionUpdateTime ?: 0,
                speed = state?.playbackSpeed ?: 1f,
                seekable = (state?.actions ?: 0) and PlaybackState.ACTION_SEEK_TO != 0L,
                actions = state?.customActions.orEmpty().take(2).mapNotNull { a ->
                    icon(c.packageName, a.icon)?.let { MusicAction(a.action, a.name.toString(), it, a.extras) }
                },
            )
        )
    }

    /** Значок кнопки лежить у ресурсах самого плеєра. */
    private fun icon(pkg: String, id: Int): Bitmap? = icons.getOrPut("$pkg/$id") {
        runCatching {
            context.packageManager.getResourcesForApplication(pkg).getDrawable(id, null).toBitmap(66, 66)
        }.getOrNull()
    }

    private fun MediaController.isPlaying() = when (playbackState?.state) {
        PlaybackState.STATE_PLAYING,
        PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_SKIPPING_TO_NEXT,
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS -> true
        else -> false
    }

    companion object {
        /** Плеєр, яким керують кнопки острівця. */
        var current: MediaController? = null
            private set

        fun togglePlay(playing: Boolean) {
            current?.transportControls?.let { if (playing) it.pause() else it.play() }
        }
    }
}
