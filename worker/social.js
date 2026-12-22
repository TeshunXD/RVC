// Profiles, plays, likes and follows that other people can see. Called from worker/api.js.
//
//   GET    /api/stats                         public numbers for every song and artist, and the chart
//   GET    /api/people?q=                     public profiles whose name matches
//   GET    /api/u/:username                   a public profile (404 when it's private)
//   GET    /api/u/:username/playlists/:id     a playlist its owner made public
//   GET    /api/picture/:id                   a profile picture or public playlist cover
//   POST   /api/plays          {events: [{track, at, ms}]}  → {counted, known, ignored}
//   DELETE /api/plays                         forget my listening (public totals stay)
//   GET    /api/me/stats?tz=                  my own numbers: 4 weeks, 6 months, all time
//   GET    /api/me/recap?month=YYYY-MM|year=YYYY&tz=
//   GET    /api/profile                       my profile, switches, public playlists, who I follow
//   PUT    /api/profile        {name, bio, public, showActivity, showLikes}
//   PUT    /api/profile/picture {image: "data:image/jpeg;base64,…"}      DELETE removes it
//   PUT    /api/profile/playlists/:id         make a playlist public     DELETE makes it private
//   PUT    /api/follow/:username                                          DELETE unfollows
//   DELETE /api/u/:username/profile           admin only: clears a name, bio and picture
// Verified artist accounts are in worker/artists.js.
//
// HOW IT COUNTS
// - A play is one song heard for 30 seconds, or for half of a song shorter than a minute, by a
//   signed-in account. The apps count it and send {track, at: ms since 1970 when it counted, ms: heard}.
// - account + at + track is the play's identity. Sending it again (a retry, another device, an older
//   app's synced history) never counts it twice; it can only raise `ms`, the time heard.
// - Apps from before this existed only sync their library: new entries in its `history` are counted here.
// - A play counts for every artist credited on the song, featured artists included, in full (as on
//   Spotify). Artist totals are added up from the songs, so changing a credit moves its plays too.
// - Monthly listeners = different accounts that played a song by (or featuring) the artist in the last
//   28 days. Only plays recorded since this launched are used: imported counts have no dates.
// - Counts that accounts had before launch are imported once per account (see importAccount).
// - Follower counts of artists = accounts with the artist in their favourites.
// - Only counts are public. Who listened, liked or follows is never in a public answer, except on a
//   profile whose owner switched that on.

import { withArtistAccounts, artistsOf, forgetArtistAccount } from "./artists.js";

const DAY = 86400000;
export const LISTENER_DAYS = 28;
const STATS_TTL = 60000;        // public numbers are worked out at most once a minute
const MY_STATS_TTL = 120000;
const MIN_GAP = 12000;          // two counted plays on one account can't be closer than this (30 s at up to 2.5× speed)
const HOUR_CAP = 120, DAY_CAP = 1000; // plays per account: in any hour, and accepted per day (an offline phone can catch up)
const MAX_AGE = 60 * DAY;       // how long a phone may stay offline and still have its plays counted
const MAX_EVENTS = 200;
const IMPORT_CAP = 20000;       // most imported plays believed for one song
const MAX_PICTURE = 200 * 1024;
const ROW_CAP = 20000;

