#!/usr/bin/env python3
"""Scan ../Music and write library.json for the player.

For every track it records title/artist/album from the tags, duration,
integrated loudness (for Sound Check), a 160-bin waveform for the scrubber,
whether a lossless FLAC copy exists, and the date the file was added in git.

Run from anywhere:  python3 player/build_library.py
"""
import hashlib
import json
import re
import struct
import subprocess
import urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MUSIC = ROOT / "Music"
OUT = Path(__file__).resolve().parent / "library.json"
BINS = 160


# The site's address, so the Android app (served from 127.0.0.1) can reach the account API.
API = "https://nocturnemusic.pages.dev"

RETIRED_FOLDERS = set()
# Songs kept private (files stay in Music/): teshun's old singles, and Halftone's old tracks.
PRIVATE_SONGS = {"teshun/" + n for n in (
    "Breathe (feat. Pekoliaego)", "Time (feat. Endri)", "What I Done (feat. Pekoliaego)")} | {"Halftone/" + n for n in (
    "Deja Vu (feat. Saint Nyk)", "Leave Me B (feat. Pekoliaego)", "Hit Me Back (feat. CHOZ1N)",
    "What I Done x Breathe (feat. Pekoliaego)", "Weed", "Bliss (feat. Saint Nyk)",
    "Let's Go (feat. Slicer, Gage)", "Hertz (feat. Gage, Saint Nyk)", "Hurricane Katrina",
    "Open The Gates", "Lovesick")}

def probe(path):
    out = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration:format_tags",
         "-of", "json", str(path)],
        capture_output=True, text=True, check=True).stdout
    fmt = json.loads(out)["format"]
    tags = {k.lower(): v for k, v in fmt.get("tags", {}).items()}
    return float(fmt["duration"]), tags


def loudness(path):
    err = subprocess.run(
        ["ffmpeg", "-hide_banner", "-nostats", "-i", str(path), "-af", "ebur128",
         "-f", "null", "-"], capture_output=True, text=True).stderr
    m = re.findall(r"I:\s+(-?[\d.]+) LUFS", err)
    return float(m[-1]) if m else None


