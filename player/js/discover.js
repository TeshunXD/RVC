// Home's suggestions and search matching, built the same way as the Android app's (Discovery.kt and Search.kt):
// only from what is really in the library and what you really did with it. Plain functions; app.js passes the data in,
// so they can be tested without a browser (player/tests/discover.test.mjs).

export const DAY = 86_400_000;

// ------------------------------------------------------------------ text matching
const MARKS = /\p{M}+/gu;
const NON_WORD = /[^\p{L}\p{N}]+/gu;
/** Lower case, no accents, no punctuation: "Déjà-Vu!" → "deja vu". */
export const norm = (s) => String(s ?? "").toLowerCase().normalize("NFD").replace(MARKS, "").replace(NON_WORD, " ").trim();
const words = (s) => norm(s).split(" ").filter(Boolean);

/** Edit distance with a swap of two letters counted as one; gives up (returns max + 1) once it's past `max`. */
export function distance(a, b, max) {
  if (Math.abs(a.length - b.length) > max) return max + 1;
  const d = Array.from({ length: a.length + 1 }, (_, i) => { const r = new Array(b.length + 1).fill(0); r[0] = i; return r; });
  for (let j = 0; j <= b.length; j++) d[0][j] = j;
  for (let i = 1; i <= a.length; i++) {
    let rowMin = Infinity;
    for (let j = 1; j <= b.length; j++) {
      const c = a[i - 1] === b[j - 1] ? 0 : 1;
      let v = Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + c);
      if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) v = Math.min(v, d[i - 2][j - 2] + 1);
      d[i][j] = v;
      if (v < rowMin) rowMin = v;
    }
    if (rowMin > max) return max + 1;
  }
  return d[a.length][b.length];
}

// short words must be typed right; longer ones forgive one typo, long ones two
const allowed = (w) => (w.length >= 8 ? 2 : w.length >= 4 ? 1 : 0);

function wordScore(q, w) {
  if (w === q) return 1;
  if (w.startsWith(q)) return 0.85;
  if (q.length >= 3 && w.includes(q)) return 0.5;
  const k = allowed(q);
  // a typo in a whole word, or in the start of a word you're still typing
  if (k > 0 && (distance(q, w, k) <= k || (w.length > q.length && distance(q, w.slice(0, q.length), k) <= k))) return 0.6;
  return 0;
}

/** How well the query fits a piece of text; every word typed has to fit some word. 0 = no match. */
export function score(query, text) {
  if (text == null || !String(text).trim()) return 0;
  const qs = words(query);
  if (!qs.length) return 0;
  const n = norm(text), nq = qs.join(" ");
  if (n === nq) return 3;
  if (n.startsWith(nq)) return 2.4;
  const ws = n.split(" ");
  let total = 0;
  for (const q of qs) {
    let best = 0;
    for (const w of ws) best = Math.max(best, wordScore(q, w));
    if (!best) return 0;
    total += best;
  }
  return 1 + total / qs.length;
}

/** A song stored on this device (imported into the browser, or on the phone) rather than streamed. */
export const isLocal = (t) => !!(t.imported || t.device);
/** The same recording from two places: same name and main artist once accents, case and punctuation go. */
export const recordingKey = (t) => norm(t.name || t.title) + "|" + norm(t.artist);

/**
 * Songs that match, best first, one per recording: a copy on this device beats the streamed one, then the one you play.
 * @returns {{t: object, s: number, also: object[]}[]}
 */