const enc = new TextEncoder();
const hex = (buf) => [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
const sha = async (data) => hex(await crypto.subtle.digest("SHA-256", typeof data === "string" ? enc.encode(data) : data));
export const isMissing = (e) => /no such (table|column)/i.test(String(e?.message || e) + String(e?.cause?.message || ""));

// ------------------------------------------------------------------ the song list
let lib = null, libAt = 0;
/** Songs that exist (player/library.json, shipped with the site): id → {album, artists, duration}. */
export async function library(env) {
  if (lib && Date.now() - libAt < 10 * 60000) return lib;
  const res = await env.ASSETS.fetch(new Request("https://site/player/library.json"));
  if (!res.ok) { if (lib) return lib; throw new Error("no song list"); }
  const j = await res.json();
  const tracks = new Map(), artists = new Map();
  for (const t of j.tracks) {
    const names = [...new Set([t.artist, ...(t.featuring ? t.featuring.split(/\s*(?:,|&| x )\s*/i).filter(Boolean) : [])])];
    tracks.set(t.id, { album: t.album, artists: names, duration: t.duration || 0 });
    for (const n of names) { if (!artists.has(n)) artists.set(n, []); artists.get(n).push(t.id); }
  }
  lib = { tracks, artists }; libAt = Date.now();
  return lib;
}
const threshold = (t) => Math.min(30000, (t.duration * 1000) / 2 || 30000);

// ------------------------------------------------------------------ importing what accounts already had
let importsDone = false;

/** The last account that existed when counting started; later accounts have nothing to import. */
async function launchUser(env) {
  const q = "SELECT value FROM meta WHERE key = 'stats_launch_user'";
  let row = await env.DB.prepare(q).first();
  if (!row) {
    await env.DB.prepare("INSERT OR IGNORE INTO meta (key, value) SELECT 'stats_launch_user', CAST(COALESCE(MAX(id), 0) AS TEXT) FROM users").run();
    row = await env.DB.prepare(q).first();
  }
  return +row.value;
}

/** The account's bookkeeping row; the first call imports the counts it had before. */
async function stateOf(env, userId) {
  const q = env.DB.prepare("SELECT * FROM stats_state WHERE user_id = ?").bind(userId);
  let st = await q.first();
  if (st) return st;
  if (userId <= await launchUser(env)) await importAccount(env, userId);
  else await env.DB.prepare("INSERT OR IGNORE INTO stats_state (user_id, imported_at) VALUES (?, 0)").bind(userId).run();
  st = await q.first();
  if (!st) throw new Error("no state");
  return st;
}

/**
 * Bring in the play counts, likes and followed artists an account had synced before launch. It runs
 * once per account: the first statement fails if the account already has a stats_state row, and a
 * failed batch changes nothing, so a repeat or two requests at once can't add the counts twice.
 * The counts have no dates, so they go into totals but not into monthly listeners or the chart.
 * The dated plays in the history are kept too (imported = 1, already part of the counts), for the
 * person's own stats and so that another device sending the same play is recognised.
 */
async function importAccount(env, userId) {
  const { tracks, artists } = await library(env);
  const row = await env.DB.prepare("SELECT data FROM userdata WHERE user_id = ?").bind(userId).first();
  let d = {};
  try { d = JSON.parse(row?.data || "{}") || {}; } catch { d = {}; }
  const counts = Object.entries(d.plays && typeof d.plays === "object" ? d.plays : {})
    .map(([t, n]) => ({ t, n: Math.min(IMPORT_CAP, Math.floor(+n) || 0) })).filter((x) => x.n > 0 && tracks.has(x.t));
  const now = Date.now();
  const hist = historyOf(d).filter((h) => tracks.has(h.t) && h.at <= now);
  const db = env.DB;
  try {
    await db.batch([
      db.prepare("INSERT INTO stats_state (user_id, imported_at) VALUES (?, ?)").bind(userId, now),
      db.prepare(`INSERT INTO user_tracks (user_id, track_id, plays, imported)
        SELECT ?1, value ->> 't', value ->> 'n', value ->> 'n' FROM json_each(?2)`).bind(userId, JSON.stringify(counts)),
      db.prepare(`INSERT INTO track_stats (track_id, plays) SELECT value ->> 't', value ->> 'n' FROM json_each(?1) WHERE true
        ON CONFLICT(track_id) DO UPDATE SET plays = plays + excluded.plays`).bind(JSON.stringify(counts)),
      db.prepare(`INSERT OR IGNORE INTO plays (user_id, at, track_id, imported)
        SELECT ?1, value ->> 'at', value ->> 't', 1 FROM json_each(?2)`).bind(userId, JSON.stringify(hist)),
      ...likeStatements(db, userId, likedOf(d, tracks)),
      ...followStatements(db, userId, favsOf(d, artists)),
    ]);
  } catch (e) {
    // someone else imported it at the same moment: fine. Anything else is a real error.
    const done = await db.prepare("SELECT 1 FROM stats_state WHERE user_id = ?").bind(userId).first();
    if (!done) throw e;
  }
}

/** Import accounts that haven't come back since launch, a few at a time, so their plays show up too. */
async function importPending(env) {
  if (importsDone) return;
  const max = await launchUser(env);
  const { results } = await env.DB.prepare(`SELECT u.id FROM users u LEFT JOIN stats_state s ON s.user_id = u.id
    WHERE u.id <= ? AND s.user_id IS NULL LIMIT 2`).bind(max).all();
  for (const r of results) await importAccount(env, r.id);
  if (!results.length) importsDone = true;
}

// ------------------------------------------------------------------ reading a synced library
const historyOf = (d) => (Array.isArray(d.history) ? d.history : []).slice(0, 500)
  .map((h) => ({ t: String(h?.id ?? ""), at: Date.parse(h?.at) })).filter((h) => h.t && Number.isFinite(h.at) && h.at > 0);
const likedOf = (d, tracks) => {
  const seen = new Map();
  for (const x of Array.isArray(d.liked) ? d.liked : []) if (tracks.has(x?.id) && !seen.has(x.id)) seen.set(x.id, { t: x.id, at: Date.parse(x.at) || Date.now() });
  return [...seen.values()];
};
const favsOf = (d, artists) => [...new Set((Array.isArray(d.favArtists) ? d.favArtists : []).filter((n) => artists.has(n)))];

/** Make the account's public likes the same as its Liked Songs, and recount the songs concerned. */
function likeStatements(db, userId, liked, changed = liked.map((x) => x.t)) {
  const ids = JSON.stringify(liked), ch = JSON.stringify(changed);
  return [
    db.prepare("DELETE FROM likes WHERE user_id = ?1 AND track_id NOT IN (SELECT value ->> 't' FROM json_each(?2))").bind(userId, ids),
    db.prepare("INSERT OR IGNORE INTO likes (user_id, track_id, at) SELECT ?1, value ->> 't', value ->> 'at' FROM json_each(?2)").bind(userId, ids),
    db.prepare("INSERT OR IGNORE INTO track_stats (track_id) SELECT value FROM json_each(?1)").bind(ch),
    db.prepare(`UPDATE track_stats SET likes = (SELECT COUNT(*) FROM likes WHERE likes.track_id = track_stats.track_id)
      WHERE track_id IN (SELECT value FROM json_each(?1))`).bind(ch),
  ];
}
function followStatements(db, userId, names) {
  const j = JSON.stringify(names);
  return [
    db.prepare("DELETE FROM artist_follows WHERE user_id = ?1 AND artist NOT IN (SELECT value FROM json_each(?2))").bind(userId, j),
    db.prepare("INSERT OR IGNORE INTO artist_follows (user_id, artist) SELECT ?1, value FROM json_each(?2)").bind(userId, j),
  ];
}

/**
 * Before a library is saved over the old one: import the counts from the old copy if that hasn't
 * happened yet. Never gets in the way of saving.
 */
export async function beforeSave(env, user) {
  try { await stateOf(env, user.id); } catch (e) { if (!isMissing(e)) console.log("import", String(e)); }
}

/** After a library was saved: likes, followed artists, public playlists, and plays from older apps. */
export async function afterSave(env, user, data) {
  try {
    const db = env.DB, { tracks, artists } = await library(env);
    const st = await stateOf(env, user.id);
    const [likes, follows, pub] = await db.batch([
      db.prepare("SELECT track_id FROM likes WHERE user_id = ?").bind(user.id),
      db.prepare("SELECT artist FROM artist_follows WHERE user_id = ?").bind(user.id),
      db.prepare("SELECT playlist_id, name, description, track_ids, picture FROM public_playlists WHERE user_id = ?").bind(user.id),
    ]);
    const work = [];
    if (Array.isArray(data.liked)) {
      const want = likedOf(data, tracks), had = new Set(likes.results.map((r) => r.track_id)), ids = new Set(want.map((x) => x.t));
      const changed = [...want.filter((x) => !had.has(x.t)).map((x) => x.t), ...[...had].filter((t) => !ids.has(t))];
      if (changed.length) work.push(...likeStatements(db, user.id, want, changed));
    }
    if (Array.isArray(data.favArtists)) {
      const want = favsOf(data, artists), had = follows.results.map((r) => r.artist);
      if (want.length !== had.length || want.some((n) => !had.includes(n))) work.push(...followStatements(db, user.id, want));
    }
    if (Array.isArray(data.playlists)) for (const r of pub.results) {
      const p = data.playlists.find((x) => x?.id === r.playlist_id);
      work.push(...(p ? await playlistStatements(env, user.id, p, tracks, r) : unpublish(db, user.id, r.playlist_id)));
    }
    if (work.length) await db.batch(work);

    // older apps don't send plays; the newest entries of their history say the same thing
    const hist = historyOf(data);
    const sig = (await sha(hist.map((h) => h.at + h.t).join("|"))).slice(0, 16);
    if (hist.length && sig !== st.hist_sig) {
      const from = Math.max(st.imported_at, Date.parse(user.created) || 0);
      const events = hist.filter((h) => h.at > from).map((h) => ({ track: h.t, at: h.at, ms: tracks.has(h.t) ? threshold(tracks.get(h.t)) : 0 }));
      const r = events.length ? await countPlays(env, user, events, st) : {};
      if (!r.full) await db.prepare("UPDATE stats_state SET hist_sig = ? WHERE user_id = ?").bind(sig, user.id).run();
    }
  } catch (e) { if (!isMissing(e)) console.log("afterSave", String(e)); }
}

// ------------------------------------------------------------------ counting plays
async function countPlays(env, user, events, st) {
  const { tracks } = await library(env);
  const db = env.DB, now = Date.now(), today = Math.floor(now / DAY);
  const oldest = Math.max(now - MAX_AGE, st.cutoff + 1, (Date.parse(user.created) || 0) - 5 * 60000);
  const good = new Map();
  for (const e of events) {
    const t = tracks.get(e?.track), at = e?.at, ms = Math.floor(+e?.ms || 0);
    if (!t || !Number.isSafeInteger(at) || at < oldest || at > now + DAY || ms < threshold(t) - 1500) continue;
    const key = at + e.track;
    if (!good.has(key) || good.get(key).ms < ms) good.set(key, { t: e.track, at, ms: Math.min(ms, Math.ceil(t.duration * 4000) || ms) });
  }
  const list = [...good.values()].sort((a, b) => a.at - b.at);
  const ignored = events.length - list.length;
  if (!list.length) return { counted: 0, known: 0, ignored };
  const min = list[0].at, max = list[list.length - 1].at;
  const have = (await db.prepare("SELECT at, track_id FROM plays WHERE user_id = ? AND at BETWEEN ? AND ? ORDER BY at LIMIT ?")
    .bind(user.id, min - 3600000, max + MIN_GAP, ROW_CAP).all()).results;
  const keys = new Set(have.map((r) => r.at + r.track_id));
  const times = have.map((r) => r.at);
  const known = list.filter((e) => keys.has(e.at + e.t)), fresh = [];
  let left = DAY_CAP - (st.quota_day === today ? st.quota : 0), full = false, refused = 0;
  for (const e of list) {
    if (keys.has(e.at + e.t)) continue;
    if (left <= 0) { full = true; break; }
    let near = false, hour = 0;
    for (const x of times) { if (Math.abs(x - e.at) < MIN_GAP) near = true; if (x > e.at - 3600000 && x <= e.at) hour++; }
    if (near || hour >= HOUR_CAP) { refused++; continue; }
    times.push(e.at); fresh.push(e); left--;
  }
  const rid = crypto.randomUUID();
  const mine = "FROM plays WHERE user_id = ?1 AND at BETWEEN ?2 AND ?3 AND rid = ?4";
  const work = [];
  if (known.length) work.push(db.prepare(`UPDATE plays SET ms = MAX(ms, (SELECT value ->> 'ms' FROM json_each(?2) WHERE value ->> 'at' = plays.at AND value ->> 't' = plays.track_id))
    WHERE user_id = ?1 AND imported = 0 AND (at, track_id) IN (SELECT value ->> 'at', value ->> 't' FROM json_each(?2))`).bind(user.id, JSON.stringify(known)));
  let counted = 0;
  if (fresh.length) {
    work.push(
      // checked again here, inside the transaction, in case two devices report at the same moment
      db.prepare(`INSERT OR IGNORE INTO plays (user_id, at, track_id, ms, rid)
        SELECT ?1, value ->> 'at', value ->> 't', value ->> 'ms', ?3 FROM json_each(?2) j
        WHERE NOT EXISTS (SELECT 1 FROM plays p WHERE p.user_id = ?1 AND p.at > (j.value ->> 'at') - ${MIN_GAP} AND p.at < (j.value ->> 'at') + ${MIN_GAP})`)
        .bind(user.id, JSON.stringify(fresh), rid),
      // everything below adds up only the rows this request really stored (rid)
      db.prepare(`INSERT INTO user_tracks (user_id, track_id, plays, first_at, last_at) SELECT ?1, track_id, COUNT(*), MIN(at), MAX(at) ${mine} GROUP BY track_id
        ON CONFLICT(user_id, track_id) DO UPDATE SET plays = plays + excluded.plays,
          first_at = MIN(COALESCE(first_at, excluded.first_at), excluded.first_at), last_at = MAX(COALESCE(last_at, 0), excluded.last_at)`).bind(user.id, min, max, rid),
      db.prepare(`INSERT INTO track_stats (track_id, plays) SELECT track_id, COUNT(*) ${mine} GROUP BY track_id
        ON CONFLICT(track_id) DO UPDATE SET plays = plays + excluded.plays`).bind(user.id, min, max, rid),
      db.prepare(`INSERT INTO track_days (day, track_id, plays) SELECT at / ${DAY}, track_id, COUNT(*) ${mine} GROUP BY 1, 2
        ON CONFLICT(day, track_id) DO UPDATE SET plays = plays + excluded.plays`).bind(user.id, min, max, rid),
      db.prepare(`UPDATE stats_state SET quota = CASE WHEN quota_day = ?2 THEN quota ELSE 0 END + ?3, quota_day = ?2 WHERE user_id = ?1`).bind(user.id, today, fresh.length),
    );
  }
  if (work.length) {
    work.push(db.prepare("DELETE FROM stats_cache WHERE key = ?").bind("me:" + user.id));
    const res = await db.batch(work);
    if (fresh.length) counted = res[known.length ? 1 : 0].meta.changes;
  }
  return { counted, known: known.length, ignored: ignored + refused, full };
}

// ------------------------------------------------------------------ public numbers
export async function cached(env, key, ttl, make) {
  const row = await env.DB.prepare("SELECT body, at FROM stats_cache WHERE key = ?").bind(key).first();
  if (row && Date.now() - row.at < ttl) return JSON.parse(row.body);
  const val = await make();
  await env.DB.prepare("INSERT OR REPLACE INTO stats_cache (key, body, at) VALUES (?, ?, ?)").bind(key, JSON.stringify(val), Date.now()).run();
  return val;
}

/** The public numbers, worked out at most once a minute. */
export const publicNumbers = (env) => cached(env, "public", STATS_TTL, () => publicStats(env));

async function publicStats(env) {
  await importPending(env);
  const db = env.DB, { tracks, artists } = await library(env), now = Date.now();
  const [tot, days, recent, fol, hid] = await db.batch([
    db.prepare("SELECT track_id, plays, likes FROM track_stats"),
    db.prepare("SELECT track_id, SUM(plays) AS plays FROM track_days WHERE day > ? GROUP BY track_id").bind(Math.floor(now / DAY) - LISTENER_DAYS),
    db.prepare("SELECT track_id, user_id FROM user_tracks WHERE last_at > ?").bind(now - LISTENER_DAYS * DAY),
    db.prepare("SELECT artist, COUNT(*) AS n FROM artist_follows GROUP BY artist"),
    db.prepare("SELECT track_id FROM hidden"),
  ]);
  const hidden = new Set(hid.results.map((r) => r.track_id));
  const shown = (id) => tracks.has(id) && !hidden.has(id);
  const out = { updated: now, days: LISTENER_DAYS, tracks: {}, artists: {}, chart: [] };
  for (const r of tot.results) if (shown(r.track_id)) out.tracks[r.track_id] = { plays: r.plays, likes: r.likes };
  const listeners = new Map();
  for (const r of recent.results) if (shown(r.track_id)) for (const a of tracks.get(r.track_id).artists) {
    if (!listeners.has(a)) listeners.set(a, new Set());
    listeners.get(a).add(r.user_id);
  }
  const followers = new Map(fol.results.map((r) => [r.artist, r.n]));
  for (const [name, ids] of artists) out.artists[name] = {
    listeners: listeners.get(name)?.size || 0, followers: followers.get(name) || 0,
    plays: ids.reduce((s, id) => s + (out.tracks[id]?.plays || 0), 0),
  };
  out.chart = days.results.filter((r) => shown(r.track_id) && r.plays > 0).sort((a, b) => b.plays - a.plays || (a.track_id < b.track_id ? -1 : 1))
    .slice(0, 50).map((r) => ({ id: r.track_id, plays: r.plays }));
  return out;
}

// ------------------------------------------------------------------ one person's numbers
/** Top songs, artists and albums from [[track, plays]]. */
function tops(rows, { tracks }, n = 10) {
  const song = new Map(), artist = new Map(), album = new Map();
  const add = (m, k, v) => m.set(k, (m.get(k) || 0) + v);
  let plays = 0;
  for (const [id, c] of rows) {
    const t = tracks.get(id);
    if (!t) continue;
    plays += c; add(song, id, c); add(album, t.album, c);
    for (const a of t.artists) add(artist, a, c);
  }
  const top = (m) => [...m].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1)).slice(0, n);
  return { plays, songs: top(song), artists: top(artist), albums: top(album), songCount: song.size, artistCount: artist.size };
}
const minutes = (rows) => Math.round(rows.reduce((s, r) => s + (r.imported ? 0 : r.ms), 0) / 60000);
const pairs = (rows) => rows.map((r) => [r.track_id, 1]);

