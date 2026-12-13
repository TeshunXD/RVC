# Nocturne: engineering audits

Sections 1–4: the Android app studied against YumaPlayer (2.x). Section 5: the Nocturne 3.0 upgrade, Android and website.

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

## 5. Nocturne 3.0: suggestions, search and signals (Android and website)

The 3.0 brief asked for a Home that explains its suggestions, one search across every source, library sorting,
discovery that learns from skips, songs heard through and repeats, player polish, speed, the same behaviour on the
website and the app, and tests for all of it. The rules: improve what exists (no second player, database or app),
no fake data or placeholder buttons, no invented integrations, no destructive migrations.

### Where 3.0 started (2.3)

| Area | Before |
|---|---|
| Home | Android: Top Picks, Recently Played, On Repeat, Recently Added, playlists, artists. Website: quick picks, four fixed mixes, most played. No shelf said why it was there |
| Search | Substring matching: one typo found nothing, accents had to match, and the same song from two places was listed twice |
| Sorting | Android: fixed orders. Website: Albums (recently added, A–Z, artist, most played), Artists (most songs, A–Z, most played) |
| Listening signals | Play counts (after 30 s or half a song) and history only. Skips, songs heard through and repeats weren't recorded |
| Player | Website: speed, pitch, reverb, crossfade, EQ, sleep timer. Android: EQ and sleep timer, no speed control |
| Sources | Nocturne's streamed library; on Android, songs on the phone (MediaStore) and picked folders; on the website, files imported into the browser. No third-party services |

### What changed

The rules live in one file per platform, `data/Discovery.kt` and `data/Search.kt` on Android and `player/js/discover.js`
on the website, and both test suites check them against the same cases.

**Home.** Every suggestion shelf says why it's there. Without enough real listening a shelf is left out, never padded.
- *Continue listening*: albums of 3+ songs played in the last 14 days, with 2+ songs heard and some not. Play starts at the first song not heard yet.
- *Your heavy rotation*: songs played twice or more in the last 30 days (3+ needed). Otherwise the old On Repeat / Your most played shelf stays.
- *Because you listened to (artist)*: your two most-played artists of the last 14 days. It suggests songs by artists who share songs or albums with them, or in their genres, and nothing you've played this week (3+ needed).
- *Forgotten favorites*: songs liked over a month ago or played 3+ times, and not played for a month. A song missing from the history counts only when the history itself reaches back a month.
- *Discover something new*: songs never played or liked, closest to your genres and artists first. The order changes daily, not on every visit.
- *Albums you might love*: albums with nothing played or liked yet, by artists or in genres you play. An album whose every song is already on a shelf above is left out.
- *Your mix*: weighted by plays, likes, favorite artists, songs heard through and repeats. Skips count against a song.
- No song appears on two song shelves.
- *Not interested*: on each shelf (hides the shelf) and on each suggested song (hides the song). Settings → Hidden suggestions → Show again brings them back.

**Listening signals.**
- *Skip*: leaving a song going forward before its play counted (30 s, or half a short song). Going back isn't a skip.
- *Heard through*: the song ended by itself or crossfaded into the next.
- *Replay*: repeat-one started it again.
- A song skipped 3+ times, and more than twice as often as it was heard through or played, isn't suggested. It also isn't picked by Autoplay (Android) or stations (website).
- Storage: on Android, a new Room table `signals` (migration 1 → 2 only adds it). On the website, `signals` and `dismissed` in localStorage.
- Signals and Not interested stay on the device: they're not part of the account sync. Clearing listening history clears the signals, and so does switching account, because they belong to the history they came from. Hidden suggestions stay hidden until you bring them back.

**Search.**
- Every word typed has to fit some word: exactly, as the start of a word, inside a word (3+ letters), or with a typo (one for 4–7 letters, two for 8+, and a swap of two letters counts as one).
- Accents, case and punctuation are ignored. Lyrics are searched for queries longer than 3 characters.
- Ranking favours title matches, then songs you play more, played in the last 30 days, or liked.
- One result per recording (same title and main artist): the copy on this device wins, then the one you play more. The result says where it is and where else it is (*Your files* / *On this phone*, *also in Nocturne*).
- Artists, albums (by name or artist), playlists and genres use the same matching. Suggestions while typing ignore accents too.

