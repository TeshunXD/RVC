// End-to-end checks of the account, play-count and profile API against a real local Worker and D1.
//   python3 player/build_site.py && node --test worker/tests/*.mjs
// Uses `wrangler dev` with a throwaway database; nothing here touches the live one.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { spawn, execFileSync } from "node:child_process";
import { mkdtempSync, writeFileSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { deflateSync, crc32 } from "node:zlib";

const ROOT = resolve(import.meta.dirname, "../..");
const dir = mkdtempSync(join(tmpdir(), "nocturne-api-"));
const PORT = 8600 + Math.floor(Math.random() * 300);
const BASE = `http://127.0.0.1:${PORT}`;
const DAY = 86400000;
const lib = JSON.parse(readFileSync(join(ROOT, "player/library.json"), "utf8"));
const feat = lib.tracks.find((t) => t.featuring);
const solo = lib.tracks.find((t) => !t.featuring && t.artist !== feat.artist);
const other = lib.tracks.find((t) => t.id !== feat.id && t.id !== solo.id);
let proc, db;

async function api(path, { method = "GET", body, token, raw } = {}) {
  const r = await fetch(BASE + "/api/" + path, { method, headers: { ...(token ? { Authorization: "Bearer " + token } : {}), "Content-Type": "application/json" }, body: body === undefined ? undefined : JSON.stringify(body) });
  if (raw) return r;
  return { status: r.status, ...(await r.json()) };
}
const signup = async (username) => (await api("signup", { method: "POST", body: { username, password: "password-" + username } })).token;
const put = (token, data) => api("data", { method: "PUT", token, body: { data } });
const send = (token, events) => api("plays", { method: "POST", token, body: { events } });
const ev = (t, at, ms = 60000) => ({ track: t.id, at, ms });
const iso = (at) => new Date(at).toISOString();
/** Public numbers now, without waiting for the one-minute cache. */
async function stats() { db.exec("DELETE FROM stats_cache"); return api("stats"); }

function png(w, h) {
  const chunk = (type, data) => { const b = Buffer.concat([Buffer.from(type), data]), len = Buffer.alloc(4), crc = Buffer.alloc(4); len.writeUInt32BE(data.length); crc.writeUInt32BE(crc32(b)); return Buffer.concat([len, b, crc]); };
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk("IHDR", ihdr), chunk("IDAT", deflateSync(Buffer.alloc((w + 1) * h, 90))), chunk("IEND", Buffer.alloc(0))]);
}
const dataUrl = (buf, type = "image/png") => `data:${type};base64,${buf.toString("base64")}`;

const launch = Date.now();
const old = {}, T = {};

before(async () => {
  writeFileSync(join(dir, "wrangler.json"), JSON.stringify({
    name: "nocturne-test", compatibility_date: "2026-12-01", main: join(ROOT, "worker/index.js"),
    assets: { directory: join(ROOT, "site"), binding: "ASSETS", run_worker_first: ["/api/*"] },
    d1_databases: [{ binding: "DB", database_name: "t", database_id: "t" }],
  }));
  proc = spawn("wrangler", ["dev", "-c", join(dir, "wrangler.json"), "--port", String(PORT), "--persist-to", join(dir, "state")], { stdio: ["ignore", "pipe", "pipe"], detached: true });
  let log = "";
  await new Promise((ok, no) => {
    const on = (d) => { log += d; if (/Ready on/.test(log)) ok(); };
    proc.stdout.on("data", on); proc.stderr.on("data", on);
    setTimeout(() => no(new Error("wrangler didn't start:\n" + log)), 60000).unref();
  });
  await fetch(BASE + "/api/catalog"); // creates the database file
  const d1 = join(dir, "state/v3/d1/miniflare-D1DatabaseObject");
  db = new DatabaseSync(join(d1, readdirSync(d1).find((f) => f.endsWith(".sqlite") && !f.startsWith("metadata"))));
  db.exec("PRAGMA busy_timeout = 3000");
  db.exec(readFileSync(join(ROOT, "worker/schema.sql"), "utf8"));
});
after(() => { db?.close(); try { process.kill(-proc.pid); } catch { /* gone */ } rmSync(dir, { recursive: true, force: true }); });

