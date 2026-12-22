// Verified artist accounts: who owns an artist page, the numbers they can see, and their bio.
// Called from worker/api.js. Tables: worker/migrations/0002_artist_accounts.sql.
//
//   GET    /api/artists/mine                        the pages I own and my requests, with their answers
//   PUT    /api/artists/:artist/claim   {note?}     ask for an artist page        DELETE cancels it
//   GET    /api/artists/:artist/stats               owners and the admin only
//   PUT    /api/artists/:artist/bio     {bio}       owners and the admin only     DELETE brings the original back
//   GET    /api/admin/artists                       admin only: waiting requests and linked accounts
//   PUT    /api/admin/artists/claims/:id {approve: true|false}                    admin only
//   PUT    /api/admin/artists/:artist/owners/:username                            admin only: link an account
//   DELETE /api/admin/artists/:artist/owners/:username                            admin only: unlink it
//   GET    /api/stats (social.js) adds verified, owners and bio to the artists that have them.
//
// RULES
// - An account only ever becomes an owner through the admin: by approving its request or by linking it.
//   Nothing is approved by itself, and a username that equals the artist's name means nothing.
// - Ownership is looked up on every request, never remembered, so unlinking takes effect at once. It also
//   removes a bio which that account wrote.
// - An account can own several artists, and an artist can have several owners (a duo, a manager). Each
//   account is approved and unlinked on its own; owners share the page's one bio.
// - Everyone can see THAT an artist is verified. WHICH account owns it is only shown while that account's
//   profile is public.
// - Limits: one waiting request per account and artist, 5 requests a day per account and 20 per
//   address, and a week between a "declined" and asking for the same artist again.
//
// ARTIST STATS AND LISTENERS' PRIVACY
// - Only counts, never who: no usernames, ids, times of day or locations. Days are whole UTC days.
// - Totals, likes, followers, monthly listeners and recent plays of the top songs can be seen by everyone
//   on /api/stats already, so owners always see them.
// - Plays per day and the previous period are not public, and with one or two listeners they would say
//   when that one person listened. They need at least MIN_LISTENERS different accounts in the
//   period; below that the answer says "few" instead of the numbers. The admin gets the same answer.
// - Plays imported from before counting started have no dates. They are only in the total (`undated`).
// - A comparison needs two full periods of counting; until then `previous` is null and `compareFrom`
//   says when it starts. Followers have no dates at all, so there is no change to show for them.

import { library, cached, clean, card, isMissing, publicNumbers, LISTENER_DAYS } from "./social.js";

const DAY = 86400000;
const MIN_LISTENERS = 3;
const STATS_TTL = 120000;
const CLAIMS_PER_DAY = 5, CLAIMS_PER_IP = 20, WAIT_AFTER_NO = 7 * DAY;
const MAX_NOTE = 300, MAX_BIO = 600;

const OWNER_CARDS = `SELECT o.artist, u.username, p.name, p.picture, COALESCE(p.public, 0) AS public
  FROM artist_owners o JOIN users u ON u.id = o.user_id LEFT JOIN profiles p ON p.user_id = o.user_id`;

/** Verified marks, public owners and owners' bios, added to the public numbers. Always read fresh. */
export async function withArtistAccounts(env, stats) {
  try {
    const [own, bios] = await env.DB.batch([
      env.DB.prepare(OWNER_CARDS + " ORDER BY o.since"),
      env.DB.prepare("SELECT artist, bio FROM artist_bios"),
    ]);
    for (const r of own.results) {
      const a = stats.artists[r.artist];
      if (!a) continue;
      a.verified = true;
      if (r.public) (a.owners ||= []).push(card(r));
    }
    for (const r of bios.results) if (stats.artists[r.artist]) stats.artists[r.artist].bio = r.bio;
  } catch (e) { if (!isMissing(e)) throw e; }
  return stats;
}

/** The artists an account owns: [name]. Nothing on a server without the tables. */
export async function artistsOf(env, userId) {
  try {
    const { artists } = await library(env);
    const { results } = await env.DB.prepare("SELECT artist FROM artist_owners WHERE user_id = ? ORDER BY since").bind(userId).all();
    return results.map((r) => r.artist).filter((n) => artists.has(n));
  } catch (e) { if (isMissing(e)) return []; throw e; }
}

