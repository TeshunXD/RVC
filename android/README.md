# Nocturne for Android

A fully native app built with Kotlin, Jetpack Compose and Media3. It plays the Nocturne library, the music already on the phone, and folders you pick. It updates itself from Nocturne's own server.

**No music is bundled into the APK.** The release APK is about 3 MB. Catalog songs stream from the library and are cached as you play them (up to 400 MB, LRU). Songs on the phone play where they are.

## Architecture

```
app/src/main/java/app/nocturne/player/
  NocturneApp.kt        Graph: database, settings, library, catalog, accounts, updates, song cache
  MainActivity.kt       Compose scaffold: bottom navigation, mini player, now playing, sheets
  data/
    Db.kt               Room: tracks, artists, playlists (+ items), likes, plays, history, followed artists, folders
    Prefs.kt            DataStore: settings, saved queue/position, account token, one-time flags
    Catalog.kt          library.json -> tracks (cached copy in filesDir for offline start)
    LocalMusic.kt       MediaStore scan (dev-<id>) and SAF folders (fld-<sha>), read in place
    Library.kt          LibraryState for the screens + every user action; website sync JSON import/export
    Account.kt          sign in/up/out, per-account libraries, debounced sync with the Worker /api (D1)
    LegacyMigration.kt  one-time import of the old WebView app's data (see "Upgrading from 1.x")
  playback/
    PlaybackService.kt  MediaSessionService + ExoPlayer: focus, becoming-noisy, cache, Sound Check,
                        FLAC->MP3 fallback per song, queue save/restore, playback resumption, play counts
    PlayerConnection.kt MediaController used by the UI (same session as the notification, lock screen, Bluetooth)
  update/
    UpdateManager.kt    check, download (WorkManager), verify, PackageInstaller, periodic check, notifications
  ui/                   Home, Discover, Search, Library, Album, Artist, Playlist, Liked, Recently played,
                        Genre, grids, Now Playing (lyrics, queue), mini player, Settings
```

**Playback.** ExoPlayer handles MP3, FLAC, WAV, M4A/AAC and OGG/Opus, with gapless playback between tracks. Audio focus is on: the app pauses for calls and ducks for notifications. Unplugging headphones or disconnecting Bluetooth pauses playback. Media3's notification provides the lock-screen, notification, Bluetooth and headset controls. The queue, current song, position, shuffle and repeat are saved continuously and restored on launch. Pressing play on a headset after the app was closed resumes the last session (`onPlaybackResumption`).

**Song ids are the website's.** Playlists, likes and history sync both ways in the same JSON the website uses. Fields only the website uses (effect presets and similar) are carried through unchanged.

## Your data across updates

Everything lives in the app's private storage, so an update keeps all of it:

- Room database `nocturne.db`: playlists, likes, plays, history, folders.
- DataStore `datastore/nocturne.preferences_pb`: settings, the session, and the account token.
- `filesDir/catalog.json`, `guest-library.json`, and imported songs.

Room schema changes ship as `Migration`s in `NocturneDb.MIGRATIONS`. The app never uses destructive fallback. Schemas are exported to `app/schemas/` so each migration can be tested against the real previous schema. Android backup (`backup_rules.xml`, `data_extraction_rules.xml`) covers the database, settings and account, but not songs.

### Upgrading from 1.x (the WebView app)

2.0.0 has the same package id (`app.nocturne.player`) and the same signing key as 1.2, so it installs over 1.x.

On first launch, `LegacyMigration` reads the old app's data with a hidden WebView on the old origin (`127.0.0.1:47621…47625`):

- localStorage: library, account, settings;
- IndexedDB: imported songs and their pictures.

It moves that data into Room, DataStore and `filesDir/imported/`. It runs once, and it deletes nothing from the old storage.

## In-app updates

Nocturne updates from its own server, not the Play Store:

```
R2 bucket  nocturne-updates           (served read-only by the Worker, worker/updates.js)
  latest.json                         -> https://nocturne.teshunellison9.workers.dev/updates/latest.json
  latest-<channel>.json               optional other channels (e.g. beta)
  releases/nocturne-2.0.0.apk         immutable: a version is never overwritten
  releases/nocturne-2.0.1.apk
```

`latest.json`:

```json
{
  "versionName": "2.0.1",
  "versionCode": 20001,
  "channel": "stable",
  "url": "https://nocturne.teshunellison9.workers.dev/updates/releases/nocturne-2.0.1.apk",
  "size": 2890788,
  "sha256": "e6925b97…",
  "notes": "- What changed",
  "minSdk": 24,
  "published": "2026-12-13T13:14:12Z"
}
```

`versionCode` is `major*10000 + minor*100 + patch`, so 2.0.0 is 20000 and 2.1.3 is 20103.

### What the app does

1. **Check.** The app checks on startup (after 4 s), every 12 hours with WorkManager when there is a network, and when you tap *Settings > Check for updates*. It shows a snackbar or a notification, with the release notes.
2. **Download.** The download runs in WorkManager, so it continues in the background. It shows progress, can be cancelled, resumes from where it stopped (HTTP Range), and retries with backoff. With *Download updates automatically* on, background checks pre-download on unmetered networks.
3. **Verify.** Before an APK is offered for install, the app checks:
   - the size;
   - the SHA-256 from `latest.json`;
   - that the package name is `app.nocturne.player`;
   - that the version code matches the manifest and is higher than the installed one;
   - that the signing certificate matches the installed app's.

   A file that fails any of these is deleted and reported.
4. **Install.** The app writes the APK into a `PackageInstaller` session. `InstallReceiver` shows Android's own confirmation and handles the result:
   - success;
   - cancelled, in which case the update stays ready to install;
   - not enough storage;
   - a conflict or incompatibility;
   - blocked.
5. **Clean up.** After an update, any downloaded APK at or below the installed version is deleted.

Android always asks for confirmation, and the first time it asks you to allow *Install unknown apps* for Nocturne. The app sends you to that setting. Updates never install silently on a normal phone. That requires device-owner or managed-device policies, which this app doesn't use.

## Releasing a new version

The same key must sign every release. Android refuses an update signed with any other key, and the only way back is uninstalling, which loses the data. The workflow refuses to publish unless the APK's certificate SHA-256 is `5c93c4b10c661b48e976d099c02bb25de05bd0d8f98ebac4d7ddf739b31faf78`.

### One-time setup

1. Keep `nocturne-release.jks` and its passwords safe, outside the repository (`android/keystore/` is gitignored), and keep a backup copy offline.
2. In GitHub, go to *Settings > Secrets and variables > Actions* and add these secrets:
   - `NOCTURNE_KEYSTORE_BASE64`: `base64 -w0 nocturne-release.jks`;
   - `NOCTURNE_KEYSTORE_PASSWORD`, `NOCTURNE_KEY_ALIAS` (`nocturne`), `NOCTURNE_KEY_PASSWORD`;
   - `CLOUDFLARE_API_TOKEN`: a token with *Workers R2 Storage: Edit*;
   - `CLOUDFLARE_ACCOUNT_ID`.
3. Deploy the Worker once with the `UPDATES` R2 binding (it is in `wrangler.jsonc`).

### Each release

Edit `android/release/RELEASE.md`: put the new version on the first line and the notes below it.

```
version: 2.0.2

- Fixed …
- Added …
```

Commit and push it. You can also push a tag (`git tag android-v2.0.2 -m "notes"`) or use *Actions > Android release > Run workflow*. The workflow then:

1. runs the unit tests;
2. builds `assembleRelease -PversionName=2.0.1`;
3. checks the certificate;
4. stores the APK as a build artifact;
5. runs `release/publish.mjs`, which:
   - uploads the APK;
   - downloads it again and checks its SHA-256;
   - only then replaces `latest.json`.

The script refuses to overwrite an existing version or to publish a version that isn't newer.

To publish by hand from a computer that has the key:

```
cd android
./gradlew assembleRelease -PversionName=2.0.1      # uses keystore/keystore.properties
CLOUDFLARE_API_TOKEN=… CLOUDFLARE_ACCOUNT_ID=… \
  node release/publish.mjs --apk app/build/outputs/apk/release/app-release.apk --version 2.0.1 --notes notes.md
```

Use `--dry-run` to see the manifest without uploading.

## Building and testing

```
cd android
./gradlew testDebugUnitTest      # logic, database, and a full-app UI walk (Robolectric)
./gradlew assembleDebug          # app.nocturne.player.debug, installs next to the release app
./gradlew assembleRelease        # signed when keystore/keystore.properties or NOCTURNE_* env vars exist
```