test("without the new tables, accounts still work and stats say so", async () => {
  old.token = await signup("oldtimer");
  old.data = {
    liked: [{ id: feat.id, at: iso(launch - 9 * DAY) }, { id: "imp-private", at: iso(launch) }],
    plays: { [feat.id]: 100, [solo.id]: 7, "dev-12": 55, "no-such-song": 9 },
    history: [{ id: feat.id, at: iso(launch - DAY) }, { id: solo.id, at: iso(launch - 2 * DAY) }, { id: "dev-12", at: iso(launch - DAY) }],
    favArtists: [feat.artist, "Nobody"], playlists: [], settings: { accent: "#fff" },
  };
  assert.ok((await put(old.token, old.data)).updated);
  assert.deepEqual((await api("data", { token: old.token })).data, old.data);
  assert.equal((await api("stats")).status, 503);
  assert.equal((await send(old.token, [ev(feat, launch)])).status, 503);
});

test("the migration can be applied twice", () => {
  const sql = readFileSync(join(ROOT, "worker/migrations/0001_public_stats.sql"), "utf8");
  db.exec(sql); db.exec(sql);
  assert.equal(db.prepare("SELECT COUNT(*) n FROM users").get().n, 1);
});

test("old counts are imported once, even with many requests at the same time", async () => {
  await Promise.all(Array.from({ length: 6 }, () => api("stats")));
  await Promise.all(Array.from({ length: 4 }, () => put(old.token, old.data)));
  const s = await stats();
  assert.equal(s.tracks[feat.id].plays, 100);
  assert.equal(s.tracks[solo.id].plays, 7);
  assert.equal(s.tracks[feat.id].likes, 1);
  assert.equal(s.tracks["dev-12"], undefined);
  assert.equal(s.artists[feat.artist].followers, 1);
  // no dates: not in monthly listeners or the chart
  assert.equal(s.artists[feat.artist].listeners, 0);
  assert.deepEqual(s.chart, []);
  // syncing the same counts (or bigger ones) again adds nothing
  await put(old.token, { ...old.data, plays: { [feat.id]: 99999 } });
  assert.equal((await stats()).tracks[feat.id].plays, 100);
  assert.equal(db.prepare("SELECT COUNT(*) n FROM stats_state").get().n, 1);
});

test("a new account can't bring invented counts", async () => {
  T.a = await signup("alice"); T.b = await signup("bob");
  await put(T.a, { plays: { [solo.id]: 5000 }, liked: [], history: [], playlists: [], favArtists: [] });
  assert.equal((await stats()).tracks[solo.id].plays, 7);
});

test("plays: counted for everyone, once, with featured artists", async () => {
  const at = Date.now() - 1000;
  assert.deepEqual(await send(T.a, [ev(feat, at)]), { status: 200, counted: 1, known: 0, ignored: 0, full: false });
  let s = await stats();
  assert.equal(s.tracks[feat.id].plays, 101);
  const guests = feat.featuring.split(/\s*,\s*/);
  for (const n of [feat.artist, ...guests]) assert.equal(s.artists[n].listeners, 1, n);
  assert.deepEqual(s.chart, [{ id: feat.id, plays: 1 }]);
  // a retry, in parallel, and with more listening time
  await Promise.all([send(T.a, [ev(feat, at, 90000)]), send(T.a, [ev(feat, at)]), send(T.a, [ev(feat, at)])]);
  assert.equal((await stats()).tracks[feat.id].plays, 101);
  assert.equal(db.prepare("SELECT ms FROM plays WHERE at = ? AND imported = 0").get(at).ms, 90000);
  // the same play arriving through an older app's library sync
  await put(T.a, { history: [{ id: feat.id, at: iso(at) }] });
  assert.equal((await stats()).tracks[feat.id].plays, 101);
  // another account listening makes two monthly listeners
  await send(T.b, [ev(feat, at)]);
  s = await stats();
  assert.equal(s.artists[feat.artist].listeners, 2);
  assert.equal(s.tracks[feat.id].plays, 102);
});

