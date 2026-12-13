package app.nocturne.player.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.nocturne.player.MainActivity
import app.nocturne.player.NocturneApp
import app.nocturne.player.R
import app.nocturne.player.data.Prefs
import app.nocturne.player.data.TrackEntity
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.guava.future
import org.json.JSONArray
import kotlin.math.pow

/** Builds what the player plays from a song in the library. */
private val RETRY_DELAYS = longArrayOf(2_000, 5_000, 10_000)

object Items {
    const val EXTRA_LUFS = "lufs"
    const val EXTRA_LOSSLESS = "lossless"

    fun build(t: TrackEntity, lossless: Boolean, forceMp3: Boolean = false): MediaItem {
        val flac = lossless && !forceMp3 && t.losslessUri != null
        val extras = Bundle().apply { t.lufs?.let { putDouble(EXTRA_LUFS, it) }; putBoolean(EXTRA_LOSSLESS, flac) }
        val artists = listOf(t.artist) + (t.featuring?.let { listOf(it) } ?: emptyList())
        return MediaItem.Builder()
            .setMediaId(t.id)
            .setUri(if (flac) t.losslessUri else t.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title).setDisplayTitle(t.title).setArtist(artists.joinToString(", ")).setAlbumArtist(t.artist)
                    .setAlbumTitle(t.album).setArtworkUri(t.artUri?.let(Uri::parse)).setTrackNumber(t.trackNo)
                    .setGenre(t.genre).setIsPlayable(true).setIsBrowsable(false).setExtras(extras).build()
            ).build()
    }

    /** Sound Check: bring every song to the same loudness (-14 LUFS), never louder than full volume. */
    fun gainFor(lufs: Double?, on: Boolean): Float = if (!on || lufs == null) 1f else (10.0.pow((-14.0 - lufs) / 20.0)).coerceIn(0.1, 1.0).toFloat()
}