def peaks(path):
    raw = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", str(path), "-ac", "1", "-ar", "4000",
         "-f", "s16le", "-"], capture_output=True, check=True).stdout
    n = len(raw) // 2
    samples = struct.unpack(f"<{n}h", raw[: n * 2])
    step = max(1, n // BINS)
    out = []
    for i in range(BINS):
        chunk = samples[i * step:(i + 1) * step]
        if not chunk:
            out.append(0)
            continue
        rms = (sum(s * s for s in chunk) / len(chunk)) ** 0.5
        out.append(rms)
    top = max(out) or 1
    return [round(v / top, 3) for v in out]


def artist_photos(folder="artists"):
    """player/artists/<Artist Name>.jpg|png becomes that artist's picture (and the avatar for "you");
    player/albums/<Album Name>.jpg|png becomes that album's cover."""
    out = {}
    for img in sorted((Path(__file__).resolve().parent / folder).glob("*")):
        if img.suffix.lower() not in (".jpg", ".jpeg", ".png", ".webp"):
            continue
        raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(img), "-vf", "scale=1:1:flags=area",
                              "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], capture_output=True, check=True).stdout
        out[img.stem] = {"image": folder + "/" + urllib.parse.quote(img.name), "rgb": list(raw[:3])}
    bios = Path(__file__).resolve().parent / folder / "bios.json"  # {"Artist Name": "text for About"}
    if bios.exists():
        for name, bio in json.loads(bios.read_text(encoding="utf-8")).items():
            out.setdefault(name, {})["bio"] = bio
    return out


# Names kept in a song's title tag but not listed as artists in the player.
NOT_ARTISTS = {"choz1n"}


def featuring(names):
    keep = [n for n in re.split(r"\s*(?:,|&| x )\s*", names, flags=re.I) if n and n.lower() not in NOT_ARTISTS]
    return ", ".join(keep) or None


def lyrics_for(mp3):
    """Music/Lyrics/<song file name>.lrc (or a .lrc right next to the song).

    A song made of other songs (listed in Music/Lyrics/medleys.json as
    [[part file name, start seconds], ...]) gets its parts' lyrics stitched
    together, each shifted to where that part starts.
    """
    for lrc in (MUSIC / "Lyrics" / (mp3.stem + ".lrc"), mp3.with_suffix(".lrc")):
        if lrc.exists():
            return lrc.read_text(encoding="utf-8").strip()
    medleys = MUSIC / "Lyrics" / "medleys.json"
    parts = json.loads(medleys.read_text(encoding="utf-8")).get(mp3.stem) if medleys.exists() else None
    if not parts:
        return None
    lines = []
    for i, (name, start) in enumerate(parts):
        lrc = MUSIC / "Lyrics" / (name + ".lrc")
        if not lrc.exists():
            continue
        end = parts[i + 1][1] if i + 1 < len(parts) else float("inf")
        for line in lrc.read_text(encoding="utf-8").splitlines():
            m = re.match(r"\[(\d+):(\d+(?:\.\d+)?)\](.*)", line)
            if not m:
                continue
            t = int(m.group(1)) * 60 + float(m.group(2)) + start
            if t < end:
                lines.append((t, m.group(3)))
    if not lines:
        return None
    lines.sort(key=lambda x: x[0])
    return "\n".join(f"[{int(t // 60):02d}:{t % 60:05.2f}]{text}" for t, text in lines)


def track_no(tags):
    m = re.match(r"\s*(\d+)", tags.get("track", "") or "")
    return int(m.group(1)) if m else None


def added(path):
    """The day a song was first committed. Git's normal rename detection can mistake a new song for another
    one that was removed, and return that one's date, so new songs need a near-identical file to count as a
    rename. Songs from before 2026-12-22 keep the dates they were published with."""
    def first(*opts):
        lines = subprocess.run(
            ["git", "log", "--follow", *opts, "--diff-filter=A", "--format=%aI", "--",
             str(path.relative_to(ROOT))], cwd=ROOT, capture_output=True, text=True).stdout.split()
        return lines[-1] if lines else None
    strict = first("-M95%")
    return strict if strict and strict >= "2026-12-22" else first()


def released(tags):
    """A full release date in the file's tags (2026-09-06) wins over the day it was uploaded."""
    d = tags.get("date", "")
    return d + "T12:00:00+00:00" if re.fullmatch(r"\d{4}-\d\d-\d\d", d) else None


def version(path):
    """First 10 hex of the file's MD5: changes whenever the file does, so players and caches
    (the app's song cache, browsers) never mix an old copy with a new one."""
    h = hashlib.md5()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()[:10]


def song_cover(mp3):
    """player/covers/<Album>/<file name>.jpg|png: a cover for one song instead of its album's."""
    for ext in (".jpg", ".jpeg", ".png", ".webp"):
        img = Path(__file__).resolve().parent / "covers" / mp3.parent.name / (mp3.stem + ext)
        if img.exists():
            raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(img), "-vf", "scale=1:1:flags=area",
                                  "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], capture_output=True, check=True).stdout
            return {"image": "covers/" + urllib.parse.quote(mp3.parent.name) + "/" + urllib.parse.quote(img.name), "rgb": list(raw[:3])}
    return None


def main():
    tracks = []
    for mp3 in sorted(MUSIC.rglob("*.mp3")):
        dur, tags = probe(mp3)
        if mp3.parent.name.lower() in RETIRED_FOLDERS or f"{mp3.parent.name}/{mp3.stem}" in PRIVATE_SONGS:
            continue
        flac = mp3.with_suffix(".flac")
        title = tags.get("title", mp3.stem)
        album = tags.get("album") or title  # untagged = a single
        feat = re.search(r"\(feat\. ([^)]+)\)", title)
        tracks.append({
            "id": re.sub(r"[^a-z0-9]+", "-", f"{album}-{title}".lower()).strip("-"),
            # the artist line already names featured artists, so the title drops "(feat. …)"
            "title": re.sub(r"\s*\(feat\. [^)]+\)", "", title),
            "name": re.sub(r"\s*\(feat\. [^)]+\)", "", title),
            "artist": tags.get("artist", "Unknown artist"),
            "featuring": featuring(feat.group(1)) if feat else None,
            "album": album,
            "single": not tags.get("album"),
            "duration": round(dur, 2),
            "src": "../" + str(mp3.relative_to(ROOT)) + "?v=" + version(mp3),
            "lossless": "../" + str(flac.relative_to(ROOT)) + "?v=" + version(flac) if flac.exists() else None,
            "lufs": loudness(mp3),
            "peaks": peaks(mp3),
            "added": released(tags) or added(mp3),
            "comment": tags.get("comment"),
            "lyrics": lyrics_for(mp3),
            "track": track_no(tags),
            "cover": song_cover(mp3),
        })
        print(f"  {title}  ({dur:.0f}s, {tracks[-1]['lufs']} LUFS)")
    # a featured name written in other letter case ("slicer") is the same artist as "Slicer"
    known = {t["artist"].lower(): t["artist"] for t in tracks}
    known.update({p.lower(): p for p in artist_photos()})
    for t in tracks:
        if t["featuring"]:
            t["featuring"] = ", ".join(known.get(n.lower(), n) for n in t["featuring"].split(", "))
    # numbered tracks first, in order, within each album; the rest keep file-name order
    tracks.sort(key=lambda t: (t["src"].rsplit("/", 1)[0], t["album"], t["track"] is None, t["track"] or 0))
    OUT.write_text(json.dumps({"api": API, "tracks": tracks, "artists": artist_photos(), "albums": artist_photos("albums")}, indent=1))
    print(f"wrote {OUT.relative_to(ROOT)} with {len(tracks)} tracks")


if __name__ == "__main__":
    main()