test("an app that only syncs its history still counts, once", async () => {
  const at = Date.now() - 90000;
  const data = { ...old.data, history: [{ id: solo.id, at: iso(at) }, ...old.data.history] };
  // the import happened a moment ago in this test; pretend it was a day ago
  db.prepare("UPDATE users SET created = ?").run(iso(launch - 40 * DAY));
  db.prepare("UPDATE stats_state SET imported_at = ? WHERE imported_at > 0").run(launch - DAY / 2);
  await put(old.token, data); await put(old.token, data);
  assert.equal((await stats()).tracks[solo.id].plays, 8);
  await send(old.token, [ev(solo, at)]);
  await send(old.token, [ev(feat, launch - DAY)]); // was in the imported history
  const s = await stats();
  assert.equal(s.tracks[solo.id].plays, 8);
  assert.equal(s.tracks[feat.id].plays, 102);
});

test("an offline phone catches up; nonsense and floods don't count", async () => {
  const t0 = launch - 10 * DAY;
  const batch = Array.from({ length: 40 }, (_, i) => ev(other, t0 + i * 200000));
  assert.equal((await send(T.b, batch)).counted, 40);
  assert.equal((await send(T.b, batch)).known, 40);
  const bad = [{ track: "nope", at: t0, ms: 60000 }, { track: "dev-1", at: t0, ms: 60000 }, ev(solo, t0 + 5000, 2000), ev(solo, launch + 9 * DAY), ev(solo, launch - 90 * DAY), ev(solo, "x"), null, ev(solo, t0 + 1000)];
  assert.deepEqual(await send(T.b, bad), { status: 200, counted: 0, known: 0, ignored: 8, full: false });
  // 200 "plays" a second apart, then one every 13 s for an hour
  assert.equal((await send(T.b, Array.from({ length: 200 }, (_, i) => ev(solo, launch - 3 * DAY + i * 1000)))).counted <= 17, true);
  let n = 0;
  for (let k = 0; k < 2; k++) n += (await send(T.b, Array.from({ length: 138 }, (_, i) => ev(solo, launch - 5 * DAY + (k * 138 + i) * 13000)))).counted;
  assert.equal(n, 120);
  assert.equal((await send(T.b, Array(201).fill(ev(solo, launch)))).status, 400);
  // the daily cap answers 429 so the phone keeps the rest for later
  db.prepare("UPDATE stats_state SET quota = 999, quota_day = ?").run(Math.floor(Date.now() / DAY));
  const r = await send(T.b, [ev(solo, launch - 7 * DAY), ev(solo, launch - 7 * DAY + 60000)]);
  assert.equal(r.status, 429); assert.equal(r.counted, 1);
  db.prepare("UPDATE stats_state SET quota = 0").run();
});

test("likes are the account's Liked Songs", async () => {
  const like = (...ids) => ({ liked: ids.map((id) => ({ id, at: iso(launch) })) });
  await put(T.a, like(feat.id, solo.id)); await put(T.b, like(feat.id));
  let s = await stats();
  assert.equal(s.tracks[feat.id].likes, 3); assert.equal(s.tracks[solo.id].likes, 1);
  await put(T.b, like()); await put(T.b, like());
  s = await stats();
  assert.equal(s.tracks[feat.id].likes, 2);
});

