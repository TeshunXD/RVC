// End-to-end checks of verified artist accounts (worker/artists.js) against a real local Worker and D1.
//   python3 player/build_site.py && node --test worker/tests/*.test.mjs
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { api, signup, start, stop, sql, lib, DAY } from "./server.mjs";

const count = {};
for (const t of lib.tracks) count[t.artist] = (count[t.artist] || 0) + 1;
const names = Object.keys(count).sort((a, b) => count[b] - count[a]);
const A = names[0], B = names[1];                       // the artists under test
const song = lib.tracks.find((t) => t.artist === A && !t.featuring), song2 = lib.tracks.find((t) => t.artist === B && !t.featuring);
const enc = encodeURIComponent, now = Date.now(), T = {};
let db;
before(async () => { db = await start(); db.exec(sql("migrations/0001_public_stats.sql")); });
after(stop);

const fresh = () => db.exec("DELETE FROM stats_cache");
const stats = () => { fresh(); return api("stats"); };
const claim = (token, artist, note) => api(`artists/${enc(artist)}/claim`, { method: "PUT", token, body: { note } });
const list = () => api("admin/artists", { token: T.admin });
const answer = (id, approve, token = T.admin) => api("admin/artists/claims/" + id, { method: "PUT", token, body: { approve } });
const link = (artist, user, method = "PUT", token = T.admin) => api(`admin/artists/${enc(artist)}/owners/${user}`, { method, token });
const artistStats = (artist, token) => { fresh(); return api(`artists/${enc(artist)}/stats`, { token }); };
const setBio = (artist, token, bio) => api(`artists/${enc(artist)}/bio`, { method: "PUT", token, body: { bio } });
const id = (user) => db.prepare("SELECT id FROM users WHERE username = ?").get(user).id;
/** Counted plays put straight into the local database, `days` ago. */
function played(user, track, days, n = 1) {
  const u = id(user);
  for (let i = 0; i < n; i++) {
    const at = now - days * DAY - i * 60000;
    db.prepare("INSERT INTO plays (user_id, at, track_id, ms) VALUES (?, ?, ?, 60000)").run(u, at, track);
    db.prepare("INSERT INTO track_days (day, track_id, plays) VALUES (?, ?, 1) ON CONFLICT DO UPDATE SET plays = plays + 1").run(Math.floor(at / DAY), track);
    db.prepare("INSERT INTO track_stats (track_id, plays) VALUES (?, 1) ON CONFLICT DO UPDATE SET plays = plays + 1").run(track);
    db.prepare("INSERT INTO user_tracks (user_id, track_id, plays, first_at, last_at) VALUES (?1, ?2, 1, ?3, ?3) ON CONFLICT DO UPDATE SET plays = plays + 1, last_at = MAX(last_at, ?3)").run(u, track, at);
  }
}

test("without the new tables everything else keeps working", async () => {
  db.prepare("INSERT INTO meta (key, value) VALUES ('admin_claim', ?)").run(createHash("sha256").update("LOCAL-TEST").digest("hex"));
  assert.equal((await api("signup", { method: "POST", body: { username: "teshun", password: "password-teshun" } })).status, 403);
  T.admin = (await api("signup", { method: "POST", body: { username: "teshun", password: "password-teshun", code: "local-test" } })).token;
  for (const u of ["ann", "ben", "cat", "dan"]) T[u] = await signup(u);
  const s = await stats();
  assert.equal(s.status, 200); assert.equal(s.artists[A].verified, undefined);
  assert.equal((await claim(T.ann, A)).status, 503);
  assert.equal((await list()).status, 503);
  await api("profile", { method: "PUT", token: T.dan, body: { public: true } });
  assert.deepEqual((await api("u/dan")).verified, []);
  assert.equal((await api("account", { method: "DELETE", token: T.dan, body: { password: "password-dan" } })).status, 200);
  T.dan = await signup("dan");
});

test("the migration can be applied twice", () => {
  const m = sql("migrations/0002_artist_accounts.sql");
  db.exec(m); db.exec(m);
});