/** Streams (https) go through the song cache; files on the phone are read directly, never copied. */
@OptIn(UnstableApi::class)
private class RoutingDataSource(private val remote: DataSource, private val local: DataSource) : DataSource {
    private var current: DataSource? = null
    override fun addTransferListener(l: TransferListener) { remote.addTransferListener(l); local.addTransferListener(l) }
    override fun open(spec: DataSpec): Long {
        current = if (spec.uri.scheme?.startsWith("http") == true) remote else local
        return current!!.open(spec)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = current!!.read(buffer, offset, length)
    override fun getUri(): Uri? = current?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
    override fun close() { try { current?.close() } finally { current = null } }
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val g get() = (application as NocturneApp).graph
    private var lossless = true
    private var soundCheck = true
    private var countedFor: String? = null

    override fun onCreate() {
        super.onCreate()
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent("Nocturne-Android").setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
        val remote = CacheDataSource.Factory().setCache(g.mediaCache).setUpstreamDataSourceFactory(http).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val local = DefaultDataSource.Factory(this)
        val factory = DataSource.Factory { RoutingDataSource(remote.createDataSource(), local.createDataSource()) }

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true) // handles audio focus
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(listener)
        // play on the session the equalizer is attached to
        runCatching { player.setAudioSessionId(g.effects.sessionId) }
        scope.launch { g.eqSettings.distinctUntilChanged().collect { runCatching { g.effects.apply(it) } } }

        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(callback).build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_note) })

        scope.launch {
            combine(g.prefs.flow(Prefs.K.lossless, true), g.prefs.flow(Prefs.K.soundCheck, true)) { l, s -> l to s }.distinctUntilChanged().collect { (l, s) ->
                val losslessChanged = l != lossless
                lossless = l; soundCheck = s
                applyGain()
                if (losslessChanged) swapSources()
            }
        }
        scope.launch { restore()?.let { (items, idx, pos) -> if (player.mediaItemCount == 0) { player.setMediaItems(items, idx, pos); player.prepare() } } }
        scope.launch { while (isActive) { delay(1000); tick() } }
    }

    // ---------------------------------------------------------------- session callbacks
    private val callback = object : MediaSession.Callback {
        /** Controllers send song ids only; turn them into playable items here. */
        override fun onAddMediaItems(s: MediaSession, c: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
            scope.future { resolve(items.map { it.mediaId }).toMutableList() }

        /** "Play" from a headset or the lock screen after the app was closed: pick up where you left off. */
        override fun onPlaybackResumption(s: MediaSession, c: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            scope.future {
                val r = restore() ?: throw IllegalStateException("nothing to resume")
                MediaSession.MediaItemsWithStartPosition(r.first, r.second, r.third)
            }
    }

    private suspend fun resolve(ids: List<String>): List<MediaItem> {
        val tracks = g.db.tracks().getMany(ids).associateBy { it.id }
        return ids.mapNotNull { tracks[it] }.map { Items.build(it, lossless) }
    }

    private suspend fun restore(): Triple<List<MediaItem>, Int, Long>? {
        val p = g.prefs.now()
        val ids = p[Prefs.K.queue]?.let { s -> JSONArray(s).let { a -> (0 until a.length()).map { a.getString(it) } } } ?: return null
        val items = resolve(ids)
        if (items.isEmpty()) return null
        val wanted = ids.getOrNull(p[Prefs.K.queueIndex] ?: 0)
        val idx = items.indexOfFirst { it.mediaId == wanted }.coerceAtLeast(0)
        player.shuffleModeEnabled = p[Prefs.K.shuffle] ?: false
        player.repeatMode = p[Prefs.K.repeat] ?: Player.REPEAT_MODE_OFF
        return Triple(items, idx, p[Prefs.K.position] ?: 0L)
    }

    // ---------------------------------------------------------------- player events
    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            applyGain(); countedFor = null; saveSession()
            g.cacheEvictor.protectedKey = item?.localConfiguration?.uri?.toString()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) retries = 0; saveSession() }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) { saveSession() }
        override fun onShuffleModeEnabledChanged(on: Boolean) { saveSession() }
        override fun onRepeatModeChanged(mode: Int) { saveSession() }

        override fun onPlayerError(error: PlaybackException) {
            val item = player.currentMediaItem ?: return
            val idx = player.currentMediaItemIndex
            val pos = player.currentPosition
            scope.launch {
                val t = g.db.tracks().get(item.mediaId) ?: return@launch
                val wasFlac = item.mediaMetadata.extras?.getBoolean(Items.EXTRA_LOSSLESS) == true
                when {
                    // this song's FLAC won't play: its MP3 instead (lossless stays on for everything else)
                    wasFlac -> { player.replaceMediaItem(idx, Items.build(t, lossless, forceMp3 = true)); player.seekTo(idx, pos); player.prepare(); player.play() }
                    // a file on the phone that was moved or deleted: hide it and go on
                    !t.uri.startsWith("http") -> {
                        g.db.tracks().setAvailable(t.id, false)
                        if (player.hasNextMediaItem()) { player.removeMediaItem(idx); player.prepare(); player.play() }
                    }
                    // the connection dropped: try again from the same spot a few times before giving up
                    isNetwork(error) && retries < RETRY_DELAYS.size -> {
                        delay(RETRY_DELAYS[retries++])
                        if (player.currentMediaItem?.mediaId == item.mediaId && player.playbackState == Player.STATE_IDLE) { player.prepare(); player.play() }
                    }
                    else -> { retries = 0; g.lastError.value = "Couldn't play ${t.title}. Check your connection" }
                }
            }
        }
    }

    private var retries = 0
    private fun isNetwork(e: PlaybackException) = e.errorCode in setOf(
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED, PlaybackException.ERROR_CODE_TIMEOUT)

    private fun applyGain() {
        val lufs = player.currentMediaItem?.mediaMetadata?.extras?.getDouble(Items.EXTRA_LUFS, Double.NaN)?.takeIf { !it.isNaN() }
        player.volume = Items.gainFor(lufs, soundCheck)
    }

    /** Lossless switched: the queue gets the other files; the current song continues where it was. */
    private fun swapSources() = scope.launch {
        if (player.mediaItemCount == 0) return@launch
        val ids = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val tracks = g.db.tracks().getMany(ids).associateBy { it.id }
        val cur = player.currentMediaItemIndex
        val pos = player.currentPosition
        val playing = player.playWhenReady
        val items = ids.map { id -> tracks[id]?.let { Items.build(it, lossless) } ?: player.getMediaItemAt(ids.indexOf(id)) }
        player.setMediaItems(items, cur, pos)
        player.prepare()
        player.playWhenReady = playing
    }

    /** A song counts as played after 30 s (or half of a short one), like on the website. */
    private suspend fun tick() {
        val item = player.currentMediaItem ?: return
        if (player.isPlaying && countedFor != item.mediaId) {
            val d = player.duration.takeIf { it > 0 } ?: return
            if (player.currentPosition >= minOf(30_000L, d / 2)) {
                countedFor = item.mediaId
                g.library.countPlay(item.mediaId)
            }
        }
        if (player.isPlaying && System.currentTimeMillis() - lastSave > 10_000) saveSession()
    }

    private var lastSave = 0L
    private fun saveSession() {
        lastSave = System.currentTimeMillis()
        val ids = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition
        val sh = player.shuffleModeEnabled
        val rep = player.repeatMode
        scope.launch {
            g.prefs.edit {
                it[Prefs.K.queue] = JSONArray(ids).toString(); it[Prefs.K.queueIndex] = idx; it[Prefs.K.position] = pos
                it[Prefs.K.shuffle] = sh; it[Prefs.K.repeat] = rep
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // swiped away while paused: stop; while playing: keep going in the background
        if (!player.playWhenReady || player.mediaItemCount == 0) { saveSession(); stopSelf() }
    }

    override fun onDestroy() {
        saveSession()
        session?.run { player.release(); release() }
        session = null
        scope.cancel()
        super.onDestroy()
    }
}