test("profiles are private until their owner says otherwise", async () => {
  assert.equal((await api("u/alice")).status, 404);
  assert.equal((await api("u/alice", { token: T.b })).status, 404);
  assert.equal((await api("u/nobody_here")).status, 404);
  assert.deepEqual((await api("people?q=")).people, []);
  assert.equal((await api("follow/alice", { method: "PUT", token: T.b })).status, 404);
  assert.equal((await api("u/alice", { token: T.a })).you, true);

  await api("profile", { method: "PUT", token: T.a, body: { name: "  Alice\u202e <b>\n", bio: "hi\n\n\nthere", public: true } });
  let p = await api("u/ALICE");
  assert.equal(p.name, "Alice <b>"); assert.equal(p.bio, "hi\nthere");
  assert.equal(p.likes, null); assert.equal(p.activity, null);
  assert.equal(JSON.stringify(p).includes("pass"), false); assert.equal("id" in p, false);
  assert.deepEqual((await api("people?q=ali")).people, [{ username: "alice", name: "Alice <b>", picture: null }]);
  assert.deepEqual((await api("people?q=%25zz")).people, []);

  await api("profile", { method: "PUT", token: T.a, body: { showLikes: true } });
  p = await api("u/alice", { token: T.b });
  assert.deepEqual(p.likes.sort(), [feat.id, solo.id].sort()); assert.equal(p.activity, null);
  await api("profile", { method: "PUT", token: T.a, body: { showActivity: true, showLikes: false } });
  p = await api("u/alice");
  assert.equal(p.likes, null); assert.deepEqual(p.activity.month.songs, [[feat.id, 1]]);
  assert.equal(p.activity.month.artists.length, feat.featuring.split(",").length + 1);
  assert.equal(p.name, "Alice <b>");
});

test("following people", async () => {
  assert.equal((await api("follow/alice", { method: "PUT", token: T.a })).status, 400);
  await api("follow/alice", { method: "PUT", token: T.b }); await api("follow/alice", { method: "PUT", token: T.b });
  let p = await api("u/alice", { token: T.b });
  assert.equal(p.followers, 1); assert.equal(p.followed, true);
  assert.equal((await api("u/alice")).followed, false);
  assert.deepEqual((await api("profile", { token: T.b })).following.map((x) => x.username), ["alice"]);
  await api("follow/alice", { method: "DELETE", token: T.b });
  assert.equal((await api("u/alice")).followers, 0);
  await api("follow/alice", { method: "PUT", token: T.b });
});

test("pictures: real images only", async () => {
  const pic = (image, token = T.a) => api("profile/picture", { method: "PUT", token, body: { image } });
  const good = png(256, 256);
  const r = await pic(dataUrl(good));
  assert.match(r.picture, /^\/api\/picture\/[0-9a-f]{32}$/);
  const res = await fetch(BASE + r.picture);
  assert.equal(res.headers.get("content-type"), "image/png"); assert.equal(res.headers.get("x-content-type-options"), "nosniff");
  assert.deepEqual(Buffer.from(await res.arrayBuffer()), good);
  assert.equal((await api("u/alice")).picture, r.picture);
  for (const [bad, why] of [["hello", 415], [undefined, 415], [dataUrl(Buffer.from("<svg onload=alert(1)>".repeat(9)), "image/svg+xml"), 415], [dataUrl(Buffer.from("<html>".repeat(40)), "image/png"), 415],
    [dataUrl(png(5000, 4)), 415], [dataUrl(png(8, 8)), 415], [dataUrl(Buffer.concat([good, Buffer.alloc(260 * 1024)])), 413], ["https://example.com/a.png", 415]]) assert.equal((await pic(bad)).status, why, String(bad).slice(0, 40));
  assert.equal((await pic(dataUrl(good), "0".repeat(64))).status, 401);
  // a new picture replaces the old one
  const r2 = await pic(dataUrl(png(64, 64)));
  assert.equal((await fetch(BASE + r.picture)).status, 404);
  assert.equal((await fetch(BASE + r2.picture)).status, 200);
  await api("profile/picture", { method: "DELETE", token: T.a });
  assert.equal((await fetch(BASE + r2.picture)).status, 404);
});

