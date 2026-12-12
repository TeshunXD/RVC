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

## Features

- **Library**: Liked Songs, playlists (create, rename inline, describe, drag to reorder,
  drag songs onto a playlist in the sidebar), albums, singles and artists. Filter, search and sort
  the sidebar. Collapse it to icons.
- **Views**: Home (quick picks, "Made for you" smart mixes, recently played), Search
  (browse tiles, top result, songs, artists, albums), album, artist and playlist pages with
  colour-matched gradient headers and a sticky title bar.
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

## Renaming

Change `APP_NAME` at the top of `js/app.js` and the `<title>` in `index.html`.
