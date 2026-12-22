package app.nocturne.player.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID
import androidx.room.withTransaction

data class Album(val name: String, val artist: String, val single: Boolean, val tracks: List<TrackEntity>, val art: String?, val added: Long, val source: String)
data class Artist(val name: String, val image: String?, val tracks: List<TrackEntity>, val mainCount: Int, val bio: String? = null)
data class Playlist(val p: PlaylistEntity, val trackIds: List<String>)

/** One consistent picture of the library for the screens. */
data class LibraryState(
    val tracks: List<TrackEntity> = emptyList(),
    val byId: Map<String, TrackEntity> = emptyMap(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val likes: List<LikeEntity> = emptyList(),
    val plays: Map<String, Int> = emptyMap(),
    val history: List<HistoryEntity> = emptyList(),
    val favArtists: List<String> = emptyList(),
    val signals: Map<String, SignalEntity> = emptyMap(),
    val overrides: Overrides = Overrides(),
    val loaded: Boolean = false,
) {
    val likedIds: Set<String> by lazy { likes.map { it.trackId }.toSet() }
    fun isLiked(id: String) = id in likedIds
    fun artistsOf(t: TrackEntity): List<String> = listOf(t.artist) + (t.featuring?.split(Regex("""\s*(?:,|&| x )\s*""", RegexOption.IGNORE_CASE))?.filter { it.isNotBlank() } ?: emptyList())
    fun album(name: String) = albums.find { it.name == name }
    fun artist(name: String) = artists.find { it.name == name }
    fun playlist(id: String) = playlists.find { it.p.id == id }
    fun lyricsFor(t: TrackEntity?): String? = t?.let { overrides.lyrics[it.id] ?: it.lyrics }
    fun plays(id: String) = plays[id] ?: 0
    val genres: List<String> by lazy { tracks.mapNotNull { it.genre }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    fun albumsByAdded() = albums.sortedByDescending { it.added }

    /** Artists who share songs or albums with this one (real links in the library, nothing guessed). */
    fun similarArtists(name: String): List<Artist> {
        val score = HashMap<String, Int>()
        val mine = HashSet<String>()
        for (t in tracks) { val a = artistsOf(t); if (name in a) { mine += t.album; a.filter { it != name }.forEach { score[it] = (score[it] ?: 0) + 2 } } }
        for (t in tracks) if (t.album in mine) artistsOf(t).filter { it != name }.forEach { score[it] = (score[it] ?: 0) + 1 }
        return score.entries.sortedByDescending { it.value }.mapNotNull { artist(it.key) }
    }

    fun similarTracks(t: TrackEntity, n: Int = 6): List<TrackEntity> {
        val as_ = artistsOf(t).toSet()
        return tracks.asSequence().filter { it.id != t.id }
            .map { it to (artistsOf(it).count { a -> a in as_ } * 3 + (if (it.album == t.album) 2 else 0) + minOf(plays(it.id), 20) / 20.0) }
            .filter { it.second >= 1 }.sortedByDescending { it.second }.take(n).map { it.first }.toList()
    }
}

class Library(private val db: NocturneDb, private val prefs: Prefs, private val scope: CoroutineScope) {
    /** Fires after every change you make (likes, playlists, history…), so the account can sync it. */
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    private val overrides = prefs.flow(Prefs.K.catalogOverrides, "").map { Overrides.parse(it) }

    @Suppress("UNCHECKED_CAST")
    val state: StateFlow<LibraryState> = combine(
        listOf(db.tracks().all(), db.artists().all(), db.playlists().all(), db.playlists().items(), db.activity().likes(),
            db.activity().plays(), db.activity().history(), db.activity().favArtists(), overrides, db.signals().all())
    ) { a ->
        val ov = a[8] as Overrides
        val sig = (a[9] as List<SignalEntity>).associateBy { it.trackId }
        val tracks = (a[0] as List<TrackEntity>).filter { it.id !in ov.hidden }
        build(tracks, a[1] as List<ArtistEntity>, a[2] as List<PlaylistEntity>, a[3] as List<PlaylistItem>, a[4] as List<LikeEntity>,
            a[5] as List<PlayCountEntity>, a[6] as List<HistoryEntity>, a[7] as List<FavArtistEntity>, ov).copy(signals = sig)
    }.stateIn(scope, SharingStarted.Eagerly, LibraryState())

    private fun build(tracks: List<TrackEntity>, artistImgs: List<ArtistEntity>, pls: List<PlaylistEntity>, items: List<PlaylistItem>,
                      likes: List<LikeEntity>, plays: List<PlayCountEntity>, history: List<HistoryEntity>, favs: List<FavArtistEntity>, ov: Overrides): LibraryState {
        val g = groupsFor(tracks)
        val byId = g.byId; val albums = g.albums; val artistMap = g.artistMap; val main = g.main
        val imgs = artistImgs.associate { it.name to it.imageUrl }
        val bios = artistImgs.associate { it.name to it.bio }
        val playMap = plays.associate { it.trackId to it.count }
        val artists = artistMap.map { (n, ts) -> Artist(n, imgs[n] ?: ts.firstNotNullOfOrNull { it.artUri.takeIf { _ -> it.artist == n } }, ts.sortedByDescending { playMap[it.id] ?: 0 }, main[n] ?: 0, bios[n]) }
            .sortedWith(compareByDescending<Artist> { it.mainCount }.thenBy { it.name })
        val itemsBy = items.groupBy { it.playlistId }
        return LibraryState(tracks, byId, albums, artists,
            pls.map { Playlist(it, itemsBy[it.id].orEmpty().sortedBy { i -> i.position }.map { i -> i.trackId }) },
            likes, playMap, history, favs.map { it.name }, overrides = ov, loaded = true)
    }

    /** Albums and artists only change when songs do. Plays, likes and history change all the time, so the
     *  grouping is kept for the same song list and only the play-ordered parts are redone. */
    private class Groups(val tracks: List<TrackEntity>, val byId: Map<String, TrackEntity>, val albums: List<Album>,
                         val artistMap: Map<String, List<TrackEntity>>, val main: Map<String, Int>)
    @Volatile private var groups: Groups? = null
    internal var groupBuilds = 0; private set

    private fun groupsFor(tracks: List<TrackEntity>): Groups {
        groups?.takeIf { it.tracks === tracks || it.tracks == tracks }?.let { return it }
        groupBuilds++
        val byId = tracks.associateBy { it.id }
        val albums = tracks.groupBy { it.album }.map { (name, ts) ->
            val sorted = ts.sortedWith(compareBy({ it.trackNo ?: 999 }, { it.title }))
            val f = sorted.first()
            Album(name, f.artist, f.single || ts.size == 1 && f.source == "catalog" && f.single, sorted, sorted.firstNotNullOfOrNull { it.artUri }, ts.maxOf { it.added }, f.source)
        }
        val tmp = LibraryState(tracks = tracks)
        val artistMap = LinkedHashMap<String, MutableList<TrackEntity>>()
        val main = HashMap<String, Int>()
        for (t in tracks) tmp.artistsOf(t).forEachIndexed { i, a -> artistMap.getOrPut(a) { ArrayList() } += t; if (i == 0) main[a] = (main[a] ?: 0) + 1 }
        return Groups(tracks, byId, albums.sortedBy { it.name.lowercase() }, artistMap, main).also { groups = it }
    }

    private fun changed() { changes.tryEmit(Unit) }

    // ---------------------------------------------------------------- "Not Interested"
    /** Song ids and shelf keys ("because:Artist", "album:Name", "discover"…) you asked not to be suggested. */
    val dismissed: StateFlow<Set<String>> = prefs.flow(Prefs.K.dismissed, "[]").map { j ->
        runCatching { JSONArray(j).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } }.getOrDefault(emptySet())
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    fun dismiss(key: String) = scope.launch {
        // newest last; old ones fall off so the list can't grow forever
        val keep = (dismissed.value - key).toList().takeLast(499) + key
        prefs.set(Prefs.K.dismissed, JSONArray(keep).toString())
    }
    /** Home's suggestion shelves, kept up to date in the background (so Home opens with them in place)
     *  and worked out off the main thread; a burst of changes, like a folder scan, is handled once. */
    @OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val home: StateFlow<Discovery.Home> = combine(state, dismissed) { l, d -> l to d }
        .debounce(150)
        .mapLatest { (l, d) -> Discovery.build(l, d, System.currentTimeMillis()) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, Discovery.Home())

    fun undismiss(key: String) = scope.launch { prefs.set(Prefs.K.dismissed, JSONArray((dismissed.value - key).toList()).toString()) }
    fun resetDismissed() = scope.launch { prefs.set(Prefs.K.dismissed, "[]") }

    // ---------------------------------------------------------------- your actions
    fun toggleLike(id: String) = scope.launch {
        if (state.value.isLiked(id)) db.activity().unlike(id) else db.activity().like(LikeEntity(id, System.currentTimeMillis()))
        changed()
    }

    fun toggleFavArtist(name: String) = scope.launch {
        if (name in state.value.favArtists) db.activity().unfav(name) else db.activity().fav(FavArtistEntity(name, System.currentTimeMillis()))
        changed()
    }

    suspend fun createPlaylist(name: String? = null, trackIds: List<String> = emptyList()): String {
        val n = state.value.playlists.size + 1
        val id = UUID.randomUUID().toString().replace("-", "").take(8)
        db.playlists().upsert(PlaylistEntity(id, name ?: "My Playlist #$n", "", System.currentTimeMillis()))
        if (trackIds.isNotEmpty()) db.playlists().setItems(id, trackIds)
        changed()
        return id
    }

    fun updatePlaylist(id: String, f: (PlaylistEntity) -> PlaylistEntity) = scope.launch {
        state.value.playlist(id)?.let { db.playlists().upsert(f(it.p)); changed() }
    }

    fun deletePlaylist(id: String) = scope.launch { db.playlists().clearItems(id); db.playlists().delete(id); changed() }

    fun setPlaylistTracks(id: String, ids: List<String>) = scope.launch { db.playlists().setItems(id, ids); changed() }

    fun addToPlaylist(id: String, ids: List<String>) = scope.launch {
        val cur = db.playlists().itemsOf(id).map { it.trackId }
        db.playlists().setItems(id, cur + ids.filter { it !in cur })
        changed()
    }

    fun removeFromPlaylist(id: String, index: Int) = scope.launch {
        val cur = db.playlists().itemsOf(id).map { it.trackId }.toMutableList()
        if (index in cur.indices) cur.removeAt(index)
        db.playlists().setItems(id, cur)
        changed()
    }

    fun movePlaylistTrack(id: String, from: Int, to: Int) = scope.launch {
        val cur = db.playlists().itemsOf(id).map { it.trackId }.toMutableList()
        if (from !in cur.indices || to !in cur.indices) return@launch
        cur.add(to, cur.removeAt(from))
        db.playlists().setItems(id, cur)
        changed()
    }

    /** Counted once a song has played for 30 s (or half of it), like the website. */
    suspend fun countPlay(id: String, at: Long = System.currentTimeMillis()) {
        db.activity().countPlay(id)
        db.activity().addHistory(listOf(HistoryEntity(trackId = id, at = at)))
        db.activity().trimHistory()
        changed()
    }

    /** Left before it counted as a play. Local only: not part of the synced account data. */
    suspend fun countSkip(id: String) { db.signals().ensure(id); db.signals().addSkip(id, System.currentTimeMillis()) }
    suspend fun countComplete(id: String) { db.signals().ensure(id); db.signals().addComplete(id) }
    suspend fun countReplay(id: String) { db.signals().ensure(id); db.signals().addReplay(id) }

    /** Another person's library is coming in: their skips aren't yours. */
    suspend fun clearSignals() = db.signals().clear()

    fun clearHistory() = scope.launch { db.activity().clearHistory(); db.activity().clearPlays(); db.signals().clear(); changed() }
    fun clearLikes() = scope.launch { db.activity().clearLikes(); changed() }

    // ---------------------------------------------------------------- sync format (same JSON as the website)
    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()

    /** Your library as the website's account JSON: liked, playlists, plays, history, favArtists (+ web-only fields kept as they were). */
    suspend fun export(): JSONObject {
        val out = JSONObject(prefs.get(Prefs.K.passthrough, "{}").ifBlank { "{}" })
        out.put("liked", JSONArray(db.activity().likesNow().sortedBy { it.at }.map { JSONObject().put("id", it.trackId).put("at", iso(it.at)) }))
        out.put("playlists", JSONArray(db.playlists().allNow().map { p ->
            JSONObject().put("id", p.id).put("name", p.name).put("description", p.description)
                .put("trackIds", JSONArray(db.playlists().itemsOf(p.id).map { it.trackId })).put("created", iso(p.created)).put("pinned", p.pinned)
                .apply { if (p.image != null) put("image", p.image) }
        }))
        out.put("plays", JSONObject().apply { db.activity().playsNow().forEach { put(it.trackId, it.count) } })
        out.put("history", JSONArray(db.activity().historyNow().map { JSONObject().put("id", it.trackId).put("at", iso(it.at)) }))
        out.put("favArtists", JSONArray(db.activity().favArtistsNow().sortedBy { it.at }.map { it.name }))
        return out
    }

    /** Replace your library with `data` (an account's, the guest's, or the old app's). Null = empty. */
    suspend fun import(data: JSONObject?) {
        val d = data ?: JSONObject()
        db.runInTransactionSuspend {
            db.activity().clearLikes(); db.activity().clearPlays(); db.activity().clearHistory(); db.activity().clearFavArtists()
            db.playlists().allNow().forEach { db.playlists().clearItems(it.id); db.playlists().delete(it.id) }
            d.optJSONArray("liked")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { db.activity().like(LikeEntity(it.getString("id"), Catalog.parseDate(it.optString("at")).takeIf { t -> t > 0 } ?: System.currentTimeMillis())) } }
            d.optJSONArray("playlists")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.optJSONObject(i) ?: continue
                    val id = p.optString("id")
                    if (id.isBlank()) continue
                    db.playlists().upsert(PlaylistEntity(id, p.optString("name", "Playlist"), p.optString("description", ""),
                        Catalog.parseDate(p.optString("created")).takeIf { it > 0 } ?: System.currentTimeMillis(), p.optBoolean("pinned"), p.optString("image").takeIf { it.isNotBlank() }))
                    val ids = p.optJSONArray("trackIds") ?: JSONArray()
                    db.playlists().setItems(id, (0 until ids.length()).map { ids.getString(it) })
                }
            }
            d.optJSONObject("plays")?.let { o -> db.activity().setPlays(o.keys().asSequence().map { PlayCountEntity(it, o.optInt(it)) }.toList()) }
            d.optJSONArray("history")?.let { a -> db.activity().addHistory((0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { HistoryEntity(trackId = it.getString("id"), at = Catalog.parseDate(it.optString("at"))) }) }
            d.optJSONArray("favArtists")?.let { a -> for (i in 0 until a.length()) db.activity().fav(FavArtistEntity(a.getString(i), System.currentTimeMillis() + i)) }
        }
        // fields only the website uses (effect presets, its settings…): keep them so syncing doesn't erase them
        val keep = JSONObject()
        for (k in listOf("recents", "fxPresets", "libRemoved", "settings")) d.opt(k)?.let { keep.put(k, it) }
        prefs.set(Prefs.K.passthrough, keep.toString())
    }
}

private suspend fun NocturneDb.runInTransactionSuspend(block: suspend () -> Unit) = withTransaction { block() }