test("public playlists", async () => {
  const list = { id: "pl1", name: "Road", description: "d", trackIds: [feat.id, "imp-secret", solo.id], image: dataUrl(png(100, 100)) };
  await put(T.a, { playlists: [list, { id: "pl2", name: "Secret", trackIds: [solo.id] }] });
  assert.deepEqual((await api("u/alice")).playlists, []);
  assert.equal((await api("profile/playlists/zzz", { method: "PUT", token: T.a })).status, 404);
  await api("profile/playlists/pl1", { method: "PUT", token: T.a });
  let p = await api("u/alice/playlists/pl1");
  assert.deepEqual(p.trackIds, [feat.id, solo.id]); assert.equal(p.owner.username, "alice");
  assert.equal((await fetch(BASE + p.picture)).status, 200);
  assert.equal((await api("u/alice/playlists/pl2")).status, 404);
  assert.equal((await api("u/bob/playlists/pl1")).status, 404);
  // later edits follow, an older app that drops unknown fields doesn't hide it, and deleting it does
  await put(T.a, { playlists: [{ id: "pl1", name: "Road 2", trackIds: [solo.id] }] });
  p = await api("u/alice/playlists/pl1");
  assert.equal(p.name, "Road 2"); assert.equal(p.picture, null);
  await put(T.a, { playlists: [] });
  assert.equal((await api("u/alice/playlists/pl1")).status, 404);
});

test("my stats and recap", async () => {
  const s = await api("me/stats?tz=0", { token: T.b });
  const n = db.prepare("SELECT COUNT(*) n FROM plays WHERE user_id = (SELECT id FROM users WHERE username = 'bob')").get().n;
  assert.equal(s.ranges.all.plays, n); assert.equal(s.ranges.month.plays, n);
  assert.equal(s.daily.length, 28); assert.equal(s.streak.now, 1);
  const o = await api("me/stats?tz=0", { token: old.token });
  assert.equal(o.ranges.all.plays, 108); assert.equal(o.ranges.month.plays, 3); assert.equal(o.streak.longest, 3);
  const m = iso(launch - 5 * DAY).slice(0, 7);
  const r = await api("me/recap?month=" + m, { token: T.b });
  assert.ok(r.plays > 0 && r.songs.length > 0 && r.bestDay.day.startsWith(m) && r.discovered.length > 0);
  assert.equal((await api("me/recap?month=nope", { token: T.b })).status, 400);
  assert.equal((await api("me/recap?month=2024-01", { token: T.b })).plays, 0);
});

test("signed out, you can look but not touch", async () => {
  for (const [p, method] of [["plays", "POST"], ["plays", "DELETE"], ["me/stats", "GET"], ["me/recap?year=2026", "GET"], ["profile", "GET"], ["profile", "PUT"], ["profile/picture", "PUT"], ["profile/playlists/x", "PUT"], ["follow/alice", "PUT"], ["u/alice/profile", "DELETE"]])
    assert.equal((await api(p, { method, body: method === "GET" ? undefined : {} })).status, 401, p);
  assert.equal((await api("u/alice/profile", { method: "DELETE", token: T.b })).status, 403);
  const s = JSON.stringify(await stats());
  for (const n of ["alice", "bob", "oldtimer", "user_id"]) assert.equal(s.includes(n), false);
});

test("clearing history and deleting an account", async () => {
  const before = await stats();
  const at = db.prepare("SELECT MAX(at) a FROM plays WHERE user_id = (SELECT id FROM users WHERE username = 'alice')").get().a;
  await api("plays", { method: "DELETE", token: T.a });
  assert.equal((await send(T.a, [ev(feat, at)])).counted, 0);
  await put(T.a, { history: [{ id: feat.id, at: iso(at) }] });
  let s = await stats();
  assert.equal(s.tracks[feat.id].plays, before.tracks[feat.id].plays);
  assert.equal(s.artists[feat.artist].listeners, before.artists[feat.artist].listeners - 1);
  assert.equal((await api("me/stats", { token: T.a })).ranges.all.plays, 0);

  await put(T.b, { liked: [{ id: feat.id, at: iso(launch) }] });
  const likes = (await stats()).tracks[feat.id].likes;
  assert.equal((await api("account", { method: "DELETE", token: T.b, body: { password: "password-bob" } })).status, 200);
  s = await stats();
  assert.equal(s.tracks[feat.id].likes, likes - 1);
  assert.equal(s.tracks[feat.id].plays, before.tracks[feat.id].plays);
  assert.equal((await api("u/alice")).followers, 0);
  assert.deepEqual((await api("data", { token: old.token })).data.settings, old.data.settings);
});
