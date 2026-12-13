# Nocturne (working name)

A desktop music player for the tracks in `../Music`. The layout follows the familiar
three-pane streaming style (library sidebar, main view, now-playing panel, control bar).
On top of that it adds Apple Music-style extras: a full-screen player, synced lyrics,
lossless playback, Sound Check and an EQ.

No build step and no dependencies: plain HTML/CSS/JS modules.

## Run it

```bash
python3 player/build_library.py   # rescans Music/ → player/library.json (rerun after adding songs)
python3 player/serve.py           # http://localhost:8000/player/
```

`serve.py` is a small static server with HTTP Range support, so seeking works.
You can drag audio files onto the window too. They're stored in the browser (IndexedDB)
and stay after a reload.

## On your phone

Below 760 px wide the app switches to a phone layout: a bottom tab bar (Home, Search,
Your Library), a floating mini-player (tap to open it, swipe it sideways to skip), and menus
and settings that open as bottom sheets. Tap a song to play it. The full-screen player
closes with a swipe down, and its lyrics and queue views replace the artwork.

To open it on a phone, run `serve.py` on your computer and visit
`http://<your-computer's-IP>:8000/player/` on the same Wi-Fi.
Use "Add to Home Screen" and it opens full screen like an app.

## Android app

`android/` wraps the player in a real Android app (package `app.nocturne.player`, Android 7+), with a
lock-screen/notification player, headset buttons, and playback that keeps going with the screen off.

| Build | Size | Songs |
| --- | --- | --- |
| `stream` (recommended) | ~110 KB | Streams every song, FLAC included, from this repo on GitHub. Needs internet. Songs you push to `Music/` (and re-run `build_library.py`) show up next launch, with no new APK. |
| `standard` | ~42 MB | MP3s built in, works offline. |
| `lossless` | ~250 MB | MP3s + FLAC built in. |

All three can also show the music already on the phone (Library → Allow).

```sh
cd android
./gradlew assembleStreamRelease      # app/build/outputs/apk/stream/release/app-stream-release.apk
./gradlew test                       # server + Android behaviour tests (Robolectric)
```

The stream build reads from `teshunxd/rvc` on branch `claude/dazzling-bohr-1wtejy`. To use another
branch or repo: `./gradlew -PmusicSource=https://raw.githubusercontent.com/<owner>/<repo>/refs/heads/<branch>/ assembleStreamRelease`.
The repo has to be public for streaming to work.

Release builds are signed with `android/keystore/` (not committed). Keep that file: Android only
installs an update over the app if it is signed with the same key.

## Features

- **Phone design**: liquid-glass tab bar (Home, New, Radio, Library, Search), floating mini player, and a
  full-screen player with Artwork / Lyrics / Up next / Effects / Info tabs. Glass is tunable under
  Settings → Liquid glass (material, refraction, frost, tint, film). Icons are Phosphor (MIT).
- **Effects**: speed, pitch (independent of speed), reverb, lyrics delay, sleep timer, and presets
  (Slowed + Reverb, Sped Up, Nightcore, plus your own).
- **Radio**: endless stations from your library, an artist, an album, or the song that's playing.
- **Offline**: download an album or song from the stream build to keep it on the device.

- **Library**: Liked Songs, playlists (create, rename inline, describe, drag to reorder,
  drag songs onto a playlist in the sidebar), albums, singles and artists. Filter, search and sort
  the sidebar. Collapse it to icons.
- **Views**: Home (quick picks, "Made for you" smart mixes, recently played), Search
  (browse tiles, top result, songs, artists, albums), album, artist and playlist pages with
  colour-matched gradient headers and a sticky title bar.
- **Suggestions** (the same rules as the Android app, in `js/discover.js`): Continue listening,
  Your heavy rotation, Because you listened to…, Discover something new, Albums you might love,
  Forgotten favorites and Your mix. Each shelf says why it's there and only appears when your real
  listening supports it. Not interested hides a shelf or a song; Settings → Hidden suggestions brings
  them back. Skips, songs heard through and repeats are noted on this device only.
- **Search** forgives typos and accents, shows one result per recording, and labels songs stored on
  this device.
- **Queue**: shuffle, repeat all/one, Play next, Add to queue, a "Next in queue" panel,
  and multi-select with Ctrl/Shift-click.
- **Full-screen player** (F): blurred, animated artwork background, a waveform scrubber,
  synced lyrics (click a line to jump to it), Up Next, and a spectrum visualizer.
- **Lyrics** (Y): paste plain text or LRC, or import a `.lrc` file. **Tap to sync** times
  each line while the song plays (Space to stamp, Backspace to undo).
- **Sound** (E): crossfade (0–12 s), Sound Check loudness matching (from the measured LUFS),
  lossless FLAC streaming with automatic MP3 fallback, a 10-band EQ with presets, playback
  speed (pitch kept), a sleep timer, and the accent colour.
- **Other**: lock-screen and media keys (Media Session), keyboard shortcuts (press `?`),
  and everything saved locally: queue position, likes, playlists, lyrics and play counts.

## Tests

    node --test player/tests/*.test.mjs

The suggestion and search rules (`js/discover.js`), checked against the same cases as the Android app's tests.

## Renaming

Change `APP_NAME` at the top of `js/app.js` and the `<title>` in `index.html`.
