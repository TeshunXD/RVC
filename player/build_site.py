#!/usr/bin/env python3
"""Build the website version of the player into site/ (for Cloudflare Pages or any static host).

    python3 player/build_site.py

Cloudflare Pages refuses files over 25 MiB, so the site holds the player and the MP3s, and the
FLAC masters (used by the Lossless setting) stream from the repo on GitHub instead.
Set MUSIC_SOURCE to change where they come from (the repo root on a branch, ending in "/").
"""
import json
import os
import shutil
import sys
import urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "site"
LIMIT = 25 * 1024 * 1024
SOURCE = os.environ.get(
    "MUSIC_SOURCE",
    "https://raw.githubusercontent.com/teshunxd/rvc/refs/heads/claude/dazzling-bohr-1wtejy/",
)
if not SOURCE.endswith("/"):
    SOURCE += "/"


def main():
    if OUT.exists():
        shutil.rmtree(OUT)
    player = OUT / "player"
    player.mkdir(parents=True)
    for name in ["index.html", "styles.css", "manifest.webmanifest", "icon-512.png", "apple-touch-icon.png", "favicon.png", "cover.jpg"]:
        shutil.copy2(ROOT / "player" / name, player / name)
    shutil.copytree(ROOT / "player" / "js", player / "js")
    for extra in ("artists", "albums", "covers"):
        if (ROOT / "player" / extra).exists():
            shutil.copytree(ROOT / "player" / extra, player / extra)

    # Android app updates that ship with the site (served by worker/updates.js when R2 has none)
    if (ROOT / "updates").exists():
        shutil.copytree(ROOT / "updates", OUT / "updates")

    lib = json.loads((ROOT / "player" / "library.json").read_text())
    for t in lib["tracks"]:
        for key in ("src", "lossless"):
            rel = t.get(key)
            if not rel:
                continue
            path, _, ver = rel.partition("?")
            src = (ROOT / "player" / path).resolve()
            if not src.exists():
                sys.exit(f"missing: {src}")
            if key == "src" and src.stat().st_size <= LIMIT:
                dest = OUT / src.relative_to(ROOT)
                dest.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(src, dest)
            else:
                t[key] = SOURCE + urllib.parse.quote(src.relative_to(ROOT).as_posix()) + ("?" + ver if ver else "")
    (player / "library.json").write_text(json.dumps(lib))

    # The site's front door opens the player.
    (OUT / "_redirects").write_text("/ /player/ 302\n")
    (OUT / "_headers").write_text(
        "/player/*\n  Cache-Control: no-cache\n/Music/*\n  Cache-Control: public, max-age=86400\n"
    )
    total = sum(f.stat().st_size for f in OUT.rglob("*") if f.is_file())
    print(f"site/ built: {sum(1 for f in OUT.rglob('*') if f.is_file())} files, {total / 1048576:.1f} MB")


if __name__ == "__main__":
    main()