/** A removed account takes its requests, links and the bios it wrote with it. */
export async function forgetArtistAccount(env, userId) {
  try {
    await env.DB.batch(["artist_claims", "artist_owners", "artist_bios"].map((t) => env.DB.prepare(`DELETE FROM ${t} WHERE user_id = ?`).bind(userId)));
  } catch (e) { if (!isMissing(e)) throw e; }
}

const owns = async (env, user, artist) => !!(await env.DB.prepare("SELECT 1 FROM artist_owners WHERE artist = ? AND user_id = ?").bind(artist, user.id).first());

async function mine(env, user) {
  const { artists } = await library(env);
  const [own, claims] = await env.DB.batch([
    env.DB.prepare("SELECT artist, since FROM artist_owners WHERE user_id = ? ORDER BY since").bind(user.id),
    // the newest request for each artist
    env.DB.prepare(`SELECT artist, note, status, created, decided, MAX(id) AS id FROM artist_claims WHERE user_id = ? AND status != 'cancelled'
      GROUP BY artist ORDER BY id DESC LIMIT 100`).bind(user.id),
  ]);
  const owned = own.results.filter((r) => artists.has(r.artist)), has = new Set(owned.map((r) => r.artist));
  return {
    owned,
    claims: claims.results.filter((r) => artists.has(r.artist) && !has.has(r.artist) && r.status !== "approved")
      .map((r) => ({ artist: r.artist, note: r.note, status: r.status, created: r.created, decided: r.decided })),
  };
}

/** Plays that came without a date, per song: everything counted minus what is on a day. It never changes once imported. */
const undatedPlays = (env) => cached(env, "undated", DAY, async () => {
  const [all, dated] = await env.DB.batch([
    env.DB.prepare("SELECT track_id, plays FROM track_stats"),
    env.DB.prepare("SELECT track_id, SUM(plays) AS plays FROM track_days GROUP BY track_id"),
  ]);
  const d = new Map(dated.results.map((r) => [r.track_id, r.plays]));
  return Object.fromEntries(all.results.map((r) => [r.track_id, r.plays - (d.get(r.track_id) || 0)]).filter(([, n]) => n > 0));
});

async function artistStats(env, name) {
  const pub = await publicNumbers(env), undated = await undatedPlays(env);
  const { artists } = await library(env), db = env.DB, now = Date.now();
  const me = pub.artists[name] || { listeners: 0, followers: 0, plays: 0 };
  const ids = artists.get(name).filter((id) => pub.tracks[id]), list = JSON.stringify(ids);
  const today = Math.floor(now / DAY), span = LISTENER_DAYS, from = today - span + 1;
  const mineOnly = "track_id IN (SELECT value FROM json_each(?1))";
  const [days, before, likes, first] = await db.batch([
    db.prepare(`SELECT day, track_id, plays FROM track_days WHERE day BETWEEN ?2 AND ?3 AND ${mineOnly}`).bind(list, from - span, today),
    // different accounts in the 28 days before these; one look per account at its own plays
    db.prepare(`SELECT COUNT(*) AS n FROM users u WHERE EXISTS (SELECT 1 FROM plays p WHERE p.user_id = u.id AND p.at >= ?2 AND p.at < ?3 AND p.imported = 0 AND ${mineOnly})`)
      .bind(list, now - 2 * span * DAY, now - span * DAY),
    db.prepare(`SELECT COALESCE(SUM(at >= ?2), 0) AS now, COALESCE(SUM(at < ?2 AND at >= ?3), 0) AS before FROM likes WHERE ${mineOnly}`)
      .bind(list, now - span * DAY, now - 2 * span * DAY),
    db.prepare("SELECT MIN(day) AS day FROM track_days"),
  ]);
  const daily = Array(span).fill(0), recent = new Map();
  let plays = 0, playsBefore = 0;
  for (const r of days.results) {
    if (r.day < from) { playsBefore += r.plays; continue; }
    plays += r.plays; daily[r.day - from] += r.plays;
    recent.set(r.track_id, (recent.get(r.track_id) || 0) + r.plays);
  }
  const start = first.results[0]?.day ?? null, had = before.results[0].n, l = likes.results[0];
  // plays without a listener: that account cleared its history or is gone, which is one person too
  const comparable = start !== null && start <= from - span, few = had < MIN_LISTENERS && (had > 0 || playsBefore > 0);
  const top = (of) => ids.map((id) => [id, of(id)]).filter(([, c]) => c).sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1)).slice(0, 10);
  return {
    artist: name, days: span, minListeners: MIN_LISTENERS, updated: now,
    totals: {
      plays: me.plays, undated: Math.min(me.plays, ids.reduce((s, id) => s + (undated[id] || 0), 0)),
      listeners: me.listeners, followers: me.followers, likes: ids.reduce((s, id) => s + pub.tracks[id].likes, 0),
    },
    since: start === null ? null : start * DAY,
    period: { plays, listeners: me.listeners, likes: l.now },
    previous: comparable && !few ? { plays: playsBefore, listeners: had, likes: l.before } : null,
    previousFew: comparable && few,
    compareFrom: comparable || start === null ? null : (start + 2 * span - 1) * DAY,
    from: from * DAY,
    daily: me.listeners >= MIN_LISTENERS || !plays ? daily : null, // null: too few listeners to show days
    songs: { recent: top((id) => recent.get(id) || 0), all: top((id) => pub.tracks[id].plays) }, // [[id, plays]]
  };
}

