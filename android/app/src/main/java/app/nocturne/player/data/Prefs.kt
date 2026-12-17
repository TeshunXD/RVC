package app.nocturne.player.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("nocturne")

/** Settings, the playback session and small bits of state, in DataStore (survives updates). */
class Prefs(private val ctx: Context) {
    object K {
        val lossless = booleanPreferencesKey("lossless")
        val soundCheck = booleanPreferencesKey("sound_check")
        val cacheLimitMb = intPreferencesKey("cache_limit_mb")
        val autoplay = booleanPreferencesKey("autoplay")
        val eqOn = booleanPreferencesKey("eq_on")
        val eqPreset = intPreferencesKey("eq_preset")               // -1 = your own levels
        val eqLevels = stringPreferencesKey("eq_levels")            // millibels per band, "300,0,-200,…"
        val bassBoost = intPreferencesKey("bass_boost")             // 0..1000
        val deviceMusic = booleanPreferencesKey("device_music")
        val autoUpdate = booleanPreferencesKey("auto_update")
        val updateChannel = stringPreferencesKey("update_channel")
        val accent = stringPreferencesKey("accent")
        val searches = stringPreferencesKey("recent_searches")      // JSON array
        val dismissed = stringPreferencesKey("dismissed_recs")      // JSON array of song ids and shelf keys you said no to
        // playback session
        val queue = stringPreferencesKey("queue")                    // JSON array of ids
        val queueIndex = intPreferencesKey("queue_index")
        val position = longPreferencesKey("position")
        val shuffle = booleanPreferencesKey("shuffle")
        val repeat = intPreferencesKey("repeat")
        val speed = floatPreferencesKey("speed")
        // accounts
        val token = stringPreferencesKey("token")
        val user = stringPreferencesKey("user")                      // JSON {username, admin}
        val owner = stringPreferencesKey("owner")                    // whose library the database holds
        val syncDirty = booleanPreferencesKey("sync_dirty")
        val syncUpdated = longPreferencesKey("sync_updated")
        val passthrough = stringPreferencesKey("passthrough")        // website-only fields, kept for sync
        val catalogOverrides = stringPreferencesKey("catalog_overrides") // {lyrics, hidden}
        // one-time jobs
        val migratedLegacy = booleanPreferencesKey("migrated_legacy")
        val dismissedUpdate = intPreferencesKey("dismissed_update")
        val discordAuth = stringPreferencesKey("discord_auth")       // sealed JSON {access, refresh, expires, username}
        val discordPending = stringPreferencesKey("discord_pending") // {state, verifier} while Discord's sign-in page is open
        val discordPresence = booleanPreferencesKey("discord_presence")
    }

    val data: Flow<Preferences> get() = ctx.store.data
    suspend fun now(): Preferences = ctx.store.data.first()
    suspend fun edit(block: (MutablePreferences) -> Unit) { ctx.store.edit { block(it) } }
    fun <T> flow(key: Preferences.Key<T>, default: T): Flow<T> = ctx.store.data.map { it[key] ?: default }
    suspend fun <T> get(key: Preferences.Key<T>, default: T): T = now()[key] ?: default
    suspend fun <T> set(key: Preferences.Key<T>, value: T?) = edit { if (value == null) it.remove(key) else it[key] = value }
}