**Sorting.** Android has sort menus for Songs (Recently Added, Recently Played, Most Played, Title, Artist, Album,
Release Date), Albums and Artists (`data/LibrarySort.kt`). The website's Albums page gains Recently played and Release
date, and its Artists page gains Recently played. Release date uses the year tag of phone and imported music. The
streamed library has no years, so its songs keep the Recently added order.

**Player.** Android gains playback speed (0.75–2×, kept between sessions, in Now Playing's menu); the website already
had it. On the website, repeat-one now counts each time a song is played (it counted once; phones already counted each).

**Speed.**
- Android: Home is worked out off the main thread, 150 ms after the last change, so it's ready before you open it. Search runs off the main thread 120 ms after you stop typing.
- Website: Home's suggestions are kept until your listening, likes, library or hidden suggestions change, or the day changes.

### Not done, and why

- **Crossfade on Android**: still needs a second ExoPlayer, which needs approval first (see section 2).
- **Syncing skips and Not interested between devices**: the account API (`worker/api.js`) and its D1 data would have to store them. For now they stay per device.
- **Third-party music services**: none were added. Nocturne plays its own library and your own files. A licensed provider would need:
  - an agreement and API credentials, kept in the Worker and never in the app or page;
  - a server-side proxy for its streams;
  - its own `source` value, with a label in `Search.sourceLabel` / `sourceLabel`, which search, dedupe and the result labels already use.
- **Genre-based suggestions**: the streamed library's songs have no genre tags, so genre matching only applies to phone and imported music that has them. Adding genres to the catalog would let *Because you listened to* and *Discover* rank by genre as well.
- **A small library**: with 15 songs and mostly one artist, *Because you listened to* rarely finds 3 songs, so it stays hidden until there's more to suggest.
- **Cover art**: the singles Ain't Playing, Breathe, Time and What I Done have no artwork file and no embedded picture. They show a generated cover until `player/albums/<album name>.jpg` is added.

### Tests

- **Android unit tests: 38, all passing.**
  - `DiscoveryTest` (5) covers every shelf rule, no repeats across shelves, Not interested and skips.
  - `MigrationTest` (2): a real version-1 database, holding likes, plays, history, a playlist, songs and a folder, opens as version 2 with everything intact.
  - `SearchSortSignalsTest` (6).
  - The existing suites.
- **Website**: `node --test player/tests/*.test.mjs`, 8 tests on the same cases as the Android ones.
- **Browser check of the website** (Playwright, run locally and against the live site): 30 checks with seeded listening. They cover every shelf and its reason, Not interested and Show again, typo and accent search, the skip being recorded, the phone layout, and no page errors.
- **Screenshots**: `ScreenshotTest` with `-Pscreenshots`, including Home's new shelves and a search with a typo.

### Files changed in 3.0

- **Android, new**
  - `data/Discovery.kt`
  - `data/Search.kt`
  - `data/LibrarySort.kt`
  - `playback/Signals.kt`
  - `schemas/.../2.json`
- **Android, changed**
  - `data/Db.kt` (table `signals`, migration 1 → 2)
  - `data/Library.kt`
  - `data/Account.kt`
  - `data/Prefs.kt`
  - `playback/PlaybackService.kt`
  - `playback/PlayerConnection.kt`
  - `ui/Components.kt`
  - `ui/Screens.kt`
  - `ui/Settings.kt`
  - `ui/NowPlaying.kt`
- **Android tests**
  - `DiscoveryTest`
  - `MigrationTest`
  - `SearchSortSignalsTest`
  - `ScreenshotTest`
- **Website, new**
  - `player/js/discover.js`
  - `player/tests/discover.test.mjs`
- **Website, changed**
  - `player/js/app.js`
  - `player/js/store.js`
  - `player/styles.css`