const saveBio = (db, artist, bio, userId) => (bio
  ? db.prepare("INSERT INTO artist_bios (artist, bio, user_id, updated) VALUES (?1, ?2, ?3, ?4) ON CONFLICT(artist) DO UPDATE SET bio = ?2, user_id = ?3, updated = ?4").bind(artist, bio, userId, Date.now())
  : db.prepare("DELETE FROM artist_bios WHERE artist = ?").bind(artist));

async function adminList(env) {
  const { artists } = await library(env);
  const [claims, owners, bios] = await env.DB.batch([
    env.DB.prepare(`SELECT c.id, c.artist, c.note, c.created, u.username, u.created AS joined FROM artist_claims c JOIN users u ON u.id = c.user_id
      WHERE c.status = 'pending' ORDER BY c.created LIMIT 200`),
    env.DB.prepare("SELECT o.artist, o.since, u.username FROM artist_owners o JOIN users u ON u.id = o.user_id ORDER BY o.artist, o.since LIMIT 500"),
    env.DB.prepare("SELECT artist FROM artist_bios"),
  ]);
  return {
    claims: claims.results.filter((r) => artists.has(r.artist)).map((r) => ({ ...r, joined: String(r.joined).slice(0, 10) })),
    owners: owners.results.filter((r) => artists.has(r.artist)), bios: bios.results.map((r) => r.artist),
  };
}

