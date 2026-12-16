#!/usr/bin/env python3
"""Ship an app update with the website, no GitHub secrets needed.

Builds and signs the APK here (with android/keystore/, which never leaves this machine), checks the
signing certificate, and writes updates/latest.json + updates/releases/nocturne-<version>.apk.
Commit and push: the site deploys, and the app's updater sees the new version.

  python3 android/release/local_release.py            # version and notes from android/release/RELEASE.md
"""
import datetime, hashlib, json, os, re, shutil, subprocess, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "android"
CERT = "5c93c4b10c661b48e976d099c02bb25de05bd0d8f98ebac4d7ddf739b31faf78"

text = (ANDROID / "release" / "RELEASE.md").read_text()
version = re.match(r"\s*version:\s*([0-9]+\.[0-9]+\.[0-9]+)", text).group(1)
notes = text.split("\n", 1)[1].strip()
major, minor, patch = map(int, version.split("."))
code = major * 10000 + minor * 100 + patch

if "--no-build" not in sys.argv:
    cmd = ["./gradlew", "-q", "assembleRelease", f"-PversionName={version}"] + [a for a in sys.argv[1:] if a.startswith("--init-script")]
    subprocess.run(cmd, cwd=ANDROID, check=True)
apk = ANDROID / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"

sdk = Path(os.environ.get("ANDROID_HOME", "/root/android-sdk"))
bt = sorted((sdk / "build-tools").iterdir())[-1]
certs = subprocess.run([str(bt / "apksigner"), "verify", "--print-certs", str(apk)], capture_output=True, text=True, check=True).stdout
if CERT not in certs:
    sys.exit("The APK is not signed with Nocturne's key; nothing was written.")
badging = subprocess.run([str(bt / "aapt2"), "dump", "badging", str(apk)], capture_output=True, text=True, check=True).stdout
if f"versionCode='{code}'" not in badging:
    sys.exit(f"The APK is not version {version} ({code}).")

out = ROOT / "updates"
(out / "releases").mkdir(parents=True, exist_ok=True)
name = f"nocturne-{version}.apk"
shutil.copy2(apk, out / "releases" / name)
for old in (out / "releases").glob("nocturne-*.apk"):   # keep only the newest; git history has the rest
    if old.name != name:
        old.unlink()
data = (out / "releases" / name).read_bytes()
(out / "latest.json").write_text(json.dumps({
    "versionName": version, "versionCode": code, "url": f"releases/{name}", "size": len(data),
    "sha256": hashlib.sha256(data).hexdigest(), "notes": notes, "minSdk": 24, "channel": "stable",
    "published": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
}, indent=1) + "\n")
print(f"updates/latest.json -> {version} ({len(data)} bytes). Commit and push to publish.")