export function searchSongs(tracks, query, { plays, isLiked, recentIds = new Set(), lyricsFor = () => "" }) {
  if (!norm(query)) return [];
  const nq = norm(query), lyricsToo = query.trim().length > 3;
  const scored = [];
  for (const t of tracks) {
    let s = Math.max(score(query, t.title) * 1.3, score(query, t.artist), score(query, t.featuring), score(query, t.album) * 0.9,
      score(query, t.genre) * 0.6, score(query, `${t.title} ${t.artist}`));
    if (!s && lyricsToo) { const ly = lyricsFor(t); if (ly && norm(ly).includes(nq)) s = 1.2; }
    if (!s) continue;
    scored.push({ t, s: s + Math.min(plays(t.id), 30) / 60 + (recentIds.has(t.id) ? 0.3 : 0) + (isLiked(t.id) ? 0.3 : 0) });
  }
  const groups = new Map();
  for (const x of scored) {
    const k = recordingKey(x.t);
    if (!groups.has(k)) groups.set(k, []);
    groups.get(k).push(x);
  }
  const out = [];
  for (const g of groups.values()) {
    const best = g.reduce((a, b) => {
      const la = isLocal(a.t), lb = isLocal(b.t);
      if (la !== lb) return la ? a : b;
      return plays(b.t.id) > plays(a.t.id) ? b : a;
    });
    out.push({ t: best.t, s: Math.max(...g.map((x) => x.s)), also: g.filter((x) => x !== best).map((x) => x.t) });
  }
  return out.sort((a, b) => b.s - a.s);
}

// ------------------------------------------------------------------ suggestions
/** Artists who share songs or albums with this one: real links in the library, nothing guessed. */
export function similarArtistNames(tracks, artistsOf, name) {
  const score = new Map(), mine = new Set();
  for (const t of tracks) {
    const as = artistsOf(t);
    if (as.includes(name)) { mine.add(t.album); as.forEach((a) => a !== name && score.set(a, (score.get(a) || 0) + 2)); }
  }
  for (const t of tracks) if (mine.has(t.album)) artistsOf(t).forEach((a) => a !== name && score.set(a, (score.get(a) || 0) + 1));
  return [...score.entries()].sort((a, b) => b[1] - a[1]).map(([a]) => a);
}

/** Skipped a lot and rarely heard through: keep it out of suggestions. */
export function skipsMuch(signals, plays, id) {
  const s = signals?.[id];
  return !!s && (s.s || 0) >= 3 && (s.s || 0) > 2 * ((s.c || 0) + plays(id));
}

// the same pseudo-random number for the same day and song, so shelves change daily but not on every visit
function rnd(seed, key) {
  let h = 2166136261 ^ seed;
  for (let i = 0; i < key.length; i++) h = Math.imul(h ^ key.charCodeAt(i), 16777619);
  h = Math.imul(h ^ (h >>> 15), 2246822507); h = Math.imul(h ^ (h >>> 13), 3266489909);
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296;
}

/**
 * Home's shelves. Every shelf says why it's there; when there isn't enough real listening for one, it's left out.
 * @param {object} c tracks, byId (Map), artistsOf(t), plays(id), history [{id, at}], liked [{id, at}], favArtists,
 *   signals {id: {s: skips, c: heard through, r: replays}}, dismissed (Set of song ids and shelf keys), now (ms)
 */