/** Answers the addresses above; null when the path isn't one of them. */
export async function handleArtists({ request, env, path, method, json, fail, body, getUser, isAdmin, ip }) {
  if (!/^\/api\/(artists|admin\/artists)(\/|$)/.test(path)) return null;
  let parts;
  try { parts = path.split("/").slice(2).map(decodeURIComponent); } catch { return fail(400, "Bad artist"); }
  const user = await getUser();
  if (!user) return fail(401, "Sign in again");
  try { return parts[0] === "admin" ? await admin(parts.slice(2)) : await own(parts.slice(1)); } catch (e) {
    if (isMissing(e)) return fail(503, "Artist accounts aren't set up on this server yet");
    throw e;
  }

  async function own([artist, what, ...rest]) {
    const db = env.DB;
    if (artist === "mine" && what === undefined && method === "GET") return json(await mine(env, user));
    if (rest.length || !["claim", "stats", "bio"].includes(what)) return fail(404, "Not found");
    if (!(await library(env)).artists.has(artist)) return fail(404, "That artist isn't on Nocturne");

    if (what === "claim" && method === "DELETE") {
      await db.prepare("UPDATE artist_claims SET status = 'cancelled', decided = ? WHERE user_id = ? AND artist = ? AND status = 'pending'").bind(Date.now(), user.id, artist).run();
      return json(await mine(env, user));
    }
    if (what === "claim" && method === "PUT") {
      const note = clean((await body(request)).note, MAX_NOTE, true), now = Date.now();
      if (await owns(env, user, artist)) return fail(409, "This page is already yours");
      const last = await db.prepare("SELECT status, decided FROM artist_claims WHERE user_id = ? AND artist = ? AND status != 'cancelled' ORDER BY id DESC LIMIT 1").bind(user.id, artist).first();
      if (last?.status === "pending") return fail(409, "You've already asked for this page. It's waiting for an answer");
      if (["declined", "revoked"].includes(last?.status) && now - last.decided < WAIT_AFTER_NO)
        return fail(429, `You can ask for this page again on ${new Date(last.decided + WAIT_AFTER_NO).toISOString().slice(0, 10)}`);
      const tries = await db.prepare(`INSERT INTO attempts (key, count, first) VALUES (?1, 1, ?2)
        ON CONFLICT(key) DO UPDATE SET count = CASE WHEN ?2 - first > ${DAY} THEN 1 ELSE count + 1 END, first = CASE WHEN ?2 - first > ${DAY} THEN ?2 ELSE first END
        RETURNING count`).bind("claim:" + ip, now).first();
      let made = 0;
      // the limits are checked inside the statement, so requests at the same moment can't slip past them
      if (tries.count <= CLAIMS_PER_IP) made = (await db.prepare(`INSERT OR IGNORE INTO artist_claims (user_id, artist, note, created) SELECT ?1, ?2, ?3, ?4
        WHERE (SELECT COUNT(*) FROM artist_claims WHERE user_id = ?1 AND created > ?4 - ${DAY}) < ${CLAIMS_PER_DAY}`).bind(user.id, artist, note, now).run()).meta.changes;
      if (!made) return fail(429, "That's a lot of requests. Try again tomorrow");
      return json(await mine(env, user), 201);
    }

    // ---- owners and the admin
    if (!isAdmin(user) && !(await owns(env, user, artist))) return fail(403, "Only the artist's own account can do that");
    if (what === "stats" && method === "GET") return json(await cached(env, "artist:" + artist, STATS_TTL, () => artistStats(env, artist)));
    if (what === "bio" && (method === "PUT" || method === "DELETE")) {
      const b = method === "PUT" ? (await body(request)).bio : "";
      if (typeof b !== "string") return fail(400, "Bad bio");
      const bio = clean(b, MAX_BIO, true);
      await saveBio(db, artist, bio, user.id).run();
      return json({ bio: bio || null });
    }
    return fail(404, "Not found");
  }

  async function admin(p) {
    if (!isAdmin(user)) return fail(403, "Only the admin can do that");
    const db = env.DB, now = Date.now();
    if (!p.length && method === "GET") return json(await adminList(env));

    if (p.length === 2 && p[0] === "claims" && /^\d{1,12}$/.test(p[1]) && method === "PUT") {
      const { approve } = await body(request);
      if (typeof approve !== "boolean") return fail(400, "Say yes or no");
      const [r] = await db.batch([
        // only a request that is still waiting can be answered; cancelled in the meantime = nothing happens
        db.prepare("UPDATE artist_claims SET status = ?2, decided = ?3 WHERE id = ?1 AND status = 'pending'").bind(+p[1], approve ? "approved" : "declined", now),
        ...(approve ? [db.prepare(`INSERT OR IGNORE INTO artist_owners (artist, user_id, since)
          SELECT c.artist, c.user_id, ?2 FROM artist_claims c JOIN users u ON u.id = c.user_id WHERE c.id = ?1 AND c.status = 'approved' AND c.decided = ?2`).bind(+p[1], now)] : []),
      ]);
      if (!r.meta.changes) return fail(409, "This request was cancelled or already answered");
      return json(await adminList(env));
    }

    if (p.length === 3 && p[1] === "owners" && (method === "PUT" || method === "DELETE")) {
      const [artist, , username] = p;
      if (!(await library(env)).artists.has(artist)) return fail(404, "That artist isn't on Nocturne");
      const who = await db.prepare("SELECT id FROM users WHERE username = ?").bind(username).first();
      if (!who) return fail(404, "There's no account with that username");
      await db.batch(method === "PUT" ? [
        db.prepare("INSERT OR IGNORE INTO artist_owners (artist, user_id, since) VALUES (?, ?, ?)").bind(artist, who.id, now),
        db.prepare("UPDATE artist_claims SET status = 'approved', decided = ? WHERE artist = ? AND user_id = ? AND status = 'pending'").bind(now, artist, who.id),
      ] : [
        db.prepare("DELETE FROM artist_owners WHERE artist = ? AND user_id = ?").bind(artist, who.id),
        db.prepare("DELETE FROM artist_bios WHERE artist = ? AND user_id = ?").bind(artist, who.id),
        db.prepare("UPDATE artist_claims SET status = 'revoked', decided = ? WHERE artist = ? AND user_id = ? AND status = 'approved'").bind(now, artist, who.id),
      ]);
      return json(await adminList(env));
    }
    return fail(404, "Not found");
  }
}