test("asking for a page, seeing the state, cancelling", async () => {
  assert.equal((await claim(undefined, A)).status, 401);
  assert.equal((await claim(T.ann, "Nobody At All")).status, 404);
  assert.equal((await claim(T.ann, "Choz1n")).status, 404);
  let r = await claim(T.ann, A, "  It's me\u202e, see my page\u0000" + "x".repeat(500));
  assert.equal(r.status, 201); assert.equal(r.claims[0].status, "pending"); assert.deepEqual(r.owned, []);
  assert.ok(r.claims[0].note.startsWith("It's me, see my page x")); assert.equal(r.claims[0].note.length, 300);
  assert.equal((await claim(T.ann, A)).status, 409);
  // several at the same moment still make one
  await Promise.all(Array.from({ length: 5 }, () => claim(T.ben, A)));
  assert.equal(db.prepare("SELECT COUNT(*) n FROM artist_claims WHERE user_id = ?").get(id("ben")).n, 1);
  r = await api(`artists/${enc(A)}/claim`, { method: "DELETE", token: T.ben });
  assert.deepEqual(r.claims, []);
  assert.deepEqual((await list()).claims.map((c) => c.username), ["ann"]);
  assert.equal((await stats()).artists[A].verified, undefined);
});

test("only the admin can see or answer requests, and nothing is approved by itself", async () => {
  const c = (await list()).claims[0];
  assert.equal(c.artist, A); assert.equal(c.username, "ann");
  for (const t of [null, T.ann, T.ben]) {
    const want = t ? 403 : 401;
    assert.equal((await api("admin/artists", { token: t })).status, want);
    assert.equal((await answer(c.id, true, t)).status, want);
    assert.equal((await link(A, "ann", "PUT", t)).status, want);
    assert.equal((await link(A, "ann", "DELETE", t)).status, want);
    assert.equal((await artistStats(A, t)).status, want);
    assert.equal((await setBio(A, t, "mine now")).status, want);
    assert.equal((await api(`artists/${enc(A)}/bio`, { method: "DELETE", token: t })).status, want);
  }
  assert.equal(db.prepare("SELECT COUNT(*) n FROM artist_owners").get().n, 0);
  assert.equal((await answer(c.id, "yes")).status, 400);
  // an account named exactly like an artist is an ordinary account
  const same = names.find((n) => /^[A-Za-z0-9_.]{3,20}$/.test(n) && n !== A && n !== B);
  T.same = await signup(same);
  assert.deepEqual((await api("artists/mine", { token: T.same })).owned, []);
  assert.equal((await artistStats(same, T.same)).status, 403);
  assert.equal((await claim(T.same, same)).claims[0].status, "pending");
  assert.equal((await artistStats(same, T.same)).status, 403);
  assert.equal((await stats()).artists[same].verified, undefined);
});

test("approving links the account, and the page says verified without saying who", async () => {
  const c = (await list()).claims.find((x) => x.username === "ann");
  const r = await answer(c.id, true);
  assert.deepEqual(r.owners.map((o) => [o.artist, o.username]), [[A, "ann"]]);
  assert.equal((await answer(c.id, false)).status, 409);
  const m = await api("artists/mine", { token: T.ann });
  assert.equal(m.owned[0].artist, A); assert.deepEqual(m.claims, []);
  assert.equal((await claim(T.ann, A)).status, 409);
  let s = await api("stats"); // no cache cleared: the mark is there at once
  assert.equal(s.artists[A].verified, true); assert.equal(s.artists[A].owners, undefined);
  assert.equal(JSON.stringify(s).includes("ann\""), false);
  await api("profile", { method: "PUT", token: T.ann, body: { public: true, name: "Ann A" } });
  s = await api("stats");
  assert.deepEqual(s.artists[A].owners, [{ username: "ann", name: "Ann A", picture: null }]);
  assert.deepEqual((await api("u/ann")).verified, [A]);
  await api("profile", { method: "PUT", token: T.ann, body: { public: false } });
  assert.equal((await api("stats")).artists[A].owners, undefined);
  // still nothing for others, nor for her on another artist
  assert.equal((await artistStats(A, T.ben)).status, 403);
  assert.equal((await artistStats(B, T.ann)).status, 403);
  assert.equal((await setBio(B, T.ann, "x")).status, 403);
});

