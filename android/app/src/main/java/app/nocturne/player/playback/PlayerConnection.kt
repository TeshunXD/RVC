package app.nocturne.player.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the screens need to draw the player. */
data class PlayerUi(
    val currentId: String? = null,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val queue: List<String> = emptyList(),
    val index: Int = 0,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val durationMs: Long = 0,
    val lossless: Boolean = false,
    /** Queue positions in the order they'll actually play after the current one (follows shuffle). */
    val upNext: List<Int> = emptyList(),
    val speed: Float = 1f,
)

/**
 * The screens talk to [PlaybackService] through a MediaController, exactly like the lock screen,
 * the notification, Bluetooth and Android Auto do, so they always agree on what's playing.
 * Items are sent by song id; the service turns ids into files.
 */
class PlayerConnection(ctx: Context, private val scope: CoroutineScope) {
    private var controller: MediaController? = null
    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    init { if (connect) bind(ctx) }

    private fun bind(ctx: Context) {
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        future.addListener({
            controller = runCatching { future.get() }.getOrNull()?.also { c -> c.addListener(listener); refresh() }
        }, MoreExecutors.directExecutor())
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    private fun refresh() {
        val c = controller ?: return
        _ui.value = PlayerUi(
            currentId = c.currentMediaItem?.mediaId,
            isPlaying = c.isPlaying,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            queue = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId },
            index = c.currentMediaItemIndex,
            shuffle = c.shuffleModeEnabled,
            repeat = c.repeatMode,
            durationMs = c.duration.coerceAtLeast(0),
            lossless = c.currentMediaItem?.mediaMetadata?.extras?.getBoolean(Items.EXTRA_LOSSLESS) == true,
            upNext = playOrder(c.currentTimeline, c.currentMediaItemIndex, c.shuffleModeEnabled),
            speed = c.playbackParameters.speed,
        )
    }

    /** Walk the timeline the way the player will (shuffle included), once through, without repeating. */
    private fun playOrder(tl: androidx.media3.common.Timeline, from: Int, shuffle: Boolean): List<Int> {
        if (tl.isEmpty || from < 0) return emptyList()
        val out = ArrayList<Int>()
        var i = tl.getNextWindowIndex(from, Player.REPEAT_MODE_OFF, shuffle)
        while (i != androidx.media3.common.C.INDEX_UNSET && out.size < tl.windowCount) { out += i; i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffle) }
        return out
    }

    /** Read often by the progress bar; cheap. */
    fun position(): Long = controller?.currentPosition ?: 0
    fun buffered(): Long = controller?.bufferedPosition ?: 0

    private fun items(ids: List<String>) = ids.map { MediaItem.Builder().setMediaId(it).build() }

    fun play(ids: List<String>, start: Int = 0, shuffle: Boolean? = null) {
        val c = controller ?: return
        if (ids.isEmpty()) return
        if (shuffle != null) c.shuffleModeEnabled = shuffle
        c.setMediaItems(items(ids), if (shuffle == true) (ids.indices).random() else start.coerceIn(ids.indices), 0)
        c.prepare(); c.play()
    }

    fun toggle() { val c = controller ?: return; if (c.isPlaying) c.pause() else { if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() } }
    fun next() = controller?.seekToNextMediaItem()
    /** Restarts the song after 3 s, like most players; otherwise goes back. */
    fun previous() = controller?.seekToPrevious()
    fun seekTo(ms: Long) = controller?.seekTo(ms)
    fun jumpTo(index: Int) = controller?.let { it.seekTo(index, 0); it.play() }
    fun setShuffle(on: Boolean) { controller?.shuffleModeEnabled = on }
    fun cycleRepeat() = controller?.let { it.repeatMode = when (it.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }
    fun playNext(ids: List<String>) = controller?.let { c -> if (c.mediaItemCount == 0) play(ids) else c.addMediaItems(c.currentMediaItemIndex + 1, items(ids)) }
    fun addToQueue(ids: List<String>) = controller?.let { c -> if (c.mediaItemCount == 0) play(ids) else c.addMediaItems(items(ids)) }
    fun removeAt(index: Int) = controller?.removeMediaItem(index)
    /** Puts songs back where they were (undo after a remove or a clear); [at] pairs are (queue index, song id). */
    fun restore(at: List<Pair<Int, String>>) = controller?.let { c ->
        for ((i, id) in at.sortedBy { it.first }) c.addMediaItems(i.coerceIn(0, c.mediaItemCount), items(listOf(id)))
    }
    fun move(from: Int, to: Int) = controller?.moveMediaItem(from, to)
    fun setSpeed(speed: Float) = controller?.setPlaybackSpeed(speed)

    /** Screenshot tests show a song without a real player. */
    @androidx.annotation.VisibleForTesting fun showForTest(ui: PlayerUi) { _ui.value = ui }

    fun release() { controller?.release(); controller = null }

    companion object {
        /** Tests that can't bind services (Robolectric) turn this off. */
        @androidx.annotation.VisibleForTesting var connect = true
    }
}