export function buildHome(c) {
  const { tracks, byId, artistsOf, plays, now } = c;
  const out = { continueListening: [], heavy: null, because: [], forgotten: null, discover: null, albums: null, mix: null };
  if (!tracks.length) return out;
  const seed = c.seed ?? Math.floor(now / DAY);
  const dismissed = c.dismissed || new Set();
  const signals = c.signals || {};
  const favArtists = new Set(c.favArtists || []);
  const liked = new Map((c.liked || []).map((x) => [x.id, Date.parse(x.at) || 0]));
  const isLiked = (id) => liked.has(id);
  const hist = (c.history || []).map((h) => ({ id: h.id, at: typeof h.at === "number" ? h.at : Date.parse(h.at) || 0 }));
  const ok = (t) => !dismissed.has(t.id) && !skipsMuch(signals, plays, t.id);
  const affinity = (t) => {
    const s = signals[t.id];
    let a = Math.log(1 + plays(t.id)) * 2;
    if (isLiked(t.id)) a += 4;
    if (artistsOf(t).some((x) => favArtists.has(x))) a += 2;
    if (s) a += (s.c || 0) * 0.5 + (s.r || 0) * 1.5 - (s.s || 0) * 1.5;
    return a;
  };
  const last = new Map();
  for (const h of hist) if ((last.get(h.id) || 0) < h.at) last.set(h.id, h.at);
  const countSince = (since) => { const m = new Map(); for (const h of hist) if (h.at >= since) m.set(h.id, (m.get(h.id) || 0) + 1); return m; };
  const heard = new Set([...tracks.filter((t) => plays(t.id) > 0).map((t) => t.id), ...hist.map((h) => h.id)]);
  const albums = new Map();
  for (const t of tracks) { if (!albums.has(t.album)) albums.set(t.album, []); albums.get(t.album).push(t); }
  for (const list of albums.values()) list.sort((a, b) => (a.track ?? 999) - (b.track ?? 999) || a.title.localeCompare(b.title));
  const byScore = (a, b) => b.s - a.s;

  // Continue listening: albums (3+ songs) played in the last two weeks, two or more songs heard, not all of them
  const recentAlbums = [...new Set(hist.filter((h) => h.at >= now - 14 * DAY).map((h) => byId.get(h.id)?.album).filter((a) => a != null))];
  out.continueListening = recentAlbums.map((name) => {
    const list = albums.get(name) || [];
    if (list.length < 3 || dismissed.has("album:" + name)) return null;
    const n = list.filter((t) => heard.has(t.id)).length;
    const next = list.find((t) => !heard.has(t.id));
    return n >= 2 && next ? { album: name, next, heard: n, ids: list.map((t) => t.id) } : null;
  }).filter(Boolean).slice(0, 8);

  // Heavy rotation: played twice or more this month
  const heavy = [...countSince(now - 30 * DAY).entries()].filter(([, n]) => n >= 2).sort((a, b) => b[1] - a[1])
    .map(([id]) => byId.get(id)).filter((t) => t && ok(t)).slice(0, 16);
  if (heavy.length >= 3 && !dismissed.has("heavy"))
    out.heavy = { key: "heavy", title: "Your heavy rotation", reason: "Your most-played songs this month", ids: heavy.map((t) => t.id) };

  // Because you listened to …: your two most-played artists lately; songs near them you haven't played this week
  const artistCount = new Map();
  for (const h of hist) if (h.at >= now - 14 * DAY) { const t = byId.get(h.id); if (t) artistCount.set(t.artist, (artistCount.get(t.artist) || 0) + 1); }
  const seeds = [...artistCount.entries()].sort((a, b) => b[1] - a[1]).map(([a]) => a).slice(0, 2);
  const week = countSince(now - 7 * DAY);
  const shown = new Set(); // a song suggested on one shelf isn't suggested again on the next
  for (const a of seeds) {
    const near = new Set(similarArtistNames(tracks, artistsOf, a));
    const genres = new Set(tracks.filter((t) => t.artist === a && t.genre).map((t) => t.genre));
    const picks = tracks.filter((t) => ok(t) && !week.has(t.id) && t.artist !== a && !shown.has(t.id))
      .map((t) => ({ t, s: (artistsOf(t).some((x) => near.has(x)) ? 3 : 0) + (t.genre && genres.has(t.genre) ? 1.5 : 0) +
        (artistsOf(t).includes(a) ? 2 : 0) + affinity(t) * 0.3 }))
      .filter((x) => x.s >= 1.5).sort(byScore).map((x) => x.t).slice(0, 12);
    if (picks.length >= 3 && !dismissed.has("because:" + a)) {
      out.because.push({ key: "because:" + a, title: `Because you listened to ${a}`, reason: `Artists and sounds close to ${a}`, ids: picks.map((t) => t.id) });
      picks.forEach((t) => shown.add(t.id));
    }
  }

  // Forgotten favorites: liked over a month ago, or played 3+ times, and not played for a month. History keeps only the
  // latest plays, so a song missing from it is known to be unplayed for a month only when the history reaches back that far.
  const oldest = hist.length ? Math.min(...hist.map((h) => h.at)) : now;
  const reachesBack = oldest < now - 30 * DAY;
  const forgotten = tracks.filter((t) => ok(t) && ((liked.get(t.id) ?? now) < now - 30 * DAY || plays(t.id) >= 3))
    .filter((t) => (last.has(t.id) ? last.get(t.id) < now - 30 * DAY : reachesBack))
    .sort((a, b) => affinity(b) - affinity(a)).slice(0, 14);
  if (forgotten.length >= 3) {
    forgotten.forEach((t) => shown.add(t.id));
    if (!dismissed.has("forgotten"))
      out.forgotten = { key: "forgotten", title: "Forgotten favorites", reason: "Songs you love that you haven't played in a month", ids: forgotten.map((t) => t.id) };
  }

  // Discover something new: never played or liked, nearest to your taste first
  const genreCount = new Map();
  for (const t of tracks) if ((plays(t.id) > 0 || isLiked(t.id)) && t.genre) genreCount.set(t.genre, (genreCount.get(t.genre) || 0) + 1);
  const topGenres = new Set([...genreCount.entries()].sort((a, b) => b[1] - a[1]).map(([g]) => g).slice(0, 3));
  const loved = new Set([...favArtists, ...tracks.filter((t) => plays(t.id) >= 2 || isLiked(t.id)).map((t) => t.artist)]);
  const personal = topGenres.size > 0 || loved.size > 0;
  const discover = tracks.filter((t) => ok(t) && plays(t.id) === 0 && !heard.has(t.id) && !isLiked(t.id) && !shown.has(t.id))
    .map((t) => ({ t, s: (topGenres.has(t.genre) ? 2 : 0) + (artistsOf(t).some((a) => loved.has(a)) ? 1.5 : 0) + rnd(seed, t.id) }))
    .sort(byScore).map((x) => x.t).slice(0, 16);
  if (discover.length && !dismissed.has("discover"))
    out.discover = { key: "discover", title: "Discover something new",
      reason: personal ? "Songs you haven't played yet, closest to what you like" : "Songs you haven't played yet", ids: discover.map((t) => t.id) };

  // Albums you might love: nothing on them played or liked yet, by artists or in genres you play. An album whose every
  // song is already on a song shelf above (a single in Discover, say) would only repeat it, so it's left out.
  const onShelves = new Set([...shown, ...(dismissed.has("discover") ? [] : discover.map((t) => t.id))]);
  const toLove = !personal ? [] : [...albums.entries()]
    .filter(([name, list]) => !list.some((t) => plays(t.id) > 0 || heard.has(t.id) || isLiked(t.id)) && !dismissed.has("album:" + name) &&
      !list.every((t) => onShelves.has(t.id)))
    .map(([name, list]) => ({ name, s: (loved.has(list[0].artist) ? 2 : 0) + (list.some((t) => topGenres.has(t.genre)) ? 1 : 0) }))
    .filter((x) => x.s > 0).sort(byScore).map((x) => x.name).slice(0, 12);
  if (toLove.length && !dismissed.has("albums"))
    out.albums = { key: "albums", title: "Albums you might love", reason: "From artists and genres you play", names: toLove };

  // Your mix: weighted by how you react to each song; songs you haven't heard get a small chance so it isn't a loop
  if (hist.length || liked.size) {
    const mix = tracks.filter(ok).map((t) => ({ t, s: (Math.max(0, affinity(t)) + 0.6) * (0.5 + rnd(seed, "mix:" + t.id)) }))
      .sort(byScore).map((x) => x.t).slice(0, 40);
    if (mix.length >= 5) out.mix = { key: "mix", title: "Your mix", reason: "Built from your plays, likes and skips", ids: mix.map((t) => t.id) };
  }
  return out;
}

/** What leaving a song says about it: "skip" (left early, going forward), "complete" (played through) or nothing. */
export function leaving({ auto, crossfade, counted, heardSec, durationSec }) {
  if (auto || crossfade) return "complete";
  if (!counted && durationSec > 0 && heardSec < Math.min(30, durationSec / 2)) return "skip";
  return null;
}