async function myStats(env, user, tz) {
  await stateOf(env, user.id);
  const db = env.DB, L = await library(env), now = Date.now();
  const [half, all, first] = await db.batch([
    db.prepare("SELECT at, track_id, ms, imported FROM plays WHERE user_id = ? AND at >= ? ORDER BY at DESC LIMIT ?").bind(user.id, now - 183 * DAY, ROW_CAP),
    db.prepare("SELECT track_id, plays FROM user_tracks WHERE user_id = ?").bind(user.id),
    db.prepare(`SELECT (SELECT MIN(at) FROM plays WHERE user_id = ?1) AS since, (SELECT MIN(first_at) FROM user_tracks WHERE user_id = ?1) AS counted,
      (SELECT SUM(ms) FROM plays WHERE user_id = ?1 AND imported = 0) AS ms`).bind(user.id),
  ]);
  const rows = half.results, month = rows.filter((r) => r.at >= now - 28 * DAY);
  const dayOf = (at) => Math.floor((at + tz * 60000) / DAY), today = dayOf(now);
  const perDay = new Map();
  for (const r of rows) perDay.set(dayOf(r.at), (perDay.get(dayOf(r.at)) || 0) + 1);
  // a streak is days in a row with a play; today not having one yet doesn't end it
  let streak = 0;
  for (let d = perDay.has(today) ? today : today - 1; perDay.has(d); d--) streak++;
  let longest = 0, run = 0, prev = null;
  for (const d of [...perDay.keys()].sort((a, b) => a - b)) { run = prev !== null && d === prev + 1 ? run + 1 : 1; prev = d; longest = Math.max(longest, run); }
  const f = first.results[0] || {};
  return {
    since: f.since || null,            // the oldest play with a date
    minutesSince: f.counted || null,   // listening time is measured from here on
    ranges: {
      month: { ...tops(pairs(month), L), minutes: minutes(month) },
      half: { ...tops(pairs(rows), L), minutes: minutes(rows) },
      all: { ...tops(all.results.map((r) => [r.track_id, r.plays]), L), minutes: Math.round((f.ms || 0) / 60000) },
    },
    streak: { now: streak, longest },
    daily: Array.from({ length: 28 }, (_, i) => perDay.get(today - 27 + i) || 0),
  };
}

