package si.andy.avdioteka.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import si.andy.avdioteka.data.Book
import si.andy.avdioteka.data.Chapter
import java.io.File

data class Playback(
    val bookId: String = "",
    val chapterIdx: Int = 0,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val cover: String? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val sleepLeftSec: Int = 0,
    val error: String? = null,
)

class PlayerConnection(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(Playback())
    val state = _state.asStateFlow()
    private var controller: MediaController? = null
    private var sleepUntil = 0L
    private val prefs = context.getSharedPreferences("player", Context.MODE_PRIVATE)

    init {
        scope.launch {
            connect()
            while (isActive) {
                if (sleepUntil > 0 && System.currentTimeMillis() >= sleepUntil) {
                    sleepUntil = 0
                    controller?.pause()
                }
                publish()
                delay(500)
            }
        }
    }

    private suspend fun connect(): MediaController {
        controller?.takeIf { it.isConnected }?.let { return it }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val c = MediaController.Builder(context, token).buildAsync().await()
        c.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                _state.value = _state.value.copy(error = "Predvajanje ni uspelo (${error.errorCodeName})")
            }
        })
        c.setPlaybackSpeed(prefs.getFloat("speed", 1f))
        controller = c
        return c
    }

    private fun publish() {
        val c = controller ?: return
        val item = c.currentMediaItem
        _state.value = Playback(
            bookId = item?.mediaId?.substringBeforeLast('#').orEmpty(),
            chapterIdx = item?.mediaId?.substringAfterLast('#')?.toIntOrNull() ?: 0,
            bookTitle = item?.mediaMetadata?.albumTitle?.toString().orEmpty(),
            chapterTitle = item?.mediaMetadata?.title?.toString().orEmpty(),
            cover = item?.mediaMetadata?.artworkUri?.toString(),
            playing = c.isPlaying,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.coerceAtLeast(0),
            speed = c.playbackParameters.speed,
            sleepLeftSec = if (sleepUntil > 0) ((sleepUntil - System.currentTimeMillis()) / 1000).toInt() else 0,
            error = if (c.playerError == null) null else _state.value.error,
        )
    }

    suspend fun play(book: Book, chapters: List<Chapter>, index: Int, positionMs: Long) {
        val c = connect()
        val items = chapters.map { ch ->
            val path = ch.localPath
            val uri = when {
                path == null -> Uri.parse(ch.url)
                path.startsWith("content:") -> Uri.parse(path)
                File(path).exists() -> Uri.fromFile(File(path))
                else -> Uri.parse(ch.url)
            }
            MediaItem.Builder()
                .setMediaId("${book.id}#${ch.idx}")
                .setUri(uri)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
                .setMediaMetadata(MediaMetadata.Builder()
                    .setTitle(ch.title).setAlbumTitle(book.title).setArtist(book.author)
                    .setArtworkUri(book.coverUrl?.let(Uri::parse)).build())
                .build()
        }
        c.setMediaItems(items, index.coerceIn(0, items.lastIndex), positionMs)
        c.prepare()
        c.play()
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    fun back() { controller?.seekBack() }
    fun forward() { controller?.seekForward() }
    fun previous() { controller?.seekToPreviousMediaItem() }
    fun next() { controller?.seekToNextMediaItem() }
    fun seek(ms: Long) { controller?.seekTo(ms) }

    fun speed(value: Float) {
        prefs.edit().putFloat("speed", value).apply()
        controller?.setPlaybackSpeed(value)
    }

    fun sleep(minutes: Int) {
        sleepUntil = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0
    }
}