test("a cancelled request can't be approved; declined ones wait a week", async () => {
  await claim(T.cat, B);
  let c = (await list()).claims.find((x) => x.username === "cat");
  await api(`artists/${enc(B)}/claim`, { method: "DELETE", token: T.cat });
  assert.equal((await answer(c.id, true)).status, 409);
  await claim(T.cat, B);
  c = (await list()).claims.find((x) => x.username === "cat");
  await answer(c.id, false);
  assert.equal((await api("artists/mine", { token: T.cat })).claims[0].status, "declined");
  assert.equal((await claim(T.cat, B)).status, 429);
  db.prepare("UPDATE artist_claims SET decided = decided - ? WHERE user_id = ?").run(8 * DAY, id("cat"));
  assert.equal((await claim(T.cat, B)).status, 201);
  assert.equal(db.prepare("SELECT COUNT(*) n FROM artist_owners WHERE artist = ?").get(B).n, 0);
});

test("requests are limited per day", async () => {
  const res = [];
  for (let i = 0; i < 6; i++) {   // asking and cancelling over and over
    res.push((await claim(T.dan, B)).status);
    await api(`artists/${enc(B)}/claim`, { method: "DELETE", token: T.dan });
  }
  assert.deepEqual(res, [201, 201, 201, 201, 201, 429]);
  db.exec("UPDATE attempts SET count = 20 WHERE key LIKE 'claim:%'");
  assert.equal((await claim(T.ben, B)).status, 429);
  db.exec("DELETE FROM attempts");
  assert.equal((await claim(T.ben, B)).status, 201);
});

test("artist stats: zeros, few listeners, then real numbers", async () => {
  let s = await artistStats(A, T.ann);
  assert.equal(s.totals.plays, 0); assert.equal(s.since, null); assert.equal(s.previous, null);
  assert.deepEqual(s.daily, Array(28).fill(0)); assert.deepEqual(s.songs, { recent: [], all: [] });

  // undated plays (imported counts) are in the total only
  db.prepare("INSERT INTO track_stats (track_id, plays) VALUES (?, 40)").run(song.id);
  played("ben", song.id, 1, 3);
  played("ben", song2.id, 1, 2); // another artist
  s = await artistStats(A, T.ann);
  assert.equal(s.totals.plays, 43); assert.equal(s.totals.undated, 40);
  assert.equal(s.period.plays, 3); assert.equal(s.totals.listeners, 1);
  assert.equal(s.daily, null);           // one listener: no days
  assert.equal(s.previous, null); assert.ok(s.compareFrom > now);
  assert.deepEqual(s.songs, { recent: [[song.id, 3]], all: [[song.id, 43]] });

  played("cat", song.id, 2, 1); played("dan", song.id, 27, 2); played("teshun", song2.id, 60, 1);
  s = await artistStats(A, T.ann);
  assert.equal(s.totals.listeners, 3); assert.equal(s.totals.undated, 40);
  assert.equal(s.daily.length, 28); assert.equal(s.daily.reduce((a, b) => a + b), 6);
  assert.deepEqual(s.previous, { plays: 0, listeners: 0, likes: 0 }); // counting covers it now; nobody listened then

  played("cat", song.id, 40, 2);
  s = await artistStats(A, T.ann);
  assert.equal(s.previous, null); assert.equal(s.previousFew, true); // one listener then: not shown
  db.prepare("DELETE FROM plays WHERE user_id = ? AND at < ?").run(id("cat"), now - 30 * DAY); // cleared: the plays still count, for nobody
  s = await artistStats(A, T.ann);
  assert.equal(s.previous, null); assert.equal(s.previousFew, true);
  db.prepare("INSERT INTO plays (user_id, at, track_id, ms) VALUES (?, ?, ?, 60000)").run(id("cat"), now - 40 * DAY, song.id);
  played("ben", song.id, 41, 1); played("dan", song.id, 42, 1);
  s = await artistStats(A, T.ann);
  assert.deepEqual(s.previous, { plays: 4, listeners: 3, likes: 0 });
  assert.equal(s.period.plays, 6);

  // likes with their dates, followers, and the same numbers as everyone sees
  await api("data", { method: "PUT", token: T.ben, body: { data: { liked: [{ id: song.id, at: new Date(now - DAY).toISOString() }], favArtists: [A], playlists: [], history: [], plays: {} } } });
  await api("data", { method: "PUT", token: T.cat, body: { data: { liked: [{ id: song.id, at: new Date(now - 35 * DAY).toISOString() }], favArtists: [], playlists: [], history: [], plays: {} } } });
  s = await artistStats(A, T.ann);
  assert.equal(s.totals.likes, 2); assert.equal(s.period.likes, 1); assert.equal(s.previous.likes, 1); assert.equal(s.totals.followers, 1);
  const pub = (await api("stats")).artists[A];
  assert.deepEqual([s.totals.plays, s.totals.listeners, s.totals.followers], [pub.plays, pub.listeners, pub.followers]);

  // no names, no ids, and the admin sees the same answer
  const text = JSON.stringify(s);
  for (const n of ["ann", "ben", "cat", "dan", "user"]) assert.equal(text.includes(n), false, n);
  assert.equal((await artistStats(A, T.admin)).totals.plays, s.totals.plays);
});