async function recap(env, user, params, tz) {
  await stateOf(env, user.id);
  const month = /^(20\d\d)-(0[1-9]|1[0-2])$/.exec(params.get("month") || ""), year = /^(20\d\d)$/.exec(params.get("year") || "");
  if (!month && !year) return null;
  const y = +(month || year)[1], m = month ? +month[2] - 1 : 0;
  const from = Date.UTC(y, m, 1) - tz * 60000, to = (month ? Date.UTC(y, m + 1, 1) : Date.UTC(y + 1, 0, 1)) - tz * 60000;
  const db = env.DB, L = await library(env);
  const [res, fresh, first] = await db.batch([
    db.prepare("SELECT at, track_id, ms, imported FROM plays WHERE user_id = ? AND at >= ? AND at < ? ORDER BY at LIMIT ?").bind(user.id, from, to, ROW_CAP),
    db.prepare("SELECT track_id, first_at FROM user_tracks WHERE user_id = ? AND imported = 0 AND first_at >= ? AND first_at < ? ORDER BY first_at").bind(user.id, from, to),
    db.prepare("SELECT MIN(at) AS since FROM plays WHERE user_id = ?").bind(user.id),
  ]);
  const rows = res.results, perDay = new Map();
  for (const r of rows) { const d = Math.floor((r.at + tz * 60000) / DAY); perDay.set(d, (perDay.get(d) || 0) + 1); }
  const best = [...perDay].sort((a, b) => b[1] - a[1] || a[0] - b[0])[0];
  return {
    since: first.results[0]?.since || null, from, to, ...tops(pairs(rows), L, 5), minutes: minutes(rows),
    partMinutes: rows.some((r) => r.imported), days: perDay.size,
    bestDay: best ? { day: new Date(best[0] * DAY).toISOString().slice(0, 10), plays: best[1] } : null,
    discovered: fresh.results.map((r) => r.track_id).filter((id) => L.tracks.has(id)),
  };
}

