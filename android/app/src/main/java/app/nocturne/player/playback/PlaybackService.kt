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
import app.nocturne.player.data.Discovery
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
private const val PREFETCH_BYTES = 1L * 1024 * 1024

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

    /** "FLAC · 24-bit · 48 kHz", "MP3 · 320 kbps · 44.1 kHz": what is really playing, from the stream itself. */
    fun qualityLabel(mime: String?, sampleRate: Int, pcmEncoding: Int, bitrate: Int): String? {
        val codec = when (mime) {
            MimeTypes.AUDIO_FLAC -> "FLAC"; MimeTypes.AUDIO_MPEG -> "MP3"; MimeTypes.AUDIO_AAC -> "AAC"; MimeTypes.AUDIO_ALAC -> "ALAC"
            MimeTypes.AUDIO_OPUS -> "Opus"; MimeTypes.AUDIO_VORBIS -> "Vorbis"; MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_WAV -> "WAV"
            else -> return null
        }
        val bits = when (pcmEncoding) {
            C.ENCODING_PCM_16BIT -> 16; C.ENCODING_PCM_24BIT -> 24; C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32; C.ENCODING_PCM_8BIT -> 8; else -> 0
        }
        val lossless = codec in setOf("FLAC", "ALAC", "WAV")
        val rate = if (sampleRate > 0) (if (sampleRate % 1000 == 0) "${sampleRate / 1000} kHz" else "%.1f kHz".format(sampleRate / 1000.0)) else null
        return listOfNotNull(codec, if (lossless && bits > 0) "$bits-bit" else null, if (!lossless && bitrate > 0) "${(bitrate + 500) / 1000} kbps" else null, rate).joinToString(" · ")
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
    private val meter = ListenMeter()
    // the song playing at the last tick, for telling skips from songs heard through
    private var heardId: String? = null
    private var heardMs = 0L
    private var heardDuration = 0L
    private lateinit var remote: CacheDataSource.Factory
    private var prefetchJob: Job? = null

    /** The last song in the queue started: with Autoplay on, add songs that go with it. */
    private fun autoplayIfLast() = scope.launch {
        val cur = player.currentMediaItem ?: return@launch
        if (player.hasNextMediaItem() || player.repeatMode != Player.REPEAT_MODE_OFF) return@launch
        if (!g.prefs.get(Prefs.K.autoplay, true)) return@launch
        val lib = g.library.state.value
        val t = lib.byId[cur.mediaId] ?: return@launch
        val queued = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
        // nothing you said "Not Interested" to, and nothing you keep skipping
        val pool = lib.tracks.filter { !Discovery.skipsMuch(lib, it.id) }
        val ids = Autoplay.suggest(t, pool, queued + g.library.dismissed.value, lib::plays)
        if (ids.isNotEmpty()) player.addMediaItems(resolve(ids))
    }

    /** Save the opening of the next streamed song into the song cache, so skipping starts at once.
     *  Only the next song, only its first [PREFETCH_BYTES]; nothing when it's a file on the phone. */
    private fun prefetchNext() {
        prefetchJob?.cancel()
        val next = player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET } ?: return
        val uri = player.getMediaItemAt(next).localConfiguration?.uri ?: return
        if (uri.scheme?.startsWith("http") != true) return
        prefetchJob = scope.launch(Dispatchers.IO) {
            delay(3_000) // let the current song get going first
            runCatching {
                if (g.mediaCache.getCachedBytes(uri.toString(), 0, PREFETCH_BYTES) >= PREFETCH_BYTES) return@runCatching
                androidx.media3.datasource.cache.CacheWriter(remote.createDataSource(), DataSpec.Builder().setUri(uri).setLength(PREFETCH_BYTES).build(), null, null).cache()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent("Nocturne-Android").setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
        remote = CacheDataSource.Factory().setCache(g.mediaCache).setUpstreamDataSourceFactory(http).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val local = DefaultDataSource.Factory(this)
        val factory = DataSource.Factory { RoutingDataSource(remote.createDataSource(), local.createDataSource()) }

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true) // handles audio focus
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(listener)
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback) }
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioInputFormatChanged(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, f: Format, r: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                g.audioQuality.value = Items.qualityLabel(f.sampleMimeType, f.sampleRate, f.pcmEncoding, maxOf(f.averageBitrate, f.bitrate))
            }
        })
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
        scope.launch { g.prefs.get(Prefs.K.speed, 1f).takeIf { it != 1f }?.let { player.setPlaybackSpeed(it) } }  // the speed you chose last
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

    /** What's playing, for "Listening to" on Discord (does nothing unless Discord is connected). */
    private fun tellDiscord() {
        val t = player.currentMediaItem?.mediaId?.let { g.library.state.value.byId[it] }
        g.discord.nowPlaying(t?.let { app.nocturne.player.data.Discord.Song(it.id, it.name, listOf(it.artist).plus(listOfNotNull(it.featuring)).joinToString(", "), it.album.takeUnless { _ -> it.single }, it.artUri, it.durationMs) },
            player.isPlaying, player.currentPosition)
    }

    // ---------------------------------------------------------------- player events
    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            val prev = heardId
            noteHeard(); meter.reset()
            // after Previous, the song you left is the next one again
            val wentBack = player.nextMediaItemIndex.let { it != C.INDEX_UNSET && player.getMediaItemAt(it).mediaId == prev }
            when (Signals.classify(reason, prev, item?.mediaId, heardMs, heardDuration, countedFor == prev, wentBack)) {
                Signals.Kind.SKIP -> prev?.let { scope.launch { g.library.countSkip(it) } }
                Signals.Kind.COMPLETE -> prev?.let { scope.launch { g.library.countComplete(it) } }
                Signals.Kind.REPLAY -> prev?.let { scope.launch { g.library.countComplete(it); g.library.countReplay(it) } }
                Signals.Kind.NONE -> {}
            }
            heardId = item?.mediaId; heardMs = 0; heardDuration = 0
            applyGain(); countedFor = null; saveSession()
            g.audioQuality.value = null
            prefetchNext()
            autoplayIfLast()
            g.cacheEvictor.protectedKey = item?.localConfiguration?.uri?.toString()
            tellDiscord()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) retries = 0 else noteHeard(); saveSession(); tellDiscord() }
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) { if (reason == Player.DISCONTINUITY_REASON_SEEK) tellDiscord() }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) { saveSession(); prefetchNext() }
        override fun onShuffleModeEnabledChanged(on: Boolean) { saveSession(); prefetchNext() }
        override fun onRepeatModeChanged(mode: Int) { saveSession() }
        override fun onPlaybackParametersChanged(params: PlaybackParameters) { scope.launch { g.prefs.set(Prefs.K.speed, params.speed) } }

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
                    isNetwork(error) -> { retries = 0; waitingForNetwork = true; g.lastError.value = "No connection. ${t.title} will continue when you're back online" }
                    else -> { retries = 0; g.lastError.value = "Couldn't play ${t.title}. Check your connection" }
                }
            }
        }
    }

    private var retries = 0
    /** Gave up retrying: resume as soon as the phone is online again. */
    @Volatile private var waitingForNetwork = false
    private val networkCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            scope.launch {
                if (!waitingForNetwork) return@launch
                waitingForNetwork = false
                if (player.currentMediaItem != null && player.playbackState == Player.STATE_IDLE) { player.prepare(); player.play() }
            }
        }
    }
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

    /** A counted song was heard for longer: tell the account, for your minutes listened. */
    private fun noteHeard() {
        val id = meter.id ?: return
        val at = meter.countedAt; val ms = meter.heard
        if (meter.worthNoting()) g.scope.launch { g.social.notePlay(id, at, ms) }
    }

    /** A song counts as played once 30 s of it (or half of a short one) were heard, like on the website. */
    private suspend fun tick() {
        val item = player.currentMediaItem ?: return
        if (item.mediaId == heardId) { heardMs = player.currentPosition; heardDuration = player.duration.coerceAtLeast(0) }
        meter.tick(item.mediaId, player.currentPosition, android.os.SystemClock.elapsedRealtime(), player.playbackParameters.speed, player.isPlaying)
        if (player.isPlaying && countedFor != item.mediaId) {
            val d = player.duration.takeIf { it > 0 } ?: return
            if (meter.heard >= ListenMeter.needed(d)) {
                countedFor = item.mediaId
                // one moment for both, so the account's history and the counted play are the same play
                val at = System.currentTimeMillis(); val ms = meter.heard
                if (g.library.state.value.byId[item.mediaId]?.source == "catalog") { meter.counted(at); g.scope.launch { g.social.notePlay(item.mediaId, at, ms) } }
                g.library.countPlay(item.mediaId, at)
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
        noteHeard()
        g.discord.nowPlaying(null, false, 0)
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback) }
        saveSession()
        session?.run { player.release(); release() }
        session = null
        scope.cancel()
        super.onDestroy()
    }
}