test("the owner's bio, and the admin putting the original back", async () => {
  assert.equal((await setBio(A, T.ann, "  New <b>bio</b>\u202e\n\n\nline 2 ")).bio, "New <b>bio</b>\nline 2");
  assert.equal((await api("stats")).artists[A].bio, "New <b>bio</b>\nline 2");
  assert.equal((await setBio(A, T.ann, "y".repeat(2000))).bio.length, 600);
  assert.equal((await setBio(A, T.ann, { a: 1 })).status, 400);
  assert.equal((await api(`artists/${enc(A)}/bio`, { method: "DELETE", token: T.admin })).bio, null);
  assert.equal((await api("stats")).artists[A].bio, undefined);
  await setBio(A, T.ann, "Back again");
});

test("linking directly, several owners, and unlinking at once", async () => {
  assert.equal((await link(B, "nobody_here")).status, 404);
  assert.equal((await link("Nobody At All", "ben")).status, 404);
  const waiting = (await list()).claims.length;
  const r = await link(B, "BEN"); // usernames ignore capitals; his waiting request for it is answered too
  assert.equal(r.claims.length, waiting - 1);
  await link(A, "ben");
  assert.deepEqual((await api("artists/mine", { token: T.ben })).owned.map((o) => o.artist).sort(), [A, B].sort());
  assert.equal((await artistStats(A, T.ben)).status, 200);
  assert.equal((await artistStats(A, T.ann)).status, 200);
  await api(`artists/${enc(A)}/stats`, { token: T.ann }); // leave a cached answer behind
  await link(A, "ann", "DELETE");
  assert.equal((await api(`artists/${enc(A)}/stats`, { token: T.ann })).status, 403);
  assert.equal((await setBio(A, T.ann, "still me")).status, 403);
  let s = await api("stats");
  assert.equal(s.artists[A].bio, undefined);      // her bio went with the link
  assert.equal(s.artists[A].verified, true);      // ben still owns it
  assert.equal((await api("artists/mine", { token: T.ann })).claims[0].status, "revoked");
  assert.equal((await claim(T.ann, A)).status, 429);
  await link(A, "ben", "DELETE");
  assert.equal((await api("stats")).artists[A].verified, undefined);
});

test("deleting an account removes its requests, links and bio", async () => {
  await link(A, "ben"); await setBio(A, T.ben, "Ben's words"); await setBio(B, T.ben, "More");
  const ben = id("ben");
  assert.equal((await api("account", { method: "DELETE", token: T.ben, body: { password: "password-ben" } })).status, 200);
  for (const t of ["artist_claims", "artist_owners", "artist_bios"]) assert.equal(db.prepare(`SELECT COUNT(*) n FROM ${t} WHERE user_id = ?`).get(ben).n, 0, t);
  const s = await api("stats");
  assert.equal(s.artists[A].verified, undefined); assert.equal(s.artists[A].bio, undefined); assert.equal(s.artists[B].verified, undefined);
});

test("what older apps use is unchanged", async () => {
  const s = await stats();
  for (const k of ["updated", "days", "tracks", "artists", "chart"]) assert.ok(k in s, k);
  assert.deepEqual(Object.keys(s.artists[A]).sort(), ["followers", "listeners", "plays"]);
  assert.deepEqual(Object.keys((await api("me", { token: T.ann })).user).sort(), ["admin", "created", "username"]);
  assert.equal((await api("artists/%E0%A4%A/stats", { token: T.ann })).status, 400);
  assert.equal((await api("artists/mine/extra", { token: T.ann })).status, 404);
});