// ------------------------------------------------------------------ profiles
export const clean = (s, max, lines = false) => {
  let v = String(s ?? "").normalize("NFC").replace(/[\u202a-\u202e\u2066-\u2069\u200b\u200e\u200f\ufeff]/g, "");
  v = lines ? v.replace(/\r/g, "").replace(/[\u0000-\u0009\u000b-\u001f\u007f]/g, " ").replace(/\n{2,}/g, "\n") : v.replace(/[\u0000-\u001f\u007f\s]+/g, " ");
  return [...v.trim()].slice(0, max).join("");
};
const picUrl = (id) => (id ? "/api/picture/" + id : null);
export const card = (r) => ({ username: r.username, name: r.name || r.username, picture: picUrl(r.picture) });

/** What the bytes really are, whatever they claim to be, with the size in pixels. Null = not a picture we take. */
export function sniffImage(b) {
  const u16 = (i) => (b[i] << 8) | b[i + 1], str = (i, n) => String.fromCharCode(...b.subarray(i, i + n));
  if (b.length < 64) return null;
  if (b[0] === 0x89 && str(1, 3) === "PNG" && b[4] === 13 && b[5] === 10 && b[6] === 26 && b[7] === 10 && str(12, 4) === "IHDR")
    return { type: "image/png", w: u16(16) * 65536 + u16(18), h: u16(20) * 65536 + u16(22) };
  if (b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff) {
    for (let i = 2; i + 9 < b.length && b[i] === 0xff;) {
      const k = b[i + 1];
      if (k === 0xff) { i++; continue; }
      if (k >= 0xc0 && k <= 0xcf && k !== 0xc4 && k !== 0xc8 && k !== 0xcc) return { type: "image/jpeg", w: u16(i + 7), h: u16(i + 5) };
      if (k === 0xda || k === 0xd9) return null;
      i += 2 + u16(i + 2);
    }
    return null;
  }
  if (str(0, 4) === "RIFF" && str(8, 4) === "WEBP") {
    const f = str(12, 4);
    if (f === "VP8 " && b[23] === 0x9d && b[24] === 1 && b[25] === 0x2a) return { type: "image/webp", w: (b[26] | (b[27] << 8)) & 0x3fff, h: (b[28] | (b[29] << 8)) & 0x3fff };
    if (f === "VP8L" && b[20] === 0x2f) { const v = b[21] | (b[22] << 8) | (b[23] << 16) | (b[24] << 24); return { type: "image/webp", w: (v & 0x3fff) + 1, h: ((v >> 14) & 0x3fff) + 1 }; }
  }
  return null;
}

