package si.andy.avdioteka.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import si.andy.avdioteka.App
import si.andy.avdioteka.MainActivity
import si.andy.avdioteka.data.BookState

/** Predvaja tudi ob zaklenjenem telefonu in sam shranjuje mesto. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val saving = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as App

    override fun onCreate() {
        super.onCreate()
        val httpSource = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("Avdioteka/1.0")
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, httpSource)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(15_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = save()
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = save()
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) = save()
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) save()
            }
        })
        val activity = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player)
            .setSessionActivity(activity)
            .setCallback(object : MediaSession.Callback {
                // Krmilnik ne prenese naslova datoteke, zato ga obnovimo iz requestMetadata.
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() }.toMutableList())
            })
            .build()
        scope.launch {
            while (isActive) {
                delay(5_000)
                if (session?.player?.isPlaying == true) save()
            }
        }
    }

    private fun save() {
        val player = session?.player ?: return
        val mediaId = player.currentMediaItem?.mediaId ?: return
        if (player.playbackState == Player.STATE_IDLE) return
        val bookId = mediaId.substringBeforeLast('#')
        val idx = mediaId.substringAfterLast('#').toIntOrNull() ?: return
        val position = player.currentPosition.coerceAtLeast(0)
        val ended = player.playbackState == Player.STATE_ENDED
        val playing = player.isPlaying
        app.scope.launch {
            saving.withLock {
                val old = app.dao.state(bookId) ?: BookState(bookId)
                // Oznaka "končano" ostane, dokler knjige znova ne začneš predvajati.
                app.dao.saveState(old.copy(chapterIdx = idx, positionMs = position,
                    lastPlayed = System.currentTimeMillis(), finished = ended || (old.finished && !playing)))
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        save()
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        save()
        scope.cancel()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
