#!/usr/bin/env node
// Publishes a signed Nocturne APK to Cloudflare R2 (bucket "nocturne-updates") and points latest.json at it.
//
//   node android/release/publish.mjs --apk app-release.apk --version 2.1.0 --notes notes.md [--channel stable] [--dry-run]
//
// Needs CLOUDFLARE_API_TOKEN (R2 edit) and CLOUDFLARE_ACCOUNT_ID in the environment (wrangler reads them).
// Order is deliberate: the APK is uploaded and checked first, latest.json last, so phones never see a
// manifest that points at a missing or half-uploaded file. A version that already exists is never overwritten.
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync, statSync, mkdtempSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { tmpdir } from "node:os";
import { join } from "node:path";

const BUCKET = "nocturne-updates";
const SITE = process.env.NOCTURNE_SITE || "https://nocturne.teshunellison9.workers.dev";

const args = Object.fromEntries(process.argv.slice(2).reduce((a, x, i, all) => {
  if (x.startsWith("--")) a.push([x.slice(2), all[i + 1] && !all[i + 1].startsWith("--") ? all[i + 1] : true]);
  return a;
}, []));
const die = (m) => { console.error("publish: " + m); process.exit(1); };

const apk = args.apk || die("--apk is required");
const versionName = String(args.version || die("--version is required"));
if (!/^\d+\.\d+\.\d+$/.test(versionName)) die(`version must look like 2.1.0, got ${versionName}`);
const [maj, min, pat] = versionName.split(".").map(Number);
if (min > 99 || pat > 99) die("minor and patch must be 0-99 (versionCode = major*10000 + minor*100 + patch)");
const versionCode = maj * 10000 + min * 100 + pat;
const channel = String(args.channel || "stable");
const notes = args.notes ? readFileSync(args.notes, "utf8").trim() : "";
const dry = !!args["dry-run"];

const bytes = readFileSync(apk);
const sha256 = createHash("sha256").update(bytes).digest("hex");
const size = statSync(apk).size;
const apkKey = `releases/nocturne-${versionName}.apk`;
const manifestKey = channel === "stable" ? "latest.json" : `latest-${channel}.json`;
const manifest = {
  versionName, versionCode, channel,
  url: `${SITE}/updates/${apkKey}`,
  size, sha256, notes,
  minSdk: Number(args.minSdk || 24),
  published: new Date().toISOString(),
};
console.log(JSON.stringify(manifest, null, 2));

async function head(url) { try { return (await fetch(url, { method: "HEAD" })).status; } catch { return 0; } }
async function getJson(url) { try { const r = await fetch(url + "?t=" + Date.now()); return r.ok ? await r.json() : null; } catch { return null; } }

const current = await getJson(`${SITE}/updates/${manifestKey}`);
if (current && current.versionCode >= versionCode) die(`${manifestKey} already has ${current.versionName} (${current.versionCode}); bump the version`);
if ((await head(manifest.url)) === 200) die(`${apkKey} already exists; versions are never overwritten`);
if (dry) { console.log("dry run: nothing uploaded"); process.exit(0); }

const wrangler = (...a) => execFileSync("npx", ["--yes", "wrangler@4", ...a], { stdio: "inherit" });
wrangler("r2", "object", "put", `${BUCKET}/${apkKey}`, "--file", apk, "--content-type", "application/vnd.android.package-archive", "--remote");

// check what the server now serves before switching phones over to it
const got = Buffer.from(await (await fetch(manifest.url)).arrayBuffer());
if (got.length !== size || createHash("sha256").update(got).digest("hex") !== sha256) die("the uploaded APK doesn't match; latest.json was NOT changed");

const tmp = join(mkdtempSync(join(tmpdir(), "nocturne-")), "latest.json");
writeFileSync(tmp, JSON.stringify(manifest, null, 2));
wrangler("r2", "object", "put", `${BUCKET}/${manifestKey}`, "--file", tmp, "--content-type", "application/json", "--cache-control", "no-cache", "--remote");
const live = await getJson(`${SITE}/updates/${manifestKey}`);
if (!live || live.sha256 !== sha256) die("latest.json didn't update as expected");
console.log(`published Nocturne ${versionName} (${versionCode}) -> ${manifest.url}`);