/** "data:image/…;base64,…" → {bytes, type}, or {error}. */
function readPicture(s) {
  const m = typeof s === "string" && /^data:image\/[a-z+.-]+;base64,([A-Za-z0-9+/]+=*)$/.exec(s);
  if (!m) return { error: "That isn't a picture we can use. Try a JPEG or PNG", status: 415 };
  if (m[1].length > MAX_PICTURE * 1.4) return { error: "That picture is too big", status: 413 };
  let bytes;
  try { bytes = Uint8Array.from(atob(m[1]), (c) => c.charCodeAt(0)); } catch { return { error: "That picture is damaged", status: 415 }; }
  if (bytes.length > MAX_PICTURE) return { error: "That picture is too big", status: 413 };
  const info = sniffImage(bytes);
  if (!info) return { error: "That isn't a picture we can use. Try a JPEG or PNG", status: 415 };
  if (info.w < 32 || info.h < 32 || info.w > 1024 || info.h > 1024) return { error: "Pictures need to be between 32 and 1024 pixels wide", status: 415 };
  return { bytes, type: info.type };
}

const unpublish = (db, userId, pid) => [
  db.prepare("DELETE FROM pictures WHERE user_id = ?1 AND id = (SELECT picture FROM public_playlists WHERE user_id = ?1 AND playlist_id = ?2)").bind(userId, pid),
  db.prepare("DELETE FROM public_playlists WHERE user_id = ? AND playlist_id = ?").bind(userId, pid),
];

/** Store (or refresh) the public copy of a playlist. Only songs everyone has are listed. */
async function playlistStatements(env, userId, p, tracks, old = null) {
  const db = env.DB;
  const name = clean(p.name, 100) || "Playlist", description = clean(p.description, 300, true);
  const ids = JSON.stringify((Array.isArray(p.trackIds) ? p.trackIds : []).filter((id) => tracks.has(id)).slice(0, 1000));
  const pic = p.image ? readPicture(p.image) : {};
  const picture = pic.bytes ? (await sha(userId + ":" + p.id + ":" + p.image)).slice(0, 32) : null;
  if (old && old.name === name && old.description === description && old.track_ids === ids && old.picture === picture) return [];
  const out = [];
  if (old?.picture && old.picture !== picture) out.push(db.prepare("DELETE FROM pictures WHERE id = ? AND user_id = ?").bind(old.picture, userId));
  if (picture && picture !== old?.picture) out.push(db.prepare("INSERT OR IGNORE INTO pictures (id, user_id, type, data, created) VALUES (?, ?, ?, ?, ?)").bind(picture, userId, pic.type, pic.bytes, Date.now()));
  out.push(db.prepare(`INSERT INTO public_playlists (user_id, playlist_id, name, description, track_ids, picture, updated) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
    ON CONFLICT(user_id, playlist_id) DO UPDATE SET name = ?3, description = ?4, track_ids = ?5, picture = ?6, updated = ?7`).bind(userId, String(p.id), name, description, ids, picture, Date.now()));
  return out;
}

const PROFILE = `SELECT u.id, u.username, u.created, p.name, p.bio, p.picture, COALESCE(p.public, 0) AS public,
  COALESCE(p.show_activity, 0) AS show_activity, COALESCE(p.show_likes, 0) AS show_likes FROM users u LEFT JOIN profiles p ON p.user_id = u.id`;
const count = (r) => r.results[0]?.n || 0;

/** The part of an account anyone may see. `viewer` is the signed-in account looking, if any. */
async function publicProfile(env, username, viewer) {
  const db = env.DB;
  const p = await db.prepare(PROFILE + " WHERE u.username = ?").bind(username).first();
  if (!p || (!p.public && p.id !== viewer?.id)) return null;
  const { tracks, artists } = await library(env), now = Date.now();
  const [followers, following, you, pls, likes, month, all, hid] = await db.batch([
    db.prepare("SELECT COUNT(*) AS n FROM user_follows WHERE followee = ?").bind(p.id),
    db.prepare("SELECT COUNT(*) AS n FROM user_follows WHERE follower = ?").bind(p.id),
    db.prepare("SELECT COUNT(*) AS n FROM user_follows WHERE follower = ? AND followee = ?").bind(viewer?.id || 0, p.id),
    db.prepare("SELECT playlist_id, name, description, track_ids, picture FROM public_playlists WHERE user_id = ? ORDER BY updated DESC LIMIT 100").bind(p.id),
    db.prepare("SELECT track_id FROM likes WHERE user_id = ? AND ? = 1 ORDER BY at DESC LIMIT 500").bind(p.id, p.show_likes),
    db.prepare("SELECT track_id, COUNT(*) AS plays FROM plays WHERE user_id = ? AND ? = 1 AND at >= ? GROUP BY track_id").bind(p.id, p.show_activity, now - 28 * DAY),
    db.prepare("SELECT track_id, plays FROM user_tracks WHERE user_id = ? AND ? = 1").bind(p.id, p.show_activity),
    db.prepare("SELECT track_id FROM hidden"),
  ]);
  const hidden = new Set(hid.results.map((r) => r.track_id));
  const seen = { tracks: new Map([...tracks].filter(([id]) => !hidden.has(id))), artists };
  const topOf = (r) => { const t = tops(r.results.map((x) => [x.track_id, x.plays]), seen); return { plays: t.plays, songs: t.songs, artists: t.artists }; };
  return {
    ...card(p), bio: p.bio || "", joined: String(p.created).slice(0, 7), public: !!p.public, you: p.id === viewer?.id,
    followers: count(followers), following: count(following), followed: count(you) > 0,
    playlists: pls.results.map((r) => publicList(r, seen.tracks)),
    likes: p.show_likes ? likes.results.map((r) => r.track_id).filter((id) => seen.tracks.has(id)) : null,
    verified: await artistsOf(env, p.id),
    activity: p.show_activity ? { month: topOf(month), all: topOf(all) } : null,
  };
}
const publicList = (r, tracks) => ({ id: r.playlist_id, name: r.name, description: r.description, picture: picUrl(r.picture), trackIds: JSON.parse(r.track_ids).filter((id) => tracks.has(id)) });

