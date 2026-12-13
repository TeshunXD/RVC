# Nocturne Android: engineering audit against YumaPlayer

Nocturne 2.x, studied against [YumaPlayer](https://github.com/MuwMx/YumaPlayer) (GPL-3.0).
**No YumaPlayer source code is used in Nocturne.** Ideas only, written from scratch, so its licence does not apply.

The rule for this work: improve what exists. No second player, no second database, no second cache, no redesign.

## 1. What Nocturne already had

| Area | Implementation |
|---|---|
| App shell | One `Application` (`NocturneApp`) owning a `Graph`: database, settings, library, catalog, phone music, account, updates, song cache |
| UI | Jetpack Compose, Apple Music–style design (`ui/`), Navigation Compose, floating tab bar and mini player |
| Playback | One Media3 `ExoPlayer` in a `MediaSessionService` (`playback/PlaybackService.kt`); `PlayerConnection` is the UI's `MediaController` |
| Audio focus / noisy | `setAudioAttributes(..., handleAudioFocus = true)`, `setHandleAudioBecomingNoisy(true)`, `WAKE_MODE_NETWORK` |
| Gapless | ExoPlayer default (MP3 encoder delay/padding from LAME headers, FLAC natively) |
| Loudness | Sound Check: per-song gain to −14 LUFS from the catalog's measured loudness (`Items.gainFor`) |
| FLAC | Lossless setting picks the FLAC; if a FLAC fails it falls back to that song's MP3 |
| Queue | Media3 playlist; saved to DataStore on every change, restored at start and via `onPlaybackResumption` (headset/lock screen) |
| Song cache | Media3 `SimpleCache`, 400 MB fixed, `LeastRecentlyUsedCacheEvictor`, streamed songs only |
| Database | Room (`NocturneDb`): tracks, artists, playlists, likes, plays, history, favourite artists, folders. Indexed on album, artist, source, playlist, history time |
| Settings | DataStore Preferences (`Prefs`) |
| Phone music | MediaStore scan and folder picker (SAF), tags via `MediaMetadataRetriever`, played in place, never copied |
| Account | Nocturne's own website API (bearer token), sync of likes, playlists, plays, history, favourite artists; offline changes merged |
| Lyrics | LRC (line-synced) and plain lyrics, tap a line to seek |
| Updates | R2 manifest, signed-APK verification, PackageInstaller (user confirms every install) |

## 2. YumaPlayer, area by area

| YumaPlayer area | What it does | Nocturne before | Decision |
|---|---|---|---|
| Song cache (`AppModule`, `MusicServiceCacheSpec`) | User-chosen cache size, LRU | Fixed 400 MB; re-mixes and the unused MP3/FLAC left stale copies | **Improved.** `SongCacheEvictor`: limit from Settings (100 MB to 1 GB, default 250 MB), never evicts the playing song, keeps 500 MB of the phone free (50 MB floor), stale copies removed after each catalog refresh |
| Prefetch (`StreamPrefetcher`) | Fetches upcoming streams ahead of time | Next song only buffered near the end of the current one | **Added, limited.** First 1 MB of the *next* streamed song only, 3 s after a song starts, into the same song cache |
| Artwork caching | Coil with its own caches | Coil default caches; Now Playing created a second `ImageLoader` | **Improved.** One app-wide loader, 64 MB artwork disk cache of its own, memory cache capped at 15% |
| Equalizer (`EqualizerService`, `audiofx`) | Android `Equalizer`, `BassBoost`, `LoudnessEnhancer`, plus a custom parametric EQ processor | None | **Added:** Android `Equalizer` (device presets plus per-band) and `BassBoost` on Nocturne's audio session, Settings → Equalizer, shown only when the phone offers them. **Not adopted:** the custom parametric EQ processor (a large DSP addition; the platform EQ covers the need) |
| ReplayGain / normalisation | Normalisation from stream loudness | Sound Check (−14 LUFS) already | **Already present, kept** |
| Crossfade (`DualPlayerEngine`, `crossfade/`) | Two ExoPlayers ("dual deck") faded together | None | **Not done: needs approval.** ExoPlayer has no crossfade; it requires a second player instance, which the rules forbid without sign-off |
| Recovery (`NetworkStallReviver`, `PlaybackRecoveryEngine`) | Classifies errors, revives playback when the network returns | Network error ended playback | **Added:** 3 retries (2 s, 5 s, 10 s) from the same position, then waits for the network to return and resumes |
| Queue (`queue/`, `QueueShuffleOrders`, `LocalMixQueue`) | Persistent queue, shuffle orders, local "radio" continuation | Persistent queue; Playing Next listed songs in stored order even with shuffle on (**bug**) | **Fixed and added:** Playing Next follows the real play order (shuffle included); drag-to-reorder (off while shuffled, since the order is the shuffle's); Autoplay (∞) continues with related songs when the queue runs out |
| Lyrics (`LrcParser`, TTML, YRC, online providers) | LRC, word-timed LRC, TTML, several online lyric services | LRC lines only; `[offset:]` ignored; word timings would show as `<00:12.34>` in the text | **Improved:** `[offset:]` honoured; word-timed LRC parsed, with the active line filling in word by word. **Not adopted:** online lyric providers (KuGou, SimpMusic and others: third-party services Nocturne doesn't use), TTML/YRC (no Nocturne content uses them) |
| Audio-quality info (`AudioSignalPathState`, `BluetoothCodecs`) | Shows the signal path | "LOSSLESS" badge only | **Added:** the format actually playing, from the stream ("LOSSLESS · 24-bit · 48 kHz", "MP3 · 320 kbps · 44.1 kHz"). Bluetooth codec: not adopted (needs hidden or OEM APIs) |
| Metadata (local files) | Tag reading, artwork extraction | Tags and covers read; covers stored in the *cache* folder, and unchanged files were never re-read, so a cleared cache lost covers for good (**bug**); disc numbers dropped | **Fixed:** covers stored in app storage, files with a missing cover are re-read, disc numbers kept (disc 2 sorts after disc 1) |
| Gestures | Physics-based sheets | Now Playing closed only after a 140 dp drag | **Improved:** a fast downward flick closes it; snap-back uses the release velocity |
| Credentials (`SpotifySessionVault`, Tink AES-256-GCM) | Encrypted credential vault | Account token in plain text in DataStore (and in backups) | **Improved without a new dependency:** `TokenVault`, AES-256-GCM with an Android Keystore key; older plain tokens keep working and are re-encrypted; a backup restored on another phone asks you to sign in |
| Performance | Many targeted optimisations | Every play count or history entry regrouped the whole library | **Improved:** album and artist grouping is cached per song list; plays only re-sort |
| Providers (Spotify, YouTube Music, `flaccore` Qobuz resolvers, `morideobfuscator`) | Streams from third-party services, some by extracting or deobfuscating their streams | Nocturne's own catalog and account only | **Not adopted.** These rely on unofficial stream extraction, which the brief rules out. Nocturne's own sync was improved instead: changes made offline are sent as soon as the phone is online again |
| Last.fm, Shazam, Discord, "together" listening | Extra services | None | Not adopted (outside this upgrade; each would add accounts and dependencies) |

## 3. Known limits (not changed)

- **Sync merging keeps both sides:** something removed offline on one device comes back if the other device still has it.
- **Phone music isn't loudness-measured:** Sound Check doesn't level it, because the catalog's LUFS values exist only for Nocturne's own songs.
- **Prefetch of the next song** isn't cancelled mid-download when you skip again; it's at most 1 MB.

## 4. Files changed in this upgrade

- **New**
  - `playback/SongCache.kt`
  - `playback/AudioEffects.kt`
  - `playback/Autoplay.kt`
  - `data/TokenVault.kt`
  - `ui/Equalizer.kt`
- **Changed**
  - `NocturneApp.kt`
  - `playback/PlaybackService.kt`
  - `playback/PlayerConnection.kt`
  - `data/Account.kt`
  - `data/LegacyMigration.kt`
  - `data/Library.kt`
  - `data/LocalMusic.kt`
  - `data/Prefs.kt`
  - `ui/NowPlaying.kt`
  - `ui/Screens.kt`
  - `ui/Settings.kt`
  - `MainActivity.kt`
  - `app/build.gradle`
- **Tests**
  - `SongCacheTest`
  - `EngineUpgradeTest` and `EngineUpgradePureTest`
  - `LibraryDbTest` (+1)
  - `UiSmokeTest` (sturdier checks)
  - `ScreenshotTest` (opt-in with `-Pscreenshots`)
