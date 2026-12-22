// What other people can see, and your own numbers: public play counts, likes and monthly listeners,
// profiles, follows and listening stats (server side: worker/social.js). The pages are in people.js.
import { api, currentUser, signedIn, serverUrl, onChange } from "./account.js";

const STATS_KEY = "nocturne.stats", PLAYS_KEY = "nocturne.plays";
const read = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) || d; } catch { return d; } };
const write = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch { /* storage full */ } };

const listeners = new Set();
export const onUpdate = (fn) => listeners.add(fn);
const changed = (what) => listeners.forEach((fn) => fn(what));

// ------------------------------------------------------------------ public numbers
// null until the first answer; the last one is kept for offline starts
let stats = read(STATS_KEY, null), statsAt = 0;

export const ready = () => !!stats;
/** {plays, likes} for a Nocturne song; null when unknown (offline, or your own file). */
export const song = (t) => (!stats || !t || t.imported || t.device ? null : stats.tracks[t.id] || { plays: 0, likes: 0 });
/** {listeners, plays, followers, verified?, owners?, bio?} for an artist; null when unknown. */
export const artist = (name) => stats?.artists[name] || null;
/** Most played by everyone in the last 28 days: [{id, plays}]. */
export const chart = () => stats?.chart || [];
export const chartDays = () => stats?.days || 28;
/** Totals for some songs; null when none of them is a Nocturne song. */
export function total(tracks) {
  const known = tracks.map(song).filter(Boolean);
  return known.length ? known.reduce((s, x) => ({ plays: s.plays + x.plays, likes: s.likes + x.likes }), { plays: 0, likes: 0 }) : null;
}

export async function refreshStats(maxAge = 0) {
  if (Date.now() - statsAt < maxAge) return;
  statsAt = Date.now();
  try {
    const s = await api("stats", { auth: false });
    if (!s.tracks || !s.artists) return;
    const same = stats && JSON.stringify([s.tracks, s.artists, s.chart]) === JSON.stringify([stats.tracks, stats.artists, stats.chart]);
    stats = s;
    write(STATS_KEY, s);
    if (!same) changed("stats");
  } catch { /* offline: the last numbers stay */ }
}

// ------------------------------------------------------------------ counting your plays
// Plays wait here, per account, until the server has them: {username: [{track, at, ms}]}.
// The server recognises a play by account + song + moment, so sending one again never counts twice.
let queue = read(PLAYS_KEY, {}), timer = null, sending = null;

/** A song has played long enough to count (or a counted one was left after `ms` of listening). */
export function notePlay(track, at, ms) {
  const u = currentUser()?.username;
  if (!u) return;
  const list = queue[u] || (queue[u] = []);
  const old = list.find((e) => e.at === at && e.track === track);
  if (old) old.ms = Math.max(old.ms, Math.round(ms));
  else list.push({ track, at, ms: Math.round(ms) });
  if (list.length > 5000) list.splice(0, list.length - 5000);
  write(PLAYS_KEY, queue);
  clearTimeout(timer);
  timer = setTimeout(sendPlays, 2500);
}

export function sendPlays({ keepalive = false } = {}) {
  const u = currentUser()?.username;
  if (!u || !queue[u]?.length) return Promise.resolve();
  if (sending && !keepalive) return sending;
  const batch = queue[u].slice(0, 200).map((e) => ({ ...e }));
  const run = (async () => {
    try { await api("plays", { method: "POST", body: { events: batch }, keepalive }); }
    catch (e) { if (e.status !== 400) return; } // offline, busy or over today's limit: try again later
    const sent = new Map(batch.map((e) => [e.at + e.track, e.ms]));
    queue[u] = (queue[u] || []).filter((e) => !(sent.get(e.at + e.track) >= e.ms));
    if (!queue[u].length) delete queue[u];
    write(PLAYS_KEY, queue);
    drop("me/");
    if (queue[u]) { clearTimeout(timer); timer = setTimeout(sendPlays, 1000); }
    // the shared numbers are worked out once a minute
    setTimeout(() => refreshStats(), 62000);
  })().finally(() => { if (sending === run) sending = null; });
  if (!keepalive) sending = run;
  return run;
}
/** Clear history: forget what's waiting here and what the server knows about your listening. */
export async function forgetPlays() {
  const u = currentUser()?.username;
  if (!u) return;
  delete queue[u];
  write(PLAYS_KEY, queue);
  await api("plays", { method: "DELETE" });
  drop("me/");
}

window.addEventListener("online", () => sendPlays());
window.addEventListener("pagehide", () => sendPlays({ keepalive: true }));
setInterval(() => { if (!document.hidden) refreshStats(110000); sendPlays(); }, 60000);
document.addEventListener("visibilitychange", () => { if (!document.hidden) refreshStats(60000); });

// ------------------------------------------------------------------ pages that load from the server
const cache = new Map(); // path → {data, error, at, busy}
/** What's known about `path` now; loads it when it's missing or older than `ttl`, then tells the page. */
export function load(path, ttl = 60000) {
  let c = cache.get(path);
  if (!c) cache.set(path, (c = { data: null, error: null, at: 0, busy: false }));
  if (!c.busy && Date.now() - c.at > ttl) {
    c.busy = true;
    api(path).then((d) => { c.data = d; c.error = null; }, (e) => { c.error = e; if ([401, 403, 404].includes(e.status)) c.data = null; })
      .finally(() => { c.busy = false; c.at = Date.now(); if (cache.get(path) === c) changed("page"); });
  }
  return c;
}
export const peek = (path) => cache.get(path)?.data || null;
export function drop(prefix = "") { for (const k of [...cache.keys()]) if (k.startsWith(prefix)) cache.delete(k); }
/** Change something on the server, then forget the pages that showed it and get the new public numbers. */
export async function send(path, opts, stale = []) {
  await api(path, opts);
  stale.forEach(drop);
  await refreshStats();
  changed("page");
}
let who = currentUser()?.username;
onChange((u) => { if (u?.username === who) return; who = u?.username; drop(); me = null; });

// ------------------------------------------------------------------ your profile
let me = null;
/** Your profile and switches once loaded: {username, name, bio, picture, public, showActivity, showLikes, playlists, following, followers}. */
export const mine = () => me;
export async function loadMine() {
  if (!signedIn()) { me = null; return null; }
  try { me = await api("profile"); changed("me"); } catch { /* offline, or a server without profiles */ }
  return me;
}
const refreshed = (p) => { if (p) me = p; drop("u/"); drop("people"); changed("me"); return me; };
export const saveProfile = async (p) => refreshed(await api("profile", { method: "PUT", body: p }));
export async function setPicture(image) {
  const r = await api("profile/picture", image ? { method: "PUT", body: { image }, timeout: 30000 } : { method: "DELETE" });
  return refreshed(me && { ...me, picture: r.picture || null });
}
export async function setPlaylistPublic(id, on) {
  await api("profile/playlists/" + encodeURIComponent(id), { method: on ? "PUT" : "DELETE" });
  return refreshed(me && { ...me, playlists: on ? [...new Set([...me.playlists, id])] : me.playlists.filter((x) => x !== id) });
}
export async function follow(username, on) {
  await api("follow/" + username, { method: on ? "PUT" : "DELETE" });
  drop("u/" + username.toLowerCase());
  await loadMine();
}
export const resetProfile = (username) => api(`u/${username}/profile`, { method: "DELETE" }).then(() => refreshed(null));
export const pictureUrl = (p) => serverUrl(p?.picture);
/** Minutes ahead of UTC, for "which day was that". */
export const tz = () => -new Date().getTimezoneOffset();