async function myProfile(env, user) {
  const db = env.DB;
  const p = await db.prepare(PROFILE + " WHERE u.id = ?").bind(user.id).first();
  const [pls, fol, followers] = await db.batch([
    db.prepare("SELECT playlist_id FROM public_playlists WHERE user_id = ?").bind(user.id),
    db.prepare(`SELECT u.username, p.name, p.picture FROM user_follows f JOIN users u ON u.id = f.followee JOIN profiles p ON p.user_id = u.id AND p.public = 1
      WHERE f.follower = ? ORDER BY f.at DESC LIMIT 200`).bind(user.id),
    db.prepare("SELECT COUNT(*) AS n FROM user_follows WHERE followee = ?").bind(user.id),
  ]);
  return {
    ...card(p), bio: p.bio || "", public: !!p.public, showActivity: !!p.show_activity, showLikes: !!p.show_likes,
    playlists: pls.results.map((r) => r.playlist_id), following: fol.results.map(card), followers: count(followers),
  };
}

// ------------------------------------------------------------------ account removal
/** Everything personal goes with the account. Public totals keep their (nameless) plays; likes and followers drop. */
export async function forgetAccount(env, userId) {
  await forgetArtistAccount(env, userId);
  try {
    const db = env.DB;
    const liked = (await db.prepare("SELECT track_id FROM likes WHERE user_id = ?").bind(userId).all()).results.map((r) => r.track_id);
    await db.batch([
      ...likeStatements(db, userId, [], liked),
      ...["plays", "user_tracks", "artist_follows", "profiles", "pictures", "public_playlists", "stats_state"].map((t) => db.prepare(`DELETE FROM ${t} WHERE user_id = ?`).bind(userId)),
      db.prepare("DELETE FROM user_follows WHERE follower = ?1 OR followee = ?1").bind(userId),
      db.prepare("DELETE FROM stats_cache WHERE key = ?").bind("me:" + userId),
    ]);
  } catch (e) { if (!isMissing(e)) throw e; }
}

// ------------------------------------------------------------------ routes
/** Answers the addresses above; null when the path isn't one of them. */
export async function handleSocial({ request, env, path, method, url, json, fail, body, getUser, isAdmin, cors }) {
  if (!/^\/api\/(stats|people|plays|profile|picture|follow|u|me)(\/|$)/.test(path) || path === "/api/me") return null;
  try { return await route(); } catch (e) {
    if (isMissing(e)) return fail(503, "Profiles and stats aren't set up on this server yet");
    throw e;
  }

  async function route() {
    const db = env.DB;
    let m;
    // ---- for everyone, signed in or not
    if (path === "/api/stats" && method === "GET") return json(await withArtistAccounts(env, await publicNumbers(env)), 200, { "Cache-Control": "public, max-age=30" });
    if ((m = /^\/api\/picture\/([0-9a-f]{32})$/.exec(path)) && method === "GET") {
      const r = await db.prepare("SELECT type, data FROM pictures WHERE id = ?").bind(m[1]).first();
      if (!r) return fail(404, "Not found");
      return new Response(new Uint8Array(r.data), { headers: { ...cors, "Content-Type": r.type, "Cache-Control": "public, max-age=31536000, immutable",
        "X-Content-Type-Options": "nosniff", "Content-Security-Policy": "default-src 'none'; sandbox" } });
    }
    if (path === "/api/people" && method === "GET") {
      const q = clean(url.searchParams.get("q"), 40).replace(/[\\%_]/g, "\\$&");
      const { results } = await db.prepare(`SELECT u.username, p.name, p.picture FROM profiles p JOIN users u ON u.id = p.user_id
        WHERE p.public = 1 AND (u.username LIKE ?1 ESCAPE '\\' OR p.name LIKE ?1 ESCAPE '\\') ORDER BY p.updated DESC LIMIT 30`).bind("%" + q + "%").all();
      return json({ people: results.map(card) });
    }
    if ((m = /^\/api\/u\/([A-Za-z0-9_.]{3,20})(?:\/playlists\/([\w-]{1,64}))?$/.exec(path)) && method === "GET") {
      const p = await publicProfile(env, m[1], await getUser());
      if (!p) return fail(404, "This profile is private or doesn't exist");
      if (!m[2]) return json(p);
      const pl = p.playlists.find((x) => x.id === m[2]);
      return pl ? json({ ...pl, owner: { username: p.username, name: p.name, picture: p.picture } }) : fail(404, "This playlist is private or doesn't exist");
    }

    // ---- signed in
    const user = await getUser();
    if (!user) return fail(401, "Sign in again");
    const tz = Math.max(-840, Math.min(840, Math.round(+url.searchParams.get("tz")) || 0)); // minutes ahead of UTC

    if (path === "/api/plays" && method === "POST") {
      const { events } = await body(request);
      if (!Array.isArray(events) || !events.length || events.length > MAX_EVENTS) return fail(400, "Bad plays");
      const r = await countPlays(env, user, events, await stateOf(env, user.id));
      if (r.full) return json({ ...r, error: "Too many plays today" }, 429);
      return json(r);
    }
    if (path === "/api/plays" && method === "DELETE") {
      await stateOf(env, user.id);
      await db.batch([
        db.prepare("DELETE FROM plays WHERE user_id = ?").bind(user.id),
        db.prepare("DELETE FROM user_tracks WHERE user_id = ?").bind(user.id),
        db.prepare("DELETE FROM stats_cache WHERE key = ?").bind("me:" + user.id),
        // plays from before this moment can't come back from another device
        db.prepare("UPDATE stats_state SET cutoff = ?, hist_sig = NULL WHERE user_id = ?").bind(Date.now(), user.id),
      ]);
      return json({ ok: true });
    }
    if (path === "/api/me/stats" && method === "GET") {
      const s = await cached(env, "me:" + user.id, MY_STATS_TTL, async () => ({ tz, s: await myStats(env, user, tz) }));
      return json(s.tz === tz ? s.s : await myStats(env, user, tz));
    }
    if (path === "/api/me/recap" && method === "GET") {
      const r = await recap(env, user, url.searchParams, tz);
      return r ? json(r) : fail(400, "Bad month");
    }

    if (path === "/api/profile" && method === "GET") return json(await myProfile(env, user));
    if (path === "/api/profile" && method === "PUT") {
      const b = await body(request);
      const old = await db.prepare(PROFILE + " WHERE u.id = ?").bind(user.id).first();
      const flag = (v, was) => (typeof v === "boolean" ? +v : was);
      const name = "name" in b ? clean(b.name, 30) : old.name, bio = "bio" in b ? clean(b.bio, 160, true) : old.bio;
      await db.prepare(`INSERT INTO profiles (user_id, name, bio, public, show_activity, show_likes, updated) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
        ON CONFLICT(user_id) DO UPDATE SET name = ?2, bio = ?3, public = ?4, show_activity = ?5, show_likes = ?6, updated = ?7`)
        .bind(user.id, name || null, bio || null, flag(b.public, old.public), flag(b.showActivity, old.show_activity), flag(b.showLikes, old.show_likes), Date.now()).run();
      return json(await myProfile(env, user));
    }
    if (path === "/api/profile/picture" && (method === "PUT" || method === "DELETE")) {
      const gone = db.prepare("DELETE FROM pictures WHERE user_id = ?1 AND id = (SELECT picture FROM profiles WHERE user_id = ?1)").bind(user.id);
      let id = null, add = [];
      if (method === "PUT") {
        const pic = readPicture((await body(request)).image);
        if (pic.error) return fail(pic.status, pic.error);
        id = hex(crypto.getRandomValues(new Uint8Array(16)));
        add = [db.prepare("INSERT INTO pictures (id, user_id, type, data, created) VALUES (?, ?, ?, ?, ?)").bind(id, user.id, pic.type, pic.bytes, Date.now())];
      }
      await db.batch([gone, ...add, db.prepare(`INSERT INTO profiles (user_id, picture, updated) VALUES (?1, ?2, ?3)
        ON CONFLICT(user_id) DO UPDATE SET picture = ?2, updated = ?3`).bind(user.id, id, Date.now())]);
      return json({ picture: picUrl(id) });
    }
    if ((m = /^\/api\/profile\/playlists\/([\w-]{1,64})$/.exec(path)) && (method === "PUT" || method === "DELETE")) {
      if (method === "DELETE") { await db.batch(unpublish(db, user.id, m[1])); return json({ ok: true }); }
      const row = await db.prepare("SELECT data FROM userdata WHERE user_id = ?").bind(user.id).first();
      const p = JSON.parse(row?.data || "{}").playlists?.find((x) => x?.id === m[1]);
      if (!p) return fail(404, "That playlist hasn't reached your account yet. Try again in a moment");
      const old = await db.prepare("SELECT * FROM public_playlists WHERE user_id = ? AND playlist_id = ?").bind(user.id, m[1]).first();
      const work = await playlistStatements(env, user.id, p, (await library(env)).tracks, old);
      if (work.length) await db.batch(work);
      return json({ ok: true });
    }
    if ((m = /^\/api\/follow\/([A-Za-z0-9_.]{3,20})$/.exec(path)) && (method === "PUT" || method === "DELETE")) {
      const who = await db.prepare(PROFILE + " WHERE u.username = ?").bind(m[1]).first();
      if (method === "DELETE") {
        if (who) await db.prepare("DELETE FROM user_follows WHERE follower = ? AND followee = ?").bind(user.id, who.id).run();
        return json({ ok: true });
      }
      if (!who || !who.public) return fail(404, "This profile is private or doesn't exist");
      if (who.id === user.id) return fail(400, "You can't follow yourself");
      await db.prepare("INSERT OR IGNORE INTO user_follows (follower, followee, at) VALUES (?, ?, ?)").bind(user.id, who.id, Date.now()).run();
      return json({ ok: true });
    }
    if ((m = /^\/api\/u\/([A-Za-z0-9_.]{3,20})\/profile$/.exec(path)) && method === "DELETE") {
      if (!isAdmin(user)) return fail(403, "Only the admin can do that");
      const who = await db.prepare("SELECT id FROM users WHERE username = ?").bind(m[1]).first();
      if (!who) return fail(404, "Not found");
      await db.batch([
        db.prepare("DELETE FROM pictures WHERE user_id = ?1 AND id = (SELECT picture FROM profiles WHERE user_id = ?1)").bind(who.id),
        db.prepare("UPDATE profiles SET name = NULL, bio = NULL, picture = NULL, updated = ? WHERE user_id = ?").bind(Date.now(), who.id),
      ]);
      return json({ ok: true });
    }
    return fail(404, "Not found");
  }
}
