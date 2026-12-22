import { icon } from "./icons.js";
import { cover, mosaic, averageColor } from "./covers.js";
import { Engine, EQ_BANDS, EQ_PRESETS } from "./audio.js";
import { NativeEngine } from "./native-audio.js";
import * as store from "./store.js";
import * as account from "./account.js";
import { readTags } from "./tags.js";
import * as disc from "./discover.js";
import * as discord from "./discord.js";
import * as social from "./social.js";
import * as people from "./people.js";
import * as artistPages from "./artists.js";

// Working name — change it here (and in index.html <title>).
const APP_NAME = "Nocturne";

/* ------------------------------------------------------------------ utils */
const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => [...r.querySelectorAll(s)];
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const enc = encodeURIComponent;
const fmt = (s) => {
  if (!isFinite(s) || s < 0) s = 0;
  const m = Math.floor(s / 60), x = Math.floor(s % 60);
  if (m >= 60) return `${Math.floor(m / 60)}:${String(m % 60).padStart(2, "0")}:${String(x).padStart(2, "0")}`;
  return `${m}:${String(x).padStart(2, "0")}`;
};
const fmtLong = (s) => {
  s = Math.round(s);
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), x = s % 60;
  if (h) return `${h} hr ${m} min`;
  return `${m} min ${x} sec`;
};
const plural = (n, w) => `${n} ${w}${n === 1 ? "" : "s"}`;
const uid = () => Math.random().toString(36).slice(2, 10);
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
function ago(iso) {
  if (!iso) return "";
  const d = new Date(iso), diff = (Date.now() - d) / 1000;
  if (diff < 60) return "just now";
  if (diff < 3600) return `${Math.floor(diff / 60)} min ago`;
  if (diff < 86400) return plural(Math.floor(diff / 3600), "hour") + " ago";
  if (diff < 86400 * 30) return plural(Math.floor(diff / 86400), "day") + " ago";
  return d.toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
}
function shuffled(arr) {
  const a = arr.slice();
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [a[i], a[j]] = [a[j], a[i]];
  }
  return a;
}
function hexHue(hex) {
  const n = parseInt(hex.slice(1), 16);
  const r = (n >> 16) / 255, g = ((n >> 8) & 255) / 255, b = (n & 255) / 255;
  const mx = Math.max(r, g, b), mn = Math.min(r, g, b), d = mx - mn;
  if (!d) return 0;
  let h = mx === r ? ((g - b) / d) % 6 : mx === g ? (b - r) / d + 2 : (r - g) / d + 4;
  return Math.round((h * 60 + 360) % 360);
}
const EQBARS = '<span class="eqbars"><i></i><i></i><i></i><i></i></span>';

/* ------------------------------------------------------------------ state */
const S = store.load();
let lastSynced = "";
const save = () => {
  store.save(S);
  if (!account.signedIn()) return;
  const snap = JSON.stringify(account.pick(S));
  if (snap === lastSynced) return; // e.g. only the playback position moved
  lastSynced = snap;
  account.queuePush(() => account.pick(S));
};
// the admin's lyric fixes and removed songs, shared by everyone (cached for offline starts)
let catalog = account.cachedCatalog();
let hiddenTracks = [];
const isAdmin = () => account.isAdmin();
// In the Android app the phone's own media player plays the music (less battery, keeps going
// with the screen off); in a browser it's Web Audio.
const engine = window.NocturneAndroid?.audioCaps ? new NativeEngine(window.NocturneAndroid) : new Engine();
let tracks = [];
const byId = new Map();
const mosaics = new Map();
let USER = "You";

const Q = {
  ctxKey: null,     // context the queue plays from
  ids: [],          // context track ids, original order
  order: [],        // indices into ids (shuffled or not)
  pos: -1,          // index into order
  userQueue: [],    // "Next in queue" (play next / add to queue)
  current: null,    // track id
  fromUser: false,
  shuffle: false,
  repeat: "off",    // off | all | one
};

const ui = {
  rightMode: "now", // now | queue
  fullMode: "lyrics", // lyrics | queue | none
  fullOpen: false,
  selected: new Set(),
  lastSel: null,
  userScrolledLyrics: 0,
  sleepAt: null,
  sleepEndOfTrack: false,
  countedPlay: false,
};

/* ------------------------------------------------------------------ library */
function artistsOf(t) {
  const a = [t.artist];
  if (t.featuring) a.push(...t.featuring.split(/\s*(?:,|&| x )\s*/i).filter(Boolean));
  return a;
}
function allArtists() {
  const set = new Map();
  for (const t of tracks) artistsOf(t).forEach((a, i) => {
    if (!set.has(a)) set.set(a, { name: a, main: 0, feat: 0 });
    set.get(a)[i === 0 ? "main" : "feat"]++;
  });
  return [...set.values()];
}
function allAlbums() {
  const m = new Map();
  for (const t of tracks) if (!m.has(t.album)) m.set(t.album, t);
  return [...m.entries()].map(([name, t]) => ({ name, single: t.single, artist: t.artist, imported: t.imported }));
}

function albumArt(name) {
  const t = tracks.find((x) => x.album === name);
  if (t?.pic) return t.pic;
  const p = albumPics[name];
  if (p) { const rgb = p.rgb || [80, 80, 80]; return { url: p.image, rgb, color: `rgb(${rgb.join(",")})` }; }
  const title = t?.single ? t.name : name;
  return cover("album:" + name, { title, subtitle: t?.artist });
}
const songCover = (c) => { const rgb = c.rgb || [80, 80, 80]; return { url: c.image, rgb, color: `rgb(${rgb.join(",")})` }; };
const trackArt = (t) => (t.pic ? t.pic : t.cover ? songCover(t.cover) : albumArt(t.album));
let artistPics = {}, albumPics = {};
// your own edits win over the .lrc that ships next to the song
const lyricsFor = (t) => (t ? catalog.lyrics?.[t.id] ?? t.lyrics ?? "" : "");
const artistArt = (name) => {
  const p = artistPics[name];
  if (!p) return cover("artist:" + name, {});
  const rgb = p.rgb || [80, 80, 80];
  return { url: p.image, rgb, color: `rgb(${rgb.join(",")})` };
};
const avatarInner = () => social.pictureUrl(social.mine()) ? `<img src="${esc(social.pictureUrl(social.mine()))}" alt="">` : artistPics[USER] ? `<img src="${artistPics[USER].image}" alt="">` : `<span>${esc(USER[0]?.toUpperCase() || "Y")}</span>`;
const likedArt = () => cover("liked", { kind: "liked", hue: hexHue(S.settings.accent) });
const MIXES = {
  onrepeat: { name: "On Repeat", desc: "The songs you can't stop playing." },
  lossless: { name: "Lossless Picks", desc: "Every track here plays in lossless FLAC." },
  fresh: { name: "Fresh Uploads", desc: "Newest additions to your library." },
  deep: { name: "Long Listens", desc: "Your longest tracks, back to back." },
};
const mixArt = (id) => cover("mix:" + id, { title: MIXES[id].name, subtitle: "Made for " + USER });

function playlistArt(p) {
  if (p.image) return { url: p.image, color: p.color || "rgb(80,80,80)" };
  const ids = p.trackIds.filter((id) => byId.has(id));
  const urls = [...new Set(ids.map((id) => trackArt(byId.get(id)).url))];
  if (urls.length >= 4) {
    const key = urls.slice(0, 4).join("|");
    const m = mosaics.get(p.id);
    if (m && m.key === key) return { url: m.url, color: trackArt(byId.get(ids[0])).color };
    mosaic(p.id, urls.slice(0, 4)).then((url) => {
      mosaics.set(p.id, { key, url });
      renderSidebar();
      if (route().name === "playlist" && route().arg === p.id) renderView(false);
    });
  }
  if (urls.length) return { url: urls[0], color: trackArt(byId.get(ids[0])).color };
  return cover("playlist:" + p.id, { title: p.name, subtitle: "Playlist" });
}

const likedSet = () => new Set(S.liked.map((x) => x.id));
const isLiked = (id) => S.liked.some((x) => x.id === id);
const plays = (id) => S.plays[id] || 0;

/** Everything about a playable collection, from its key. */
function coll(key) {
  if (!key) return null;
  const i = key.indexOf(":");
  const type = i < 0 ? key : key.slice(0, i);
  const arg = i < 0 ? "" : key.slice(i + 1);
  if (type === "album") {
    const list = tracks.filter((t) => t.album === arg);
    if (!list.length) return null;
    const f = list[0];
    return { key, type, name: arg, kind: f.single ? "Single" : "Album", ids: list.map((t) => t.id), art: albumArt(arg),
      owner: f.artist, href: `#/album/${enc(arg)}`, sub: `${f.single ? "Single" : "Album"} • ${f.artist}` };
  }
  if (type === "artist") {
    // most played by everyone first, then by you
    const list = tracks.filter((t) => artistsOf(t).includes(arg)).sort((a, b) => (social.song(b)?.plays || 0) - (social.song(a)?.plays || 0) || plays(b.id) - plays(a.id));
    if (!list.length) return null;
    return { key, type, name: arg, kind: "Artist", ids: list.map((t) => t.id), art: artistArt(arg), href: `#/artist/${enc(arg)}`, sub: "Artist" };
  }
  if (type === "playlist") {
    const p = S.playlists.find((x) => x.id === arg);
    if (!p) return null;
    return { key, type, name: p.name, kind: "Playlist", ids: p.trackIds.filter((id) => byId.has(id)), art: playlistArt(p),
      owner: USER, href: `#/playlist/${p.id}`, sub: `Playlist • ${USER}`, playlist: p };
  }
  if (type === "liked") {
    const ids = S.liked.slice().sort((a, b) => b.at.localeCompare(a.at)).map((x) => x.id).filter((id) => byId.has(id));
    return { key, type, name: "Liked Songs", kind: "Playlist", ids, art: likedArt(), owner: USER, href: "#/liked",
      sub: `Playlist • ${plural(ids.length, "song")}`, addedMap: Object.fromEntries(S.liked.map((x) => [x.id, x.at])) };
  }
  if (type === "mix") {
    const m = MIXES[arg];
    if (!m) return null;
    let list = tracks.slice();
    if (arg === "onrepeat") list.sort((a, b) => plays(b.id) - plays(a.id) || a.title.localeCompare(b.title));
    if (arg === "lossless") list = list.filter((t) => t.lossless);
    if (arg === "fresh") list.sort((a, b) => (b.added || "").localeCompare(a.added || ""));
    if (arg === "deep") list.sort((a, b) => b.duration - a.duration);
    return { key, type, name: m.name, kind: "Mix", ids: list.map((t) => t.id), art: mixArt(arg), owner: APP_NAME,
      href: `#/mix/${arg}`, sub: m.desc, desc: m.desc };
  }
  if (type === "radio") {
    return { key, type, name: stationName(arg), kind: "Station", ids: stationIds(arg), owner: APP_NAME, href: "#/radio",
      art: arg.startsWith("track:") && byId.get(arg.slice(6)) ? trackArt(byId.get(arg.slice(6))) : arg.startsWith("album:") ? albumArt(arg.slice(6)) : arg.startsWith("artist:") ? artistArt(arg.slice(7)) : cover("radio", { title: "Your Station", subtitle: "Radio" }),
      sub: "Station", desc: "An endless mix from your library." };
  }
  if (type === "search") {
    return { key, type, name: `Search: ${arg}`, kind: "Search", ids: searchTracks(arg).map((t) => t.id), art: cover("search", { title: arg }), href: `#/search/${enc(arg)}` };
  }
  if (type === "genre") {
    const list = tracks.filter((t) => t.genre === arg);
    if (!list.length) return null;
    return { key, type, name: arg, kind: "Genre", ids: list.map((t) => t.id), art: cover("genre:" + arg, { title: arg, subtitle: "Genre" }),
      href: `#/genre/${enc(arg)}`, sub: `Genre • ${plural(list.length, "song")}`, owner: APP_NAME };
  }
  if (type === "history") {
    const ids = [...new Set((S.history || []).map((h) => h.id))].filter((id) => byId.has(id));
    return { key, type, name: "Recently played songs", kind: "History", ids, art: cover("history", { title: "Recently played", subtitle: USER }),
      href: "#/history", sub: plural(ids.length, "song"), owner: USER };
  }
  if (type === "library") {
    return { key, type, name: "All songs", kind: "Library", ids: tracks.map((t) => t.id), art: cover("library", { title: "All songs" }), href: "#/songs", owner: USER };
  }
  if (["chart", "top", "recap", "people"].includes(type)) return people.coll(type, arg);
  if (type === "rec") {
    const r = recShelf(arg);
    if (!r) return null;
    return { key, type, name: r.title, kind: "Mix", ids: r.ids, art: cover("rec:" + arg, { title: r.title, subtitle: "Made for " + USER }),
      owner: APP_NAME, href: `#/rec/${enc(arg)}`, sub: r.reason, desc: r.reason };
  }
  return null;
}

/* ------------------------------------------------------------------ suggestions (same rules as the Android app) */
let recsVer = 0; // bumped when skips or "Not interested" change
let recsCache = { sig: "", val: null };
/** Home's suggestion shelves, worked out from the library and your listening; kept until either changes. */
function homeRecs() {
  const day = Math.floor(Date.now() / disc.DAY);
  const sig = [recsVer, day, tracks.length, tracks[tracks.length - 1]?.id, S.history.length, S.history[0]?.at, S.liked.length,
    S.liked[S.liked.length - 1]?.id, S.favArtists.join("|"), S.dismissed.length].join("§");
  if (recsCache.sig !== sig) {
    recsCache = { sig, val: disc.buildHome({ tracks, byId, artistsOf, plays, history: S.history, liked: S.liked, favArtists: S.favArtists,
      signals: S.signals, dismissed: new Set(S.dismissed), now: Date.now() }) };
  }
  return recsCache.val;
}
/** One song shelf of Home by its key: mix, heavy, discover, forgotten or because:<artist>. */
function recShelf(key) {
  const h = homeRecs();
  if (key.startsWith("because:")) return h.because.find((b) => b.key === key) || null;
  return { mix: h.mix, heavy: h.heavy, discover: h.discover, forgotten: h.forgotten }[key] || null;
}
/** "Not interested": a song or a whole shelf stops being suggested (Settings brings them back). */
function dismiss(keys) {
  const add = [].concat(keys).filter((k) => !S.dismissed.includes(k));
  S.dismissed = [...S.dismissed, ...add].slice(-500);
  recsVer++;
  save();
}
/** Hide a whole Home shelf, e.g. "discover" or "because:<artist>". */
function hideShelf(key, title) {
  dismiss(key);
  if (location.hash === `#/rec/${enc(key)}`) go("#/");
  refreshAll();
  toast(`Hidden: ${title}. Bring it back in Settings`);
}
function clearHistory() {
  S.plays = {}; S.recents = []; S.history = []; S.signals = {}; recsVer++;
  save(); refreshAll(); toast("History cleared");
  social.forgetPlays().catch(() => toast("Cleared here. Your stats couldn't be cleared: check your connection and try again"));
}
/** How a song was left, kept on this device for suggestions: "skip", "complete" or "replay". */
function signal(id, kind) {
  if (!id || !kind) return;
  const s = S.signals[id] || (S.signals[id] = { s: 0, c: 0, r: 0 });
  if (kind === "skip") { s.s++; s.at = Date.now(); } else if (kind === "complete") s.c++; else if (kind === "replay") s.r++;
  recsVer++;
  save();
}
/** Leaving the playing song for another one (by the user or by itself): note whether it was skipped or heard through. */
function leavingCurrent(opts = {}) {
  if (!Q.current) return;
  signal(Q.current, disc.leaving({ ...opts, counted: ui.countedPlay, heardSec: engine.currentTime || 0,
    durationSec: engine.duration || byId.get(Q.current)?.duration || 0 }));
}
// How long the playing song has really been heard. Jumping ahead doesn't count, so a play is 30 s of listening.
let meter = { id: null, heard: 0, pos: 0, wall: 0, at: 0, sent: 0 };
/** Another play begins (a new song, or the same one again): send how long the last one was heard. */
function newPlay() {
  if (meter.at && meter.heard > meter.sent + 5) social.notePlay(meter.id, meter.at, meter.heard * 1000);
  meter = { id: null, heard: 0, pos: 0, wall: 0, at: 0, sent: 0 };
  ui.countedPlay = false;
}
function listen() {
  const pos = engine.currentTime, wall = Date.now();
  if (meter.id !== Q.current) Object.assign(meter, { id: Q.current, heard: 0, at: 0, sent: 0 });
  else {
    const d = pos - meter.pos;
    if (d > 0 && d <= ((wall - meter.wall) / 1000) * (engine.speed || 1) * 1.25 + 0.5) meter.heard += d;
  }
  meter.pos = pos; meter.wall = wall;
}
// closing the page: the listening time so far goes along with the plays still waiting (social.js sends them)
window.addEventListener("pagehide", () => { if (meter.at && meter.heard > meter.sent + 5) { meter.sent = meter.heard; social.notePlay(meter.id, meter.at, meter.heard * 1000); social.sendPlays({ keepalive: true }); } });
const avoidInMixes = (id) => S.dismissed.includes(id) || disc.skipsMuch(S.signals, plays, id);

/* ------------------------------------------------------------------ search */
/** Songs matching `q`, best first, one per recording (forgives typos and accents; see discover.js). */
function searchHits(q) {
  const liked = likedSet(), since = Date.now() - 30 * disc.DAY;
  const recentIds = new Set((S.history || []).filter((h) => Date.parse(h.at) > since).map((h) => h.id));
  return disc.searchSongs(tracks, q, { plays, isLiked: (id) => liked.has(id), recentIds, lyricsFor });
}
function searchTracks(q) {
  return searchHits(q).map((x) => x.t);
}
/** Where a song in the results comes from, when it isn't the streamed Nocturne library. */
function sourceLabel(t) {
  return t.device ? "On this phone" : t.imported ? "Your files" : "Nocturne";
}

/* ------------------------------------------------------------------ queue */
const curTrack = () => byId.get(Q.current) || null;

function touchRecent(key) {
  if (!key || /^(search:|chart$|top:|recap:|people:)/.test(key)) return;
  S.recents = [{ key, at: new Date().toISOString() }, ...S.recents.filter((r) => r.key !== key)].slice(0, 30);
}

function playContext(key, startId = null, { shuffle = null } = {}) {
  const c = coll(key);
  if (!c || !c.ids.length) return toast("Nothing to play here yet");
  if (shuffle != null) Q.shuffle = shuffle;
  Q.ctxKey = key;
  Q.ids = c.ids.slice();
  const startIdx = startId ? Q.ids.indexOf(startId) : -1;
  const idx = Q.ids.map((_, i) => i);
  if (Q.shuffle) {
    const rest = shuffled(idx.filter((i) => i !== startIdx));
    Q.order = startIdx >= 0 ? [startIdx, ...rest] : rest;
    Q.pos = 0;
  } else {
    Q.order = idx;
    Q.pos = Math.max(0, startIdx);
  }
  touchRecent(key);
  startTrack(Q.ids[Q.order[Q.pos]], false);
}

function startTrack(id, fromUser, { crossfade = false, autoplay = true, startAt = 0 } = {}) {
  const t = byId.get(id);
  if (!t) return;
  Q.current = id;
  Q.fromUser = fromUser;
  newPlay();
  if (crossfade && S.settings.crossfade > 0) engine.crossfadeTo(t, S.settings.crossfade);
  else engine.load(t, { autoplay, startAt });
  saveSession();
}

/** Work out what plays next without changing anything. */
function peekNext() {
  if (Q.userQueue.length) return { id: Q.userQueue[0], user: true };
  if (!Q.order.length) return null;
  if (Q.pos + 1 < Q.order.length) return { id: Q.ids[Q.order[Q.pos + 1]], pos: Q.pos + 1 };
  if (Q.repeat === "all") return { id: Q.ids[Q.order[0]], pos: 0, wrap: true };
  return null;
}

function upcoming(limit = 50) {
  const out = [];
  for (let i = Q.pos + 1; i < Q.order.length && out.length < limit; i++) out.push(Q.ids[Q.order[i]]);
  if (Q.repeat === "all") for (let i = 0; i <= Q.pos && out.length < limit; i++) out.push(Q.ids[Q.order[i]]);
  return out;
}

function next({ auto = false, crossfade = false } = {}) {
  if (auto && Q.repeat === "one") {
    signal(Q.current, "replay");
    newPlay(); // hearing it again counts as another play
    engine.seek(0);
    engine.play();
    return;
  }
  leavingCurrent({ auto, crossfade });
  const n = peekNext();
  if (!n) {
    // end of context: stop on the first track, like a record ending
    if (Q.order.length) {
      Q.pos = 0;
      startTrack(Q.ids[Q.order[0]], false, { autoplay: false });
    }
    return;
  }
  if (n.user) Q.userQueue.shift();
  else {
    if (n.wrap && Q.shuffle) {
      Q.order = shuffled(Q.order);
    }
    Q.pos = n.pos;
  }
  startTrack(n.user ? n.id : Q.ids[Q.order[Q.pos]], !!n.user, { crossfade });
  renderRight();
}

function prev() {
  if (engine.currentTime > 3 || Q.pos <= 0 && !Q.fromUser) {
    engine.seek(0);
    if (engine.paused) engine.play();
    return;
  }
  if (!Q.fromUser) Q.pos = Math.max(0, Q.pos - 1);
  startTrack(Q.ids[Q.order[Q.pos]], false);
}

function setShuffle(on) {
  Q.shuffle = on;
  if (!Q.order.length) return refreshControls();
  const curIdx = Q.order[Q.pos];
  if (on) {
    Q.order = [curIdx, ...shuffled(Q.order.filter((i) => i !== curIdx))];
    Q.pos = 0;
  } else {
    Q.order = Q.ids.map((_, i) => i);
    Q.pos = Math.max(0, curIdx);
  }
  saveSession();
  refreshControls();
  renderRight();
  if (ui.fullOpen) renderFullSide();
}

function cycleRepeat() {
  Q.repeat = Q.repeat === "off" ? "all" : Q.repeat === "all" ? "one" : "off";
  saveSession();
  refreshControls();
  renderRight();
}

function playNext(ids) {
  Q.userQueue.unshift(...ids);
  if (!Q.current) return next();
  toast(ids.length > 1 ? `${ids.length} songs will play next` : "Will play next");
  renderRight();
}
function addToQueue(ids) {
  Q.userQueue.push(...ids);
  if (!Q.current) return next();
  toast(ids.length > 1 ? `Added ${ids.length} songs to queue` : "Added to queue");
  renderRight();
}

function saveSession() {
  S.session = {
    ctxKey: Q.ctxKey, ids: Q.ids, order: Q.order, pos: Q.pos, userQueue: Q.userQueue,
    current: Q.current, shuffle: Q.shuffle, repeat: Q.repeat, time: engine.currentTime,
  };
  save();
}

function restoreSession() {
  const s = S.session;
  if (!s || !byId.has(s.current)) return;
  Object.assign(Q, {
    ctxKey: s.ctxKey, ids: (s.ids || []).filter((id) => byId.has(id)), userQueue: (s.userQueue || []).filter((id) => byId.has(id)),
    shuffle: !!s.shuffle, repeat: s.repeat || "off", current: s.current,
  });
  Q.order = (s.order || []).filter((i) => i < Q.ids.length);
  if (Q.order.length !== Q.ids.length) Q.order = Q.ids.map((_, i) => i);
  Q.pos = clamp(s.pos ?? 0, 0, Math.max(0, Q.order.length - 1));
  // the phone kept playing while the page was gone and may have moved on to a later song
  const live = engine.liveId;
  if (live && live !== Q.current && byId.has(live)) {
    Q.current = live;
    const at = Q.order.findIndex((i) => Q.ids[i] === live);
    if (at >= 0) Q.pos = at;
    else if (Q.userQueue[0] === live) Q.userQueue.shift();
  }
  engine.load(byId.get(Q.current), { autoplay: false, startAt: s.time || 0 });
}

/* ------------------------------------------------------------------ actions */
function toggleLike(ids, force) {
  ids = [].concat(ids);
  const liked = likedSet();
  const like = force ?? !ids.every((id) => liked.has(id));
  const now = new Date().toISOString();
  if (like) for (const id of ids) { if (!liked.has(id)) S.liked.push({ id, at: now }); }
  else S.liked = S.liked.filter((x) => !ids.includes(x.id));
  save();
  toast(like ? "Added to Liked Songs" : "Removed from Liked Songs");
  refreshAll();
}

function createPlaylist(name, ids = []) {
  const n = S.playlists.length + 1;
  const p = { id: uid(), name: name || `My Playlist #${n}`, description: "", trackIds: ids.slice(), created: new Date().toISOString() };
  S.playlists.push(p);
  touchRecent("playlist:" + p.id);
  save();
  return p;
}

function addToPlaylist(pid, ids) {
  const p = S.playlists.find((x) => x.id === pid);
  if (!p) return;
  const fresh = ids.filter((id) => !p.trackIds.includes(id));
  if (!fresh.length) return toast(`Already in ${p.name}`);
  p.trackIds.push(...fresh);
  save();
  toast(`Added to ${p.name}`);
  refreshAll();
}

function removeFromPlaylist(pid, ids) {
  const p = S.playlists.find((x) => x.id === pid);
  if (!p) return;
  p.trackIds = p.trackIds.filter((id) => !ids.includes(id));
  save();
  toast(`Removed from ${p.name}`);
  refreshAll();
}

function deletePlaylist(pid) {
  const p = S.playlists.find((x) => x.id === pid);
  if (!p) return;
  S.playlists = S.playlists.filter((x) => x.id !== pid);
  S.recents = S.recents.filter((r) => r.key !== "playlist:" + pid);
  save();
  toast(`Deleted ${p.name}`);
  if (route().name === "playlist" && route().arg === pid) go("#/");
  refreshAll();
}

/* ------------------------------------------------------------------ routing */
function route() {
  const h = location.hash.replace(/^#\/?/, "");
  const [name = "", ...rest] = h.split("/");
  return { name: name || "home", arg: decodeURIComponent(rest.join("/")) };
}
function go(hash) {
  if (location.hash === hash) renderView();
  else location.hash = hash;
}
let navDepth = 0, navMax = 0;
window.addEventListener("hashchange", () => {
  const st = history.state;
  if (st && typeof st.d === "number") navDepth = st.d;
  else {
    navDepth++;
    navMax = navDepth;
    history.replaceState({ d: navDepth }, "");
  }
  ui.selected.clear();
  renderView();
  renderTop();
  renderSidebar();
});

/* ------------------------------------------------------------------ top bar */
function renderTop() {
  const r = route();
  const q = r.name === "search" ? r.arg : "";
  const el = $("#topbar");
  if (!el.dataset.built) {
    el.dataset.built = 1;
    el.innerHTML = `
      <button class="brand" data-act="home" title="Home"><img class="brand-mark" src="icon-512.png" alt=""><b>${APP_NAME}</b></button>
      <div class="nav-arrows">
        <button class="round" data-act="back" title="Go back">${icon("chevLeft")}</button>
        <button class="round" data-act="fwd" title="Go forward">${icon("chevRight")}</button>
      </div>
      <div class="top-center">
        <button class="round home-btn" data-act="home" title="Home"></button>
        <label class="searchbox">${icon("search")}<input id="q" placeholder="What do you want to play?" autocomplete="off" spellcheck="false"><span class="kbd" title="Browse">${icon("list")}</span></label>
      </div>
      <div class="top-right"></div>`;
    const input = $("#q", el);
    input.addEventListener("input", () => {
      const v = input.value;
      const hash = "#/search/" + enc(v);
      if (route().name === "search") { history.replaceState(history.state, "", hash); renderView(); }
      else location.hash = hash;
    });
    input.addEventListener("focus", () => { if (route().name !== "search") location.hash = "#/search/" + enc(input.value); });
    input.addEventListener("keydown", (e) => {
      if (e.key === "ArrowDown") { e.preventDefault(); searchFocusables()[0]?.focus(); }
      else if (e.key === "Enter") { rememberSearch(input.value); searchFocusables()[0]?.click(); }
      else if (e.key === "Escape") { input.value = ""; input.dispatchEvent(new Event("input")); input.blur(); }
    });
    $(".kbd", el).addEventListener("click", (e) => { e.preventDefault(); go("#/search/"); });
  }
  // sign-in state can change at any time: the admin's Import button and the avatar follow it
  const who = `${account.currentUser()?.username || ""}|${isAdmin()}|${USER}`;
  const right = $(".top-right", el);
  if (right.dataset.who !== who) {
    right.dataset.who = who;
    right.innerHTML = `${isAdmin() ? `<button class="pill-btn ghost" data-act="import">${icon("upload")} Import music</button>` : ""}
        <button class="round" data-act="settings" title="Sound &amp; playback">${icon("sliders")}</button>
        <button class="round" data-act="keys" title="Keyboard shortcuts">${icon("keyboard")}</button>
        <button class="avatar" data-act="account" title="${esc(account.currentUser()?.username || "Account")}">${avatarInner()}</button>`;
  }
  const home = $(".home-btn", el);
  home.classList.toggle("active", r.name === "home");
  home.innerHTML = icon(r.name === "home" ? "homeFill" : "home");
  const input = $("#q", el);
  if (r.name !== "search") { input.value = ""; if (document.activeElement === input) input.blur(); }
  else if (document.activeElement !== input) input.value = q;
  $('[data-act="back"]', el).disabled = navDepth <= 1;
  $('[data-act="fwd"]', el).disabled = navDepth >= navMax;
}

/* ------------------------------------------------------------------ sidebar */
function libraryItems() {
  const items = [];
  const recentAt = (k) => S.recents.find((r) => r.key === k)?.at || "";
  if (coll("liked").ids.length) items.push({ key: "liked", type: "playlist", pinned: true, ...coll("liked") });
  for (const p of S.playlists) items.push({ ...coll("playlist:" + p.id), at: recentAt("playlist:" + p.id) || p.created });
  // Albums, singles and artists only join the library once you've played or liked something from them.
  const liked = likedSet();
  const removed = S.libRemoved || {};
  const likedAt = new Map(S.liked.map((x) => [x.id, x.at]));
  const lastTouch = (c) => {
    const r = removed[c.key];
    if (r) return (recentAt(c.key) > r || c.ids.some((id) => (likedAt.get(id) || "") > r)) ? recentAt(c.key) || "0" : "";
    return recentAt(c.key) || (c.ids.some((id) => plays(id) || liked.has(id)) ? "0" : "");
  };
  for (const a of allAlbums()) {
    const c = coll("album:" + a.name);
    if (lastTouch(c)) items.push({ ...c, at: recentAt(c.key) || byId.get(c.ids[0])?.added || "" });
  }
  for (const a of allArtists()) {
    const c = coll("artist:" + a.name);
    if (lastTouch(c)) items.push({ ...c, at: recentAt(c.key) });
  }
  return items;
}

const isMobile = () => matchMedia("(max-width: 760px)").matches;

function renderSidebar() {
  $("#app").classList.toggle("side-collapsed", !!S.settings.sidebarCollapsed);
  if (!isMobile()) renderLibraryInto($("#sidebar"));
  const m = $("#view .m-library");
  if (m) renderLibraryInto(m, true);
}

function renderLibraryInto(el, page = false) {
  const st = S.settings;
  const filter = st.libraryFilter;
  const term = (ui.libTerm || "").toLowerCase();
  let items = libraryItems().filter((it) => {
    if (filter === "playlists" && it.type !== "playlist" && it.type !== "liked") return false;
    if (filter === "albums" && it.type !== "album") return false;
    if (filter === "artists" && it.type !== "artist") return false;
    if (term && !(it.name + " " + (it.sub || "")).toLowerCase().includes(term)) return false;
    return true;
  });
  const sort = st.librarySort;
  items.sort((a, b) => {
    if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
    if (sort === "alpha") return a.name.localeCompare(b.name);
    if (sort === "creator") return (a.owner || a.name).localeCompare(b.owner || b.name);
    return (b.at || "").localeCompare(a.at || "");
  });
  const r = route();
  const activeKey = r.name === "liked" ? "liked" : r.name === "playing" ? null : `${r.name}:${r.arg}`;
  const playingKey = Q.ctxKey;
  const chip = (id, label) => `<button class="chip ${filter === id ? "on" : ""}" data-act="lib-filter" data-v="${id}">${label}</button>`;
  const sortLabel = { recents: "Recents", alpha: "Alphabetical", creator: "Creator" }[sort];
  const scroll = $(".lib-list", el)?.scrollTop || 0;
  el.innerHTML = `
    ${page ? `<div class="lib-head m-lib-head">
      <div class="lib-title"><button class="avatar-sm" data-act="settings" title="Sound &amp; playback">${avatarInner()}</button><span>Your Library</span></div>
      <div class="actions" style="display:flex;gap:4px">
        <button class="icon-btn" data-act="lib-search" title="Search in Your Library">${icon("search")}</button>
        <button class="icon-btn" data-act="create-menu" title="Create">${icon("plus")}</button>
      </div>
    </div>` : `${navHtml()}<div class="lib-head">
      <button class="lib-title" data-act="collapse-side" title="${st.sidebarCollapsed ? "Expand" : "Collapse"} Your Library">${icon("library")}<span>Your Library</span></button>
      <div class="actions" style="display:flex;gap:4px">
        <button class="create-btn" data-act="create-menu">${icon("plus")} Create</button>
      </div>
    </div>`}
    ${page ? deviceCard() + mobileNavList() : ""}
    <div class="chips">
      ${filter !== "all" ? `<button class="chip x" data-act="lib-filter" data-v="all" title="Clear filter">${icon("close")}</button>` : ""}
      ${filter === "all" || filter === "playlists" ? chip("playlists", "Playlists") : ""}
      ${filter === "all" || filter === "albums" ? chip("albums", "Albums") : ""}
      ${filter === "all" || filter === "artists" ? chip("artists", "Artists") : ""}
    </div>
    <div class="lib-tools">
      <div class="lib-search ${ui.libSearchOpen ? "open" : ""}">
        <button class="icon-btn" data-act="lib-search" title="Search in Your Library">${icon("search")}</button>
        <input class="lib-q" placeholder="Search in Your Library" value="${esc(ui.libTerm || "")}">
      </div>
      <button class="sort-btn" data-act="lib-sort">${sortLabel} ${icon("list")}</button>
    </div>
    <div class="lib-list">
      ${items.map((it) => {
        const playing = playingKey === it.key;
        const sub = it.type === "artist" ? "Artist" : it.type === "album" ? `${it.kind} • ${esc(it.owner)}` : it.key === "liked" ? `${icon("pin")} Playlist • ${plural(it.ids.length, "song")}` : `Playlist • ${esc(USER)}`;
        return `<div class="lib-item ${it.type} ${activeKey === it.key ? "active" : ""} ${playing ? "playing" : ""}" data-href="${it.href}" data-ctx="${esc(it.key)}" ${it.type === "playlist" || it.key === "liked" ? 'data-drop="1"' : ""} title="${esc(it.name)}">
          <img src="${it.art.url}" alt="" loading="lazy">
          <div class="meta"><div class="name">${esc(it.name)}</div><div class="sub">${sub}</div></div>
          ${playing && !engine.paused ? `<span class="spk">${icon("volHigh")}</span>` : ""}
        </div>`;
      }).join("")}
      ${!term && !items.some((it) => it.type === "album" || it.type === "artist") && filter !== "playlists" ? `<div class="lib-empty"><b>Your music shows up here</b><p>Play or like a song and its album and artists will be saved here.</p><a class="pill-btn" href="#/">Start listening</a></div>` : ""}
      ${!S.playlists.length && filter !== "albums" && filter !== "artists" ? `<div class="lib-empty"><b>Create your first playlist</b><p>It's easy, we'll help you.</p><button class="pill-btn" data-act="new-playlist">Create playlist</button></div>` : ""}
    </div>`;
  $(".lib-list", el).scrollTop = scroll;
  const libq = $(".lib-q", el);
  libq.addEventListener("input", () => {
    ui.libTerm = libq.value;
    const pos = libq.selectionStart;
    renderLibraryInto(el, page);
    const n = $(".lib-q", el);
    n.focus();
    n.setSelectionRange(pos, pos);
  });
  if (ui.focusLibSearch && (page === isMobile())) { ui.focusLibSearch = false; libq.focus(); }
}

/* ------------------------------------------------------------------ main views */
function setPageColor(color) {
  $("#main").style.setProperty("--page-color", color || "rgb(83,83,83)");
}

function playBtn(key, size = "") {
  return `<button class="play-fab ${size}" data-act="play-ctx" data-ctx="${esc(key)}" aria-label="Play">${icon(isCtxPlaying(key) ? "pause" : "play")}</button>`;
}
const titleSize = (s) => { const n = [...String(s)].length; return n <= 12 ? "t-xl" : n <= 22 ? "t-l" : n <= 36 ? "t-m" : "t-s"; };
const isCtxPlaying = (key) => Q.ctxKey === key && !engine.paused;

function card(c, { round = false, sub } = {}) {
  return `<div class="card ${round ? "round-art" : ""} ${isCtxPlaying(c.key) ? "playing" : ""}" data-href="${c.href}" data-ctx="${esc(c.key)}">
    <div class="art"><img src="${c.art.url}" alt="" loading="lazy">${playBtn(c.key)}</div>
    <div class="t">${esc(c.name)}</div><div class="s">${sub ?? esc(c.sub || "")}</div></div>`;
}

function shelf(title, cards, more) {
  if (!cards.length) return "";
  return `<section class="shelf"><div class="shelf-head"><h2>${title}</h2>${more ? `<a class="more" href="${more}">Show all</a>` : ""}</div><div class="cards">${cards.join("")}</div></section>`;
}

function renderView(resetScroll = true) {
  const r = route();
  const v = $("#view");
  const sc = $("#main-scroll");
  const prevScroll = sc.scrollTop;
  ui.viewCtx = null;
  let html = "";
  if (r.name === "home") html = viewHome();
  else if (r.name === "search") html = viewSearch(r.arg);
  else if (r.name === "album") html = viewCollection("album:" + r.arg);
  else if (r.name === "artist") html = viewArtist(r.arg);
  else if (r.name === "playlist") html = viewCollection("playlist:" + r.arg);
  else if (r.name === "liked") html = viewCollection("liked");
  else if (r.name === "mix") html = viewCollection("mix:" + r.arg);
  else if (r.name === "rec") html = viewCollection("rec:" + r.arg);
  else if (r.name === "songs") html = viewCollection("library");
  else if (r.name === "library") { setPageColor("#121212"); html = `<div class="m-library"></div>`; }
  else if (r.name === "new") html = viewNew();
  else if (r.name === "radio") html = viewRadio();
  else if (r.name === "glass") html = viewGlass();
  else if (r.name === "discover") html = viewDiscover();
  else if (r.name === "albums") html = viewAlbums();
  else if (r.name === "artists") html = viewArtists();
  else if (r.name === "playlists") html = viewPlaylists();
  else if (r.name === "favorites") html = viewFavorites();
  else if (r.name === "recent") html = viewRecent();
  else if (r.name === "history") html = viewCollection("history");
  else if (r.name === "genre") html = viewCollection("genre:" + r.arg);
  else if (r.name === "chart") html = people.viewChart();
  else if (r.name === "stats") html = people.viewStats();
  else if (r.name === "recap") html = people.viewRecap(r.arg);
  else if (r.name === "u") html = people.viewUser(r.arg);
  else if (r.name === "artist-stats") html = artistPages.viewStats(r.arg);
  else if (r.name === "artist-requests") html = artistPages.viewRequests();
  else html = viewHome();
  v.innerHTML = html;
  // a new page eases in (opacity + transform only, so it runs on the GPU at the screen's refresh rate)
  if (resetScroll && location.hash !== ui.lastRouteKey && !matchMedia("(prefers-reduced-motion: reduce)").matches) {
    v.animate([{ opacity: 0, transform: "translateY(14px)" }, { opacity: 1, transform: "none" }], { duration: 340, easing: "cubic-bezier(.2,.8,.2,1)" });
  }
  ui.lastRouteKey = location.hash;
  const ml = $(".m-library", v);
  if (ml) renderLibraryInto(ml, true);
  sc.scrollTop = resetScroll ? 0 : prevScroll;
  bindViewEditable();
  bindMobileSearch();
  bindGlassPage();
  if (r.name === "search") searchFocusables().forEach((x) => x.tabIndex = 0);
  $$(".m-about.clamp", v).forEach((e) => { if (e.scrollHeight <= e.clientHeight + 2) { e.classList.remove("clamp"); e.removeAttribute("data-act"); } });
  onMainScroll();
  syncPlaying();
}

/* ------------------------------------------------------------------ navigation pages */
const NAV = [
  ["home", "#/", "home", "homeFill", "Home"],
  ["discover", "#/discover", "sparkle", "sparkle", "Discover"],
  ["search", "#/search/", "search", "searchBold", "Search"],
  ["playlists", "#/playlists", "note", "note", "Playlists"],
  ["albums", "#/albums", "disc", "disc", "Albums"],
  ["artists", "#/artists", "user", "user", "Artists"],
  ["favorites", "#/favorites", "heart", "heartFill", "Favorites"],
  ["recent", "#/recent", "clock", "clock", "Recently Played"],
  ["stats", "#/stats", "equalizer", "equalizer", "Your Stats"],
];

function navHtml() {
  const r = route().name;
  const on = (id) => r === id || (id === "favorites" && r === "liked") || (id === "recent" && r === "history") || (id === "stats" && r === "recap");
  return `<nav class="side-nav" aria-label="Main">${NAV.map(([id, href, ic, icOn, label]) =>
    `<a class="nav-item ${on(id) ? "on" : ""}" href="${href}" title="${label}" ${on(id) ? 'aria-current="page"' : ""}>${icon(on(id) ? icOn : ic)}<span>${label}</span></a>`).join("")}
    <button class="nav-item" data-act="settings" title="Settings">${icon("gear")}<span>Settings</span></button></nav>`;
}

/** The phone's Library page: the same places, as a list (Apple Music style). */
function mobileNavList() {
  const rows = NAV.filter(([id]) => !["home", "search"].includes(id));
  return `<div class="m-navlist">${rows.map(([, href, ic, , label]) => `<a class="m-nav-row" href="${href}">${icon(ic)}<span class="lbl">${label}</span>${icon("chevRight")}</a>`).join("")}
    <button class="m-nav-row" data-act="settings">${icon("gear")}<span class="lbl">Settings</span>${icon("chevRight")}</button></div>`;
}

const pageHead = (title, sub = "") => `<div class="page-head"><h1>${title}</h1>${sub ? `<p>${sub}</p>` : ""}</div>`;
const grid = (cards) => `<div class="cards wrap page-grid">${cards.join("")}</div>`;
const emptyState = (title, text, action = "") => `<div class="empty-state"><div class="es-icon">${icon("note")}</div><h3>${title}</h3><p>${text}</p>${action}</div>`;
const sortChips = (id, opts, cur) => `<div class="chips page-chips">${opts.map(([v, l]) => `<button class="chip ${cur === v ? "on" : ""}" data-act="page-sort" data-page="${id}" data-v="${v}">${l}</button>`).join("")}</div>`;

/** When each album was last added (its newest song), for "Recently added". */
function albumsByAdded() {
  const latest = new Map();
  for (const t of tracks) if (!latest.has(t.album) || (t.added || "") > latest.get(t.album)) latest.set(t.album, t.added || "");
  return [...latest.entries()].sort((a, b) => b[1].localeCompare(a[1])).map(([n]) => coll("album:" + n)).filter(Boolean);
}

/** Artists who share songs or albums with `name`, most connected first (from your library, not a guess). */
function similarArtists(name) {
  const score = new Map();
  for (const t of tracks) {
    const as = artistsOf(t);
    if (as.includes(name)) as.forEach((a) => a !== name && score.set(a, (score.get(a) || 0) + 2));
  }
  const mine = new Set(tracks.filter((t) => artistsOf(t).includes(name)).map((t) => t.album));
  for (const t of tracks) if (mine.has(t.album)) artistsOf(t).forEach((a) => a !== name && score.set(a, (score.get(a) || 0) + 1));
  return [...score.entries()].sort((a, b) => b[1] - a[1]).map(([a]) => coll("artist:" + a)).filter(Boolean);
}

/** Songs like this one: same artists first, then the same album, then most played. */
function similarTracks(t, n = 6) {
  const as = new Set(artistsOf(t));
  const scored = tracks.filter((x) => x.id !== t.id).map((x) => ({ x, s: artistsOf(x).filter((a) => as.has(a)).length * 3 + (x.album === t.album ? 2 : 0) + Math.min(plays(x.id), 20) / 20 }));
  return scored.filter((o) => o.s >= 1).sort((a, b) => b.s - a.s).slice(0, n).map((o) => o.x);
}

const genres = () => {
  const m = new Map();
  for (const t of tracks) if (t.genre) m.set(t.genre, (m.get(t.genre) || 0) + 1);
  return [...m.entries()].sort((a, b) => b[1] - a[1]).map(([g]) => g);
};

function viewDiscover() {
  const cur = curTrack();
  setPageColor(cur ? trackArt(cur).color : "#1d1530");
  const mixes = Object.keys(MIXES).map((k) => coll("mix:" + k)).filter((c) => c.ids.length);
  const recent = albumsByAdded().slice(0, 12);
  const gs = genres();
  const seedArtist = cur ? cur.artist : S.favArtists[0] || allArtists().sort((a, b) => b.main - a.main)[0]?.name;
  const similar = seedArtist ? similarArtists(seedArtist) : [];
  const like = cur ? similarTracks(cur) : [];
  const artists = allArtists().sort((a, b) => b.main - a.main || b.feat - a.feat).map((a) => coll("artist:" + a.name)).filter(Boolean);
  const albums = allAlbums().map((a) => coll("album:" + a.name)).filter(Boolean);
  return `<div class="page-bg"></div><div class="view-pad">
    ${pageHead("Discover", "Built from the music in your library and what you play.")}
    ${shelf("Mixes for you", mixes.map((c) => card(c, { sub: esc(c.desc) })))}
    ${like.length ? `<section class="shelf"><div class="shelf-head"><h2>More like ${esc(cur.name)}</h2></div>${trackTable({ key: "radio:track:" + cur.id, ids: like.map((t) => t.id) }, { compact: true })}</section>` : ""}
    ${similar.length ? shelf(`Similar to ${esc(seedArtist)}`, similar.map((c) => card(c, { round: true }))) : ""}
    ${people.chartShelf()}
    ${people.peopleShelf()}
    ${shelf("Recently added", recent.map((c) => card(c, { sub: `${c.kind} · ${esc(c.owner)}` })), "#/albums")}
    ${gs.length ? `<section class="shelf"><div class="shelf-head"><h2>Browse by genre</h2></div><div class="browse">${gs.map((g) => { const c = coll("genre:" + g); return `<div class="genre" data-href="${c.href}" style="background:${c.art.color}">${esc(g)}<img src="${c.art.url}" alt=""></div>`; }).join("")}</div></section>` : ""}
    ${shelf("Browse by artist", artists.map((c) => card(c, { round: true })), "#/artists")}
    ${shelf("Browse by album", albums.map((c) => card(c)), "#/albums")}
    <section class="shelf"><div class="shelf-head"><h2>Radio</h2></div><p class="dim">Endless stations from your library. <a class="link" href="#/radio">Open Radio</a></p></section>
  </div>`;
}

/** When each song was last played, from your history (the same "Recently played" order as the Android app). */
function lastPlayedMap() {
  const m = new Map();
  for (const h of S.history || []) if (!m.has(h.id) || m.get(h.id) < h.at) m.set(h.id, h.at);
  return m;
}
const yearOf = (t) => +(String(t.year || "").slice(0, 4)) || 0;

function viewAlbums() {
  setPageColor("#1a1a1a");
  const sort = ui.albumSort || "recent";
  let list = albumsByAdded();
  if (sort === "alpha") list.sort((a, b) => a.name.localeCompare(b.name));
  if (sort === "artist") list.sort((a, b) => a.owner.localeCompare(b.owner) || a.name.localeCompare(b.name));
  if (sort === "plays") list.sort((a, b) => b.ids.reduce((s, id) => s + plays(id), 0) - a.ids.reduce((s, id) => s + plays(id), 0));
  if (sort === "played") {
    const last = lastPlayedMap(), at = (c) => c.ids.reduce((m, id) => (last.get(id) || "") > m ? last.get(id) : m, "");
    list.sort((a, b) => at(b).localeCompare(at(a)));
  }
  // newest release first; songs without a year (the streamed library has none) keep the recently-added order
  if (sort === "year") { const y = (c) => Math.max(...c.ids.map((id) => yearOf(byId.get(id)))); list.sort((a, b) => y(b) - y(a)); }
  return `<div class="page-bg"></div><div class="view-pad">
    ${pageHead("Albums", plural(list.length, "album") + " and singles")}
    ${sortChips("albums", [["recent", "Recently added"], ["played", "Recently played"], ["plays", "Most played"], ["alpha", "A–Z"], ["artist", "Artist"], ["year", "Release date"]], sort)}
    ${list.length ? grid(list.map((c) => card(c, { sub: `${c.kind} · ${esc(c.owner)}` }))) : emptyState("No albums yet", "Albums show up here when songs are added.")}
  </div>`;
}

function viewArtists() {
  setPageColor("#1a1a1a");
  const sort = ui.artistSort || "songs";
  let list = allArtists();
  if (sort === "alpha") list.sort((a, b) => a.name.localeCompare(b.name));
  else if (sort === "plays") list.sort((a, b) => coll("artist:" + b.name).ids.reduce((s, id) => s + plays(id), 0) - coll("artist:" + a.name).ids.reduce((s, id) => s + plays(id), 0));
  else if (sort === "played") {
    const last = lastPlayedMap(), at = (name) => coll("artist:" + name).ids.reduce((m, id) => (last.get(id) || "") > m ? last.get(id) : m, "");
    const when = new Map(list.map((a) => [a.name, at(a.name)]));
    list.sort((a, b) => when.get(b.name).localeCompare(when.get(a.name)) || a.name.localeCompare(b.name));
  }
  else list.sort((a, b) => b.main + b.feat - (a.main + a.feat) || a.name.localeCompare(b.name));
  const cards = list.map((a) => coll("artist:" + a.name)).filter(Boolean)
    .map((c) => card(c, { round: true, sub: `${S.favArtists.includes(c.name) ? "Favorite · " : ""}${plural(c.ids.length, "song")}` }));
  return `<div class="page-bg"></div><div class="view-pad">
    ${pageHead("Artists", plural(list.length, "artist") + " in your library")}
    ${sortChips("artists", [["songs", "Most songs"], ["played", "Recently played"], ["plays", "Most played"], ["alpha", "A–Z"]], sort)}
    ${cards.length ? grid(cards) : emptyState("No artists yet", "Artists show up here when songs are added.")}
  </div>`;
}

function viewPlaylists() {
  setPageColor("#1a1a1a");
  const list = [coll("liked"), ...S.playlists.slice().sort((a, b) => (b.pinned ? 1 : 0) - (a.pinned ? 1 : 0) || (b.created || "").localeCompare(a.created || "")).map((p) => coll("playlist:" + p.id))].filter(Boolean);
  return `<div class="page-bg"></div><div class="view-pad">
    <div class="page-head row-head">${`<div><h1>Playlists</h1><p>${plural(S.playlists.length, "playlist")} you made</p></div>`}<button class="pill-btn" data-act="new-playlist">${icon("plus")} New playlist</button></div>
    ${grid(list.map((c) => card(c, { sub: c.type === "liked" ? plural(c.ids.length, "song") : `${c.playlist.pinned ? "Pinned · " : ""}${plural(c.ids.length, "song")}` })))}
    ${S.playlists.length ? "" : emptyState("Make your first playlist", "Collect songs in any order, give it a name and a cover, and play it anywhere.", `<button class="pill-btn" data-act="new-playlist">Create playlist</button>`)}
  </div>`;
}

function viewFavorites() {
  setPageColor(hexToRgb(S.settings.accent));
  const liked = coll("liked");
  const favArtists = S.favArtists.map((n) => coll("artist:" + n)).filter(Boolean);
  const pinned = S.playlists.filter((p) => p.pinned).map((p) => coll("playlist:" + p.id)).filter(Boolean);
  const albums = allAlbums().map((a) => coll("album:" + a.name)).filter((c) => c && c.ids.length > 1 && c.ids.every((id) => isLiked(id)));
  const nothing = !liked.ids.length && !favArtists.length && !pinned.length;
  return `<div class="page-bg"></div><div class="view-pad">
    ${pageHead("Favorites", "Songs you liked, artists you follow and playlists you pinned.")}
    ${liked.ids.length ? `<section class="shelf"><div class="shelf-head"><h2><a href="#/liked">Liked Songs</a></h2><a class="more" href="#/liked">Show all ${liked.ids.length}</a></div>${trackTable({ ...liked, ids: liked.ids.slice(0, 8) }, { compact: true })}</section>` : ""}
    ${shelf("Favorite artists", favArtists.map((c) => card(c, { round: true })))}
    ${shelf("Albums you've liked every song on", albums.map((c) => card(c)))}
    ${shelf("Pinned playlists", pinned.map((c) => card(c)))}
    ${nothing ? emptyState("Nothing here yet", `Tap ${icon("plusCircle")} on a song to like it, follow an artist from their page, or pin a playlist from its ${icon("more")} menu.`) : ""}
  </div>`;
}

/** Day headings for the listening history. */
function dayLabel(iso) {
  const d = new Date(iso), today = new Date();
  const days = Math.round((new Date(today.toDateString()) - new Date(d.toDateString())) / 864e5);
  if (days === 0) return "Today";
  if (days === 1) return "Yesterday";
  if (days < 7) return d.toLocaleDateString(undefined, { weekday: "long" });
  return d.toLocaleDateString(undefined, { month: "long", day: "numeric", year: d.getFullYear() === today.getFullYear() ? undefined : "numeric" });
}

function viewRecent() {
  setPageColor("#1a1a1a");
  const ctxs = S.recents.map((r) => coll(r.key)).filter(Boolean);
  const hist = (S.history || []).filter((h) => byId.has(h.id)).slice(0, 100);
  const groups = [];
  for (const h of hist) {
    const label = dayLabel(h.at);
    let g = groups[groups.length - 1];
    if (!g || g.label !== label) groups.push((g = { label, ids: [] }));
    g.ids.push(h.id);
  }
  return `<div class="page-bg"></div><div class="view-pad">
    <div class="page-head row-head"><div><h1>Recently Played</h1><p>Your listening history on this account.</p></div>${hist.length ? `<button class="pill-btn ghost" data-act="clear-history">Clear history</button>` : ""}</div>
    ${shelf("Albums, artists and playlists", ctxs.map((c) => card(c, { round: c.type === "artist" })))}
    ${groups.map((g) => `<section class="shelf history-day"><div class="shelf-head"><h2>${g.label}</h2></div>${trackTable({ key: "history", ids: g.ids }, { compact: true })}</section>`).join("")}
    ${!hist.length && !ctxs.length ? emptyState("Nothing played yet", "Songs you listen to show up here, newest first.", `<a class="pill-btn" href="#/discover">Find something to play</a>`) : ""}
  </div>`;
}

/** "#123456" → "rgb(…)" for page colours. */
function hexToRgb(hex) {
  const m = /^#?([\da-f]{2})([\da-f]{2})([\da-f]{2})$/i.exec(hex || "");
  return m ? `rgb(${parseInt(m[1], 16)},${parseInt(m[2], 16)},${parseInt(m[3], 16)})` : "#3a1520";
}

/** Upload a cover for a playlist (squared and shrunk so it syncs quickly). */
function choosePlaylistImage(pid) {
  const p = S.playlists.find((x) => x.id === pid);
  if (!p) return;
  const input = document.createElement("input");
  input.type = "file";
  input.accept = "image/*";
  input.onchange = async () => {
    const f = input.files[0];
    if (!f) return;
    try {
      const img = await createImageBitmap(f);
      const side = Math.min(img.width, img.height), size = 400;
      const c = document.createElement("canvas");
      c.width = c.height = size;
      c.getContext("2d").drawImage(img, (img.width - side) / 2, (img.height - side) / 2, side, side, 0, 0, size, size);
      p.image = c.toDataURL("image/jpeg", 0.82);
      p.color = (await averageColor(p.image)).color;
      save();
      refreshAll();
      toast("Playlist cover updated");
    } catch { toast("Couldn't open that image"); }
  };
  input.click();
}

function viewHome() {
  const h = new Date().getHours();
  const greet = h < 5 ? "Good night" : h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening";
  const cur = curTrack();
  setPageColor(cur ? trackArt(cur).color : albumArt(tracks[0]?.album || "").color);
  const quickKeys = ["liked", ...S.recents.map((r) => r.key), ...allAlbums().map((a) => "album:" + a.name), ...S.playlists.map((p) => "playlist:" + p.id),
    ...Object.keys(MIXES).map((k) => "mix:" + k), ...allArtists().map((a) => "artist:" + a.name)];
  let quick = [...new Set(quickKeys)].map(coll).filter((c) => c && c.ids.length).slice(0, 8);
  if (quick.length > 4 && quick.length < 8) quick = quick.slice(0, 4);
  const recents = S.recents.map((r) => coll(r.key)).filter(Boolean).slice(0, 8);
  const albums = allAlbums().filter((a) => !a.single).map((a) => coll("album:" + a.name));
  const singles = allAlbums().filter((a) => a.single).map((a) => coll("album:" + a.name));
  const rec = homeRecs();
  const mixes = [...(rec.mix ? [coll("rec:mix")] : []), ...Object.keys(MIXES).map((k) => coll("mix:" + k))].filter((c) => c && c.ids.length);
  const artists = allArtists().sort((a, b) => b.main - a.main || b.feat - a.feat).map((a) => coll("artist:" + a.name));
  const top = tracks.filter((t) => plays(t.id) > 0).sort((a, b) => plays(b.id) - plays(a.id)).slice(0, 5);
  const favs = S.favArtists.map((n) => coll("artist:" + n)).filter(Boolean);
  const pls = S.playlists.map((p) => coll("playlist:" + p.id)).filter(Boolean);
  const added = albumsByAdded().slice(0, 10);
  const resume = cur && engine.paused && engine.currentTime > 5 ? cur : null;
  const unfinished = rec.continueListening.map(nextUpCard).filter(Boolean);
  const toLove = rec.albums ? rec.albums.names.map((n) => coll("album:" + n)).filter(Boolean) : [];
  return `<div class="page-bg"></div><div class="view-pad">
    ${tracks.length ? "" : deviceCard()}
    <div class="home-head"><button class="avatar-sm m-only" data-act="account" title="Account">${avatarInner()}</button><h1 class="greet">${greet}</h1></div>
    <div class="quick">${quick.map((c) => `<div class="quick-item ${isCtxPlaying(c.key) ? "playing" : ""}" data-href="${c.href}" data-ctx="${esc(c.key)}">
      <img src="${c.art.url}" alt=""><b>${esc(c.name)}</b>${isCtxPlaying(c.key) ? EQBARS : ""}${playBtn(c.key, "")}</div>`).join("")}</div>
    ${resume || unfinished.length ? `<section class="shelf"><div class="shelf-head"><div><h2>Continue listening</h2>${unfinished.length ? `<p class="why">${resume ? "Where you stopped, and albums you haven't finished" : "Albums you started and haven't finished"}</p>` : ""}</div></div>
      ${resume ? `<div class="resume-card" data-act="toggle"><img src="${trackArt(resume).url}" alt=""><div class="rc-txt"><b>${esc(resume.title)}</b><span>${esc(artistsOf(resume).join(", "))}</span>
      <div class="rc-bar"><i style="width:${(engine.duration ? (engine.currentTime / engine.duration) * 100 : 0).toFixed(1)}%"></i></div><small>${fmt(Math.max(0, (engine.duration || resume.duration) - engine.currentTime))} left</small></div>
      <span class="play-fab" aria-hidden="true">${icon("play")}</span></div>` : ""}
      ${unfinished.length ? `<div class="cards${resume ? " after-resume" : ""}">${unfinished.join("")}</div>` : ""}</section>` : ""}
    ${shelf("Recently played", recents.map((c) => card(c, { round: c.type === "artist" })), "#/recent")}
    ${shelf(`Made for ${esc(USER)}`, mixes.map((c) => card(c, { sub: esc(c.desc) })), "#/discover")}
    ${rec.heavy ? songShelf(rec.heavy) : top.length ? `<section class="shelf"><div class="shelf-head"><h2>Your most played</h2><a class="more" href="#/mix/onrepeat">Show all</a></div>${trackTable({ key: "mix:onrepeat", ids: top.map((t) => t.id) }, { compact: true, playsCol: true })}</section>` : ""}
    ${people.chartShelf()}
    ${rec.because.map(songShelf).join("")}
    ${shelf("Recently added", added.map((c) => card(c, { sub: `${c.kind} · ${esc(c.owner)}` })), "#/albums")}
    ${shelf("Your playlists", pls.map((c) => card(c)), "#/playlists")}
    ${shelf("Your favorite artists", favs.map((c) => card(c, { round: true })), "#/favorites")}
    ${rec.discover ? songShelf(rec.discover) : ""}
    ${toLove.length ? `<section class="shelf rec">${recHead(rec.albums)}<div class="cards">${toLove.map((c) => card(c, { sub: `${c.kind} · ${esc(c.owner)}` })).join("")}</div></section>` : ""}
    ${rec.forgotten ? songShelf(rec.forgotten) : ""}
    ${shelf("Your albums", albums.map((c) => card(c)))}
    ${shelf("Singles", singles.map((c) => card(c)))}
    ${shelf("Artists in your library", artists.map((c) => card(c, { round: true })))}
    <div class="footnote"><p>${isAdmin() ? "Tip: drag audio files anywhere to add them. " : ""}Press <kbd>?</kbd> for keyboard shortcuts.</p></div>
  </div>`;
}

/** A suggestion shelf's heading: what it is, why it's here, and a way to say "not interested". */
function recHead(r, more) {
  return `<div class="shelf-head"><div><h2>${esc(r.title)}</h2><p class="why">${esc(r.reason)}</p></div><div class="sh-tools">${more ? `<a class="more" href="${more}">Show all</a>` : ""}
    <button class="icon-btn rec-x" data-act="rec-dismiss" data-key="${esc(r.key)}" data-title="${esc(r.title)}" title="Not interested" aria-label="Not interested in ${esc(r.title)}">${icon("close")}</button></div></div>`;
}
/** A shelf of suggested songs: the first five, the rest a click away. */
function songShelf(r) {
  return `<section class="shelf rec">${recHead(r, `#/rec/${enc(r.key)}`)}${trackTable({ key: "rec:" + r.key, ids: r.ids.slice(0, 5) }, { compact: true })}</section>`;
}
/** An album you've part-heard: opens the album; play starts at the first song you haven't heard. */
function nextUpCard(r) {
  const c = coll("album:" + r.album);
  if (!c) return "";
  const btn = isCtxPlaying(c.key) ? playBtn(c.key)
    : `<button class="play-fab" data-act="play-track" data-tid="${esc(r.next.id)}" data-ctx="${esc(c.key)}" aria-label="Play ${esc(r.next.title)}">${icon("play")}</button>`;
  return `<div class="card ${isCtxPlaying(c.key) ? "playing" : ""}" data-href="${c.href}" data-ctx="${esc(c.key)}">
    <div class="art"><img src="${c.art.url}" alt="" loading="lazy">${btn}</div>
    <div class="t">${esc(c.name)}</div><div class="s">Next: ${esc(r.next.title)}</div></div>`;
}

function viewSearch(q) {
  setPageColor("#121212");
  return `<div class="m-search m-only"><h1>Search</h1><label class="searchbox">${icon("search")}<input class="m-q" placeholder="What do you want to listen to?" value="${esc(q)}" autocomplete="off" spellcheck="false" enterkeyhint="search"></label></div>
    <div class="search-results">${searchResults(q)}</div>`;
}

const searchFocusables = () => $$("#view .search-results :is(.top-result, .trow, .card, .chip, .genre)");
// arrow keys move through the results; Enter opens or plays the one you're on
document.addEventListener("keydown", (e) => {
  const el = document.activeElement;
  if (!el || !el.closest?.("#view .search-results")) return;
  const list = searchFocusables();
  const i = list.indexOf(el);
  if (i < 0) return;
  if (e.key === "ArrowDown" || e.key === "ArrowRight") { e.preventDefault(); e.stopPropagation(); list[Math.min(i + 1, list.length - 1)].focus(); }
  else if (e.key === "ArrowUp" || e.key === "ArrowLeft") { e.preventDefault(); e.stopPropagation(); (i === 0 ? $("#q") || $(".m-q") : list[i - 1])?.focus(); }
  else if (e.key === "Enter") {
    e.preventDefault(); e.stopPropagation();
    rememberSearch(route().arg);
    if (el.classList.contains("trow")) el.dispatchEvent(new MouseEvent("dblclick", { bubbles: true }));
    else el.click();
  }
}, true);
// clicking any result counts as a search worth remembering
document.addEventListener("click", (e) => { if (route().name === "search" && e.target.closest?.("#view .search-results :is(.top-result, .trow, .card, .genre)")) rememberSearch(route().arg); }, true);

function bindMobileSearch() {
  const input = $("#view .m-q");
  if (!input) return;
  input.addEventListener("input", () => {
    history.replaceState(history.state, "", "#/search/" + enc(input.value));
    $("#view .search-results").innerHTML = searchResults(input.value);
    searchFocusables().forEach((x) => x.tabIndex = 0);
    syncPlaying();
  });
  input.addEventListener("keydown", (e) => { if (e.key === "Enter") { rememberSearch(input.value); input.blur(); } });
}

const SEARCHES_KEY = "nocturne.searches";
const recentSearches = () => { try { return JSON.parse(localStorage.getItem(SEARCHES_KEY)) || []; } catch { return []; } };
function rememberSearch(q) {
  q = (q || "").trim();
  if (q.length < 2) return;
  const list = [q, ...recentSearches().filter((x) => x.toLowerCase() !== q.toLowerCase())].slice(0, 10);
  localStorage.setItem(SEARCHES_KEY, JSON.stringify(list));
}
/** Suggestions while typing: names in your library that start with what you typed (accents and case don't matter). */
function searchSuggestions(q) {
  const s = disc.norm(q);
  if (!s) return [];
  const names = [...allArtists().map((a) => a.name), ...allAlbums().map((a) => a.name), ...tracks.map((t) => t.name), ...S.playlists.map((p) => p.name)];
  const seen = new Set();
  return names.filter((n) => {
    const k = disc.norm(n);
    if (!k.startsWith(s) || k === s || seen.has(k)) return false;
    seen.add(k);
    return true;
  }).slice(0, 5);
}

function searchResults(q) {
  if (!q.trim()) {
    const rec = recentSearches();
    const recHtml = rec.length ? `<div class="shelf-head" style="margin-top:8px"><h2>Recent searches</h2><button class="more" data-act="search-clear-all">Clear</button></div>
      <div class="recent-searches">${rec.map((r) => `<span class="rs-item"><a class="chip" href="#/search/${enc(r)}" data-search="${esc(r)}">${icon("clock")}${esc(r)}</a><button class="rs-x" data-act="search-forget" data-q="${esc(r)}" aria-label="Remove ${esc(r)}">${icon("close")}</button></span>`).join("")}</div>` : "";
    const tiles = [
      ...Object.keys(MIXES).map((k) => coll("mix:" + k)),
      ...allAlbums().map((a) => coll("album:" + a.name)),
      ...allArtists().map((a) => coll("artist:" + a.name)),
      coll("library"),
    ].filter((c) => c && c.ids.length);
    return `<div class="view-pad">${recHtml}<div class="shelf-head" style="margin-top:8px"><h2>Browse all</h2></div>
      <div class="browse">${tiles.map((c) => `<div class="genre" data-href="${c.href}" style="background:${c.art.color}">${esc(c.name)}<img src="${c.art.url}" alt=""></div>`).join("")}</div></div>`;
  }
  // the same matching as the Android app: typos, accents and word starts forgiven, best match first
  const hits = searchHits(q);
  const songs = hits.map((x) => x.t);
  const ranked = (list, fit) => list.map((x) => [x, fit(x)]).filter(([, sc]) => sc > 0).sort((a, b) => b[1] - a[1]).map(([x]) => x);
  const artists = ranked(allArtists(), (a) => { const sc = disc.score(q, a.name); return sc && sc + Math.min(a.main, 20) / 40; }).map((a) => coll("artist:" + a.name)).filter(Boolean);
  const albums = ranked(allAlbums(), (a) => Math.max(disc.score(q, a.name) * 1.1, disc.score(q, a.artist) * 0.8)).map((a) => coll("album:" + a.name)).filter(Boolean);
  const pls = ranked(S.playlists, (p) => disc.score(q, p.name)).map((p) => coll("playlist:" + p.id));
  const gs = ranked(genres(), (g) => disc.score(q, g)).map((g) => coll("genre:" + g));
  // where each song comes from, said only when it isn't the streamed library, and where else the same recording is
  const where = new Map(hits.map(({ t, also }) => {
    const parts = disc.isLocal(t) ? [sourceLabel(t)] : [];
    const others = [...new Set(also.map(sourceLabel))].filter((x) => x !== sourceLabel(t));
    if (others.length) parts.push("also in " + others.join(", "));
    return [t.id, parts.join(" · ")];
  }));
  const sugg = searchSuggestions(q);
  const suggHtml = sugg.length ? `<div class="suggest">${sugg.map((n) => `<a class="chip" href="#/search/${enc(n)}">${icon("search")}${esc(n)}</a>`).join("")}</div>` : "";
  const found = people.peopleShelf(q), nothing = !songs.length && !artists.length && !albums.length && !pls.length && !gs.length;
  if (nothing && found) return `<div class="view-pad" style="padding-top:24px">${suggHtml}${found}</div>`;
  if (nothing)
    return `<div class="view-pad">${suggHtml}</div><div class="empty-state"><div class="es-icon">${icon("search")}</div><h3>No results for "${esc(q)}"</h3><p>Check the spelling, or try fewer or different words. Search covers songs, artists, albums, playlists and genres in your library.</p></div>`;
  const top = artists.find((a) => disc.norm(a.name) === disc.norm(q)) || (songs[0] ? null : artists[0] || albums[0]);
  const topHtml = top
    ? `<div class="top-result" data-href="${top.href}"><img src="${top.art.url}" style="${top.type === "artist" ? "border-radius:50%" : ""}"><b>${esc(top.name)}</b><div class="s">${esc(top.kind)}</div>${playBtn(top.key)}</div>`
    : `<div class="top-result" data-act="play-track" data-tid="${songs[0].id}" data-ctx="search:${esc(q)}"><img src="${trackArt(songs[0]).url}"><b>${esc(songs[0].name)}</b><div class="s">Song • <b>${esc(artistsOf(songs[0]).join(", "))}</b></div>${playBtn("search:" + q)}</div>`;
  ui.viewCtx = "search:" + q;
  return `<div class="view-pad" style="padding-top:24px">
    <div class="search-top">
      <section><div class="shelf-head"><h2>Top result</h2></div>${topHtml}</section>
      <section><div class="shelf-head"><h2>Songs</h2></div><div class="song-list tracks" style="padding:0">${songs.slice(0, 4).map((t, i) => trackRow(t, i, { ctx: "search:" + q, compact: true, tag: where.get(t.id) })).join("")}</div></section>
    </div>
    ${shelf("Artists", artists.map((c) => card(c, { round: true })))}
    ${shelf("Albums", albums.map((c) => card(c)))}
    ${shelf("Playlists", pls.map((c) => card(c)))}
    ${found}
    ${shelf("Genres", gs.map((c) => card(c)))}
  </div>`.replace('<div class="view-pad" style="padding-top:24px">', `<div class="view-pad" style="padding-top:24px">${suggHtml}`);
}

function byline(t) {
  return artistsOf(t).map((a) => `<a href="#/artist/${enc(a)}">${esc(a)}</a>`).join(", ");
}

function trackRow(t, i, { ctx, showAlbum = true, showArt = true, added, compact = false, playsCol = false, tag = "", pub = false, count = null, countLabel = "play" } = {}) {
  const liked = isLiked(t.id);
  const lossless = engine.isLossless(t);
  // everyone's numbers: a column on wide screens, next to the artist on phones
  const all = pub ? social.song(t) : null;
  const small = all?.plays ? plural(all.plays, "play").replace(/^\d+/, (x) => (+x).toLocaleString()) : "";
  return `<div class="trow" data-tid="${t.id}" data-ctx="${esc(ctx)}" data-i="${i}" draggable="true">
    <div class="n"><span class="num">${i + 1}</span>${EQBARS}${icon("play", "play")}${icon("pause", "pause")}</div>
    <div class="ti">${showArt ? `<img src="${trackArt(t).url}" alt="" loading="lazy">` : ""}<div class="tt"><div class="name">${esc(t.title)}</div>
      <div class="by">${lossless ? `<span class="lossless-mark" title="Lossless">${icon("lossless")}</span>` : ""}<span>${byline(t)}</span>${tag ? `<span class="src-tag">${esc(tag)}</span>` : ""}${small ? `<span class="m-only row-plays">· ${small}</span>` : ""}</div></div></div>
    ${count != null ? `<div class="cnt">${count.toLocaleString()}<span> ${countLabel}${count === 1 ? "" : "s"}</span></div>` : ""}
    ${pub && !compact ? `<div class="al pubn">${all ? `${all.plays.toLocaleString()}${all.likes ? `<span title="${plural(all.likes, "like")}">${icon("heart")}${all.likes.toLocaleString()}</span>` : ""}` : ""}</div>` : compact ? "" : playsCol ? `<div class="al">${plays(t.id).toLocaleString()}</div>` : showAlbum ? `<div class="al"><a href="#/album/${enc(t.album)}">${esc(t.album)}</a></div>` : ""}
    ${compact || pub ? "" : `<div class="added">${esc(added ?? ago(t.added))}</div>`}
    <div class="dur"><button class="like icon-btn ${liked ? "on" : ""}" data-act="like" data-tid="${t.id}" title="${liked ? "Remove from" : "Save to"} Liked Songs">${icon(liked ? "checkCircle" : "plusCircle")}</button><span>${fmt(t.duration)}</span><button class="dots icon-btn" data-act="track-menu" data-tid="${t.id}" title="More options">${icon("more")}</button></div>
  </div>`;
}

function trackTable(c, opts = {}) {
  const cls = opts.compact ? "compact" : opts.pub ? "no-album pub" : opts.noAlbum ? "no-album" : "";
  const head = opts.compact ? "" : opts.pub ? `<div class="trow head"><div class="n">#</div><div>Title</div><div class="al pubn">Plays</div><div class="dur">${icon("clock")}</div></div>` : `<div class="trow head"><div class="n">#</div><div>Title</div>${opts.noAlbum ? "" : `<div class="al">${opts.playsCol ? "Plays" : "Album"}</div>`}<div class="added">Date added</div><div class="dur">${icon("clock")}</div></div>`;
  return `<div class="tracks ${cls}" data-ctx="${esc(c.key)}">${head}${c.ids.map((id, i) => trackRow(byId.get(id), i, { ctx: c.key, added: c.addedMap ? ago(c.addedMap[id]) : undefined, showAlbum: !opts.noAlbum, ...opts })).join("")}</div>`;
}

/** Your own Liked Songs or a playlist: who can see it, and a way to change that. */
function sharing(c) {
  const me = social.mine();
  if (!me || !c.ids.length) return "";
  if (c.type === "liked") {
    const on = me.public && me.showLikes;
    return `<div class="share-line">${icon(on ? "user" : "info")}<span>${on ? "On your public profile" : "Only you can see this list"}</span><button class="link" data-act="${on ? "likes-hide" : "likes-show"}">${on ? "Make private" : "Show it on my public profile"}</button></div>`;
  }
  if (c.type === "playlist" && me.playlists.includes(c.playlist.id)) return `<div class="share-line">${icon("user")}<span>${me.public ? "On your public profile" : "Hidden while your profile is private"}</span>${me.public ? `<button class="link" data-act="copy-link" data-link="#/u/${esc(me.username)}/${esc(c.playlist.id)}">Copy link</button>` : ""}</div>`;
  return "";
}

function viewCollection(key) {
  const c = coll(key);
  if (!c) { setPageColor(); return `<div class="empty"><h3>Couldn't find that</h3><p>It may have been removed.</p><a class="btn" href="#/">Go home</a></div>`; }
  ui.viewCtx = key;
  setPageColor(c.art.color);
  const total = c.ids.reduce((s, id) => s + byId.get(id).duration, 0);
  const isPl = c.type === "playlist";
  const year = (() => { const d = byId.get(c.ids[0])?.added; return d ? new Date(d).getFullYear() : ""; })();
  const allLossless = c.ids.length && c.ids.every((id) => byId.get(id).lossless) && S.settings.lossless;
  const allLiked = c.ids.length && c.ids.every((id) => isLiked(id));
  const counts = people.countsText(c.ids.map((id) => byId.get(id)));
  const ownerImg = c.type === "album" ? artistArt(c.owner).url : null;
  const meta = [
    c.owner ? `<span class="who">${ownerImg ? `<img src="${ownerImg}">` : ""}${c.type === "album" ? `<a href="#/artist/${enc(c.owner)}">${esc(c.owner)}</a>` : esc(c.owner)}</span>` : "",
    c.type === "album" && year ? `<span class="dim dot">${year}</span>` : "",
    `<span class="dim ${c.owner ? "dot" : ""}">${plural(c.ids.length, "song")}${c.ids.length ? `, ${fmtLong(total)}` : ""}</span>`,
    allLossless ? `<span class="dot"></span><span class="badge">${icon("lossless")} Lossless</span>` : "",
    c.type === "album" && counts ? `<span class="dim dot">${counts}</span>` : "",
  ].join("");
  const descr = isPl ? `<div class="desc" contenteditable="true" data-edit="desc" data-ph="Add an optional description" spellcheck="false">${esc(c.playlist.description)}</div>` : c.desc ? `<div class="desc">${esc(c.desc)}</div>` : "";
  const comment = c.type === "album" ? byId.get(c.ids[0])?.comment : null;
  let body;
  if (!c.ids.length) {
    body = isPl ? playlistRecommend(c) : `<div class="empty">${icon(c.type === "liked" ? "heart" : "note")}<h3>${c.type === "liked" ? "Songs you like will appear here" : "Nothing here yet"}</h3><p>${c.type === "liked" ? "Save songs by tapping the plus icon." : ""}</p><a class="btn" href="#/search/">Find songs</a></div>`;
  } else {
    body = trackTable(c, { noAlbum: c.type === "album", showArt: c.type !== "album", pub: c.type === "album" && c.ids.some((id) => social.song(byId.get(id))) }) + (isPl ? playlistRecommend(c) : "");
  }
  body = sharing(c) + body;
  if (isMobile()) return mobileCollection(c, body);
  return `<div class="page-bg strong"></div>
    <div class="hero">
      <div class="hero-bg" style="background-image:url(${c.art.url})"></div>
      <div class="hero-card">
      ${isPl ? `<button class="art pl-cover" data-act="pl-cover" data-pid="${c.playlist.id}" title="Choose a cover"><img src="${c.art.url}" alt=""><span>${icon("edit")}Choose photo</span></button>` : `<img class="art" src="${c.art.url}" alt="">`}
      <div class="info">
        <div class="kind">${c.kind}</div>
        <h1 class="${titleSize(c.name)}" ${isPl ? 'contenteditable="true" data-edit="name" spellcheck="false"' : ""}>${esc(c.name)}</h1>
        ${descr}
        <div class="meta">${meta}</div>
      </div>
      </div>
    </div>
    <div class="actions">
      ${c.ids.length ? playBtn(key, "lg") : ""}
      ${c.ids.length ? `<button class="icon-btn ${Q.shuffle ? "on" : ""}" data-act="shuffle-ctx" data-ctx="${esc(key)}" title="Shuffle play">${icon("shuffle")}</button>` : ""}
      ${c.type === "album" || c.type === "mix" ? `<button class="icon-btn ${allLiked ? "on" : ""}" data-act="like-all" data-ctx="${esc(key)}" title="${allLiked ? "Remove from" : "Save to"} Liked Songs">${icon(allLiked ? "checkCircle" : "plusCircle")}</button>` : ""}
      <button class="icon-btn" data-act="coll-menu" data-ctx="${esc(key)}" title="More options">${icon("more")}</button>
      <span class="spacer"></span>
    </div>
    ${body}
    ${c.type === "album" ? `<div class="footnote"><p>${new Date(byId.get(c.ids[0]).added || Date.now()).toLocaleDateString(undefined, { month: "long", day: "numeric", year: "numeric" })}</p><p>© ${year} ${esc(c.owner)}${comment ? " · " + esc(comment) : ""}</p></div>` : ""}`;
}

function playlistRecommend(c) {
  const have = new Set(c.ids);
  const rec = tracks.filter((t) => !have.has(t.id)).sort((a, b) => plays(b.id) - plays(a.id)).slice(0, 6);
  if (!rec.length) return "";
  return `<section class="tracks" style="margin-top:40px"><div class="shelf-head"><h2>Recommended<span class="sub">Based on what's in your library</span></h2></div>
    ${rec.map((t, i) => `<div class="trow" style="grid-template-columns:minmax(0,1fr) minmax(0,1fr) 80px" data-tid="${t.id}" data-ctx="album:${esc(t.album)}" data-i="${i}">
      <div class="ti"><img src="${trackArt(t).url}"><div class="tt"><div class="name">${esc(t.title)}</div><div class="by"><span>${byline(t)}</span></div></div></div>
      <div class="al">${esc(t.album)}</div>
      <div style="justify-self:end"><button class="pill-btn ghost" data-act="pl-add" data-pid="${c.playlist.id}" data-tid="${t.id}">Add</button></div></div>`).join("")}</section>`;
}

function viewArtist(name) {
  const c = coll("artist:" + name);
  if (!c) return viewCollection("artist:" + name);
  ui.viewCtx = c.key;
  setPageColor(c.art.color);
  const total = c.ids.reduce((s, id) => s + plays(id), 0);
  const main = allAlbums().filter((a) => a.artist === name).map((a) => coll("album:" + a.name));
  const appears = allAlbums().filter((a) => a.artist !== name && tracks.some((t) => t.album === a.name && artistsOf(t).includes(name))).map((a) => coll("album:" + a.name));
  const popular = { ...c, ids: c.ids.slice(0, 5) };
  if (isMobile()) return mobileArtist(name, c);
  return `<div class="page-bg strong"></div>
    <div class="hero artist">
      <div class="hero-bg" style="background-image:url(${c.art.url})"></div>
      <div class="hero-card">
      <img class="art" src="${c.art.url}" alt="">
      <div class="info"><div class="kind">${artistPages.verified(name) ? `${artistPages.seal(name)} Verified artist` : "Artist"}</div><h1 class="${titleSize(name)}">${esc(name)}</h1>
      ${people.listenersText(name) ? `<div class="meta listeners"><b title="Different accounts that played ${esc(name)} in the last ${social.chartDays()} days">${people.listenersText(name)}</b></div>` : ""}
      <div class="meta"><span class="dim">${[people.artistText(name), `${plural(total, "play")} by you`, plural(c.ids.length, "song")].filter(Boolean).join(" · ")}</span></div></div>
      </div>
    </div>
    <div class="actions">${playBtn(c.key, "lg")}<button class="icon-btn ${Q.shuffle ? "on" : ""}" data-act="shuffle-ctx" data-ctx="${esc(c.key)}" title="Shuffle play">${icon("shuffle")}</button><button class="pill-btn ghost" data-act="fav-artist" data-v="${esc(name)}">${S.favArtists.includes(name) ? "Following" : "Follow"}</button>${artistPages.statsButton(name)}<button class="icon-btn" data-act="coll-menu" data-ctx="${esc(c.key)}">${icon("more")}</button></div>
    <div class="tracks" style="padding-bottom:16px"><div class="shelf-head"><h2>Popular</h2></div></div>
    ${trackTable(popular, c.ids.some((id) => social.song(byId.get(id))) ? { pub: true } : { playsCol: true })}
    <div class="view-pad" style="padding-top:40px">
      ${artistPages.bioOf(name) || artistPages.owned(name) ? `<section class="shelf"><div class="shelf-head"><h2>About</h2>${artistPages.bioButton(name)}</div><p class="artist-bio">${esc(artistPages.bioOf(name))}</p></section>` : ""}
      ${shelf("Discography", main.map((a) => card(a, { sub: `${new Date(byId.get(a.ids[0]).added || Date.now()).getFullYear()} • ${a.kind}` })))}
      ${shelf("Appears on", appears.map((a) => card(a)))}
      ${shelf("Fans also like", similarArtists(name).map((a) => card(a, { round: true, sub: "Worked with " + esc(name) })))}
      ${artistPages.footer(name)}
    </div>`;
}

function bindViewEditable() {
  $$("[data-edit]", $("#view")).forEach((el) => {
    el.addEventListener("keydown", (e) => {
      if (e.key === "Enter") { e.preventDefault(); el.blur(); }
      if (e.key === "Escape") { el.blur(); }
      e.stopPropagation();
    });
    el.addEventListener("blur", () => {
      const p = coll(ui.viewCtx)?.playlist;
      if (!p) return;
      const v = el.textContent.trim();
      if (el.dataset.edit === "name") p.name = v || p.name;
      else p.description = v;
      save();
      renderSidebar();
      renderRight();
    });
  });
}

function onMainScroll() {
  const sc = $("#main-scroll");
  const sticky = $("#main-sticky");
  const y = sc.scrollTop;
  const hero = $(".hero, .m-hero, .a-hero", sc);
  const key = ui.viewCtx;
  const solid = !!hero && y > hero.offsetHeight - 64;
  sticky.classList.toggle("solid", solid);
  // phones get a back button on every non-tab page
  const tab = TABS.includes(route().name) || route().name === "glass";
  sticky.classList.toggle("has-back", !tab);
  const c = hero && key ? coll(key) : null;
  const sig = [c ? key : "", c ? isCtxPlaying(key) : "", tab].join("|");
  if (sticky.dataset.sig !== sig) {
    sticky.dataset.sig = sig;
    const liked = c && c.ids.length && c.ids.every(isLiked);
    sticky.innerHTML = `${tab ? "" : `<button class="round m-back gbtn glass" data-act="m-back" aria-label="Back">${icon("chevLeft")}</button>`}${c ? `<div class="mini">${c.ids.length ? playBtn(key) : ""}<b>${esc(c.name)}</b></div>` : ""}` +
      (c && isMobile() ? `<div class="m-cluster glass">${c.type !== "artist" && c.ids.length ? `<button data-act="like-all" data-ctx="${esc(key)}" aria-label="Save">${icon(liked ? "check" : "plusBold")}</button>` : ""}<button data-act="tab" data-href="#/search/" aria-label="Search">${icon("search")}</button><button data-act="coll-menu" data-ctx="${esc(key)}" aria-label="More">${icon("more")}</button></div>` : "");
  }
  const head = $(".trow.head", sc);
  if (head) head.classList.toggle("stuck", head.getBoundingClientRect().top <= sc.getBoundingClientRect().top + 64.5);
}

/* ------------------------------------------------------------------ right panel */
function renderRight() {
  const el = $("#right");
  $("#app").classList.toggle("no-right", !S.settings.rightPanel);
  if (!S.settings.rightPanel) return;
  const t = curTrack();
  const c = coll(Q.ctxKey);
  if (ui.rightMode === "queue") {
    const up = upcoming(80);
    const scroll = $(".rp-body", el)?.scrollTop || 0;
    el.innerHTML = `<div class="rp-head"><b style="cursor:default;text-decoration:none">Queue</b><button class="icon-btn" data-act="right-close" title="Close">${icon("close")}</button></div>
      <div class="rp-body">
        ${t ? `<div class="rp-section">Now playing</div>${miniRow(t, { now: true })}` : `<div class="rp-empty"><b>Add to your queue</b>Tap "Add to queue" from a song's menu to see it here.</div>`}
        ${Q.userQueue.length ? `<div class="rp-section" style="display:flex;justify-content:space-between;align-items:center">Next in queue <button class="pill-btn ghost" style="height:28px;font-size:12px" data-act="clear-queue">Clear queue</button></div>${Q.userQueue.map((id, i) => miniRow(byId.get(id), { uq: i })).join("")}` : ""}
        ${up.length ? `<div class="rp-section">Next from: ${c ? `<a href="${c.href}">${esc(c.name)}</a>` : ""}</div>${up.map((id, i) => miniRow(byId.get(id), { up: i })).join("")}` : ""}
      </div>`;
    $(".rp-body", el).scrollTop = scroll;
    return;
  }
  if (!t) {
    el.innerHTML = `<div class="rp-head"><b style="cursor:default;text-decoration:none">Now playing</b><button class="icon-btn" data-act="right-close">${icon("close")}</button></div><div class="rp-body"><div class="rp-empty"><b>Nothing playing</b>Pick something from your library to start listening.</div></div>`;
    return;
  }
  const art = trackArt(t);
  const n = peekNext();
  const nt = n && byId.get(n.id);
  const liked = isLiked(t.id);
  const artist = t.artist;
  el.innerHTML = `<div class="rp-head"><b data-href="${c ? c.href : `#/album/${enc(t.album)}`}">${esc(c ? c.name : t.album)}</b>
      <button class="icon-btn" data-act="track-menu" data-tid="${t.id}" title="More options">${icon("more")}</button>
      <button class="icon-btn" data-act="right-close" title="Close">${icon("close")}</button></div>
    <div class="rp-body">
      <img class="rp-art" src="${art.url}" alt="" data-act="open-full" style="cursor:pointer">
      <div class="rp-title"><div class="tt"><div class="name"><a href="#/album/${enc(t.album)}">${esc(t.title)}</a></div><div class="by">${byline(t)}</div>${people.countsText(t) ? `<div class="by rp-nums">${people.countsText(t)}</div>` : ""}</div>
        <button class="icon-btn ${liked ? "on" : ""}" data-act="like" data-tid="${t.id}" title="${liked ? "Remove from" : "Save to"} Liked Songs">${icon(liked ? "checkCircle" : "plusCircle")}</button></div>
      <div class="rp-card"><div class="banner" style="background-image:url(${artistArt(artist).url})"><b>About the artist</b></div>
        <div class="pad"><div class="stat"><a href="#/artist/${enc(artist)}"><b>${esc(artist)}</b></a> ${artistPages.seal(artist)}</div>
        ${artistPages.bioOf(artist) ? `<p class="artist-bio" style="margin-bottom:8px">${esc(artistPages.bioOf(artist))}</p>` : ""}
        ${people.listenersText(artist) ? `<p><b class="lit">${people.listenersText(artist)}</b></p>` : ""}
        <p>${plural(coll("artist:" + artist).ids.reduce((s, id) => s + plays(id), 0), "play")} by you · ${plural(coll("artist:" + artist).ids.length, "song")}</p></div></div>
      <div class="rp-card"><div class="pad"><h4>Credits <a href="#" data-act="credits" data-tid="${t.id}">Show all</a></h4>
        <div class="credit"><div><div class="k"><a href="#/artist/${enc(artist)}">${esc(artist)}</a></div><div class="r">Main Artist</div></div></div>
        ${t.featuring ? artistsOf(t).slice(1).map((a) => `<div class="credit"><div><div class="k"><a href="#/artist/${enc(a)}">${esc(a)}</a></div><div class="r">Featured Artist</div></div></div>`).join("") : ""}
        ${t.comment ? `<div class="credit"><div><div class="k">${esc(t.comment)}</div><div class="r">Production notes</div></div></div>` : ""}
        <div class="credit"><div><div class="k">${engine.isLossless(t) ? "FLAC · Lossless" : "MP3"}</div><div class="r">Source${t.lufs != null ? ` · ${t.lufs.toFixed(1)} LUFS` : ""}</div></div></div>
      </div></div>
      ${nt ? `<div class="rp-card"><div class="pad"><h4>Next in queue <a href="#" data-act="open-queue">Open queue</a></h4>${miniRow(nt, n.user ? { uq: 0 } : { up: 0 })}</div></div>` : ""}
    </div>`;
}

function miniRow(t, { now = false, uq = null, up = null } = {}) {
  if (!t) return "";
  return `<div class="mini-row ${now ? "now" : ""}" data-tid="${t.id}" ${uq != null ? `data-uq="${uq}"` : ""} ${up != null ? `data-up="${up}"` : ""} data-act="${now ? "toggle" : "jump"}">
    <img src="${trackArt(t).url}" alt=""><span class="ov">${icon(now && !engine.paused ? "pause" : "play")}</span>
    <div class="tt"><div class="name">${esc(t.title)}</div><div class="by">${esc(artistsOf(t).join(", "))}</div></div>
    ${uq != null ? `<button class="icon-btn x" data-act="uq-remove" data-uq="${uq}" title="Remove from queue">${icon("close")}</button>` : `<button class="icon-btn x" data-act="track-menu" data-tid="${t.id}">${icon("more")}</button>`}
  </div>`;
}

/** Jump to an item in the queue panel. */
function jumpTo(row) {
  if (row.dataset.uq != null || row.dataset.up != null) leavingCurrent();
  if (row.dataset.uq != null) {
    const i = +row.dataset.uq;
    const [id] = Q.userQueue.splice(i, 1);
    startTrack(id, true);
  } else if (row.dataset.up != null) {
    const k = +row.dataset.up;
    let target = Q.pos + 1 + k;
    if (target >= Q.order.length) target -= Q.order.length;
    Q.pos = target;
    startTrack(Q.ids[Q.order[Q.pos]], false);
  }
  renderRight();
  if (ui.fullOpen) renderFullSide();
}

/* ------------------------------------------------------------------ player bar */
function sliderHTML(cls = "") {
  return `<div class="slider ${cls}"><div class="rail"><div class="buf"></div><div class="fill"></div></div><div class="knob"></div><div class="hover-t"></div></div>`;
}

/** Pointer-driven slider. get() → 0..1, onInput(v) while dragging, onCommit(v) at the end. */
/** Set text only when it actually changes: rewriting the same "1:23" ten times a second still costs a layout + repaint. */
function setText(el, s) { if (el && el.textContent !== s) el.textContent = s; }

function bindSlider(el, { get, onInput, onCommit, label, step = 0.05 }) {
  const fill = $(".fill", el), knob = $(".knob", el), tip = $(".hover-t", el);
  let dragging = false, dragV = 0, width = el.clientWidth, lastV = 0;
  // width is remembered, not read on every paint (reading it right after other changes forces a layout)
  new ResizeObserver(() => { width = el.clientWidth; paint(lastV); }).observe(el);
  const pos = (e) => {
    const r = el.getBoundingClientRect();
    return clamp((e.clientX - r.left) / r.width, 0, 1);
  };
  const paint = (v) => {
    lastV = v;
    fill.style.transform = `scaleX(${v})`;
    knob.style.transform = `translate(calc(${v * width}px - 50%), -50%)`;
  };
  el.addEventListener("pointerdown", (e) => {
    dragging = true;
    el.classList.add("drag");
    el.setPointerCapture(e.pointerId);
    dragV = pos(e);
    paint(dragV);
    onInput?.(dragV);
  });
  el.addEventListener("pointermove", (e) => {
    const v = pos(e);
    if (tip && label) { tip.textContent = label(v); tip.style.left = v * 100 + "%"; }
    if (!dragging) return;
    dragV = v;
    paint(v);
    onInput?.(v);
  });
  const end = () => {
    if (!dragging) return;
    dragging = false;
    el.classList.remove("drag");
    onCommit?.(dragV);
  };
  el.addEventListener("pointerup", end);
  el.addEventListener("pointercancel", end);
  el.tabIndex = 0;
  el.addEventListener("keydown", (e) => {
    if (e.key === "ArrowRight" || e.key === "ArrowUp") { e.preventDefault(); e.stopPropagation(); onCommit?.(clamp(get() + step, 0, 1)); }
    if (e.key === "ArrowLeft" || e.key === "ArrowDown") { e.preventDefault(); e.stopPropagation(); onCommit?.(clamp(get() - step, 0, 1)); }
  });
  return { paint, get dragging() { return dragging; } };
}

const sliders = {};

function buildBar() {
  const el = $("#bar");
  el.innerHTML = `
    <div class="np"></div>
    <div class="ctl">
      <div class="ctl-btns">
        <button class="icon-btn" data-act="shuffle" title="Enable shuffle">${icon("shuffle")}</button>
        <button class="icon-btn" data-act="prev" title="Previous">${icon("prev")}</button>
        <button class="pp" data-act="toggle" title="Play">${icon("play")}</button>
        <button class="icon-btn" data-act="next" title="Next">${icon("next")}</button>
        <button class="icon-btn" data-act="repeat" title="Enable repeat">${icon("repeat")}</button>
      </div>
      <div class="prog"><span class="t cur">0:00</span>${sliderHTML("seek")}<span class="t tot" data-act="toggle-remaining">0:00</span></div>
    </div>
    <div class="extras">
      <span class="badge lossless-chip" data-act="toggle-lossless" title="Lossless audio">${icon("lossless")} Lossless</span>
      <button class="icon-btn" data-act="toggle-right" title="Now playing view">${icon("panel")}</button>
      <button class="icon-btn" data-act="lyrics" title="Lyrics">${icon("mic")}</button>
      <button class="icon-btn" data-act="open-queue" title="Queue">${icon("queue")}</button>
      <button class="icon-btn" data-act="settings" title="Sound &amp; playback">${icon("sliders")}</button>
      <div class="vol"><button class="icon-btn" data-act="mute" title="Mute">${icon("volHigh")}</button>${sliderHTML("volume")}</div>
      <button class="icon-btn" data-act="open-full" title="Full screen">${icon("expand")}</button>
    </div>`;
  sliders.seek = bindSlider($(".slider.seek", el), {
    get: () => engine.duration ? engine.currentTime / engine.duration : 0,
    onInput: (v) => { $(".t.cur", el).textContent = fmt(v * engine.duration); },
    onCommit: (v) => engine.seek(v * engine.duration),
    label: (v) => fmt(v * engine.duration),
    step: 0.02,
  });
  sliders.vol = bindSlider($(".slider.volume", el), {
    get: () => (engine.muted ? 0 : engine.volume),
    onInput: (v) => engine.setVolume(v),
    onCommit: (v) => { engine.setVolume(v); S.settings.volume = v; save(); },
    label: (v) => Math.round(v * 100) + "%",
  });
}

function refreshBarTrack() {
  const t = curTrack();
  const np = $("#bar .np");
  $("#bar").classList.toggle("idle", !t);
  $("#bar").classList.toggle("glass", isMobile());
  $("#app").classList.toggle("has-track", !!t);
  if (!t) { np.innerHTML = ""; return; }
  $("#bar").style.setProperty("--np-color", trackArt(t).color);
  const liked = isLiked(t.id);
  np.innerHTML = `<div class="cov" data-act="open-full" title="Open full screen"><img src="${trackArt(t).url}" alt=""><span class="up">${icon("chevDown")}</span></div>
    <div class="tt"><div class="name"><a href="#/album/${enc(t.album)}">${esc(t.title)}</a></div><div class="by">${byline(t)}</div></div>
    <button class="icon-btn ${liked ? "on" : ""}" data-act="like" data-tid="${t.id}" title="${liked ? "Remove from" : "Save to"} Liked Songs">${icon(liked ? "checkCircle" : "plusCircle")}</button>`;
  const chip = $("#bar .lossless-chip");
  chip.classList.toggle("on", engine.isLossless(t));
  chip.style.display = t.lossless ? "" : "none";
  chip.title = engine.isLossless(t) ? "Playing lossless FLAC — click to stream MP3" : "Playing MP3 — click for lossless";
}

function refreshControls() {
  const bar = $("#bar");
  const pp = $('[data-act="toggle"]', bar);
  pp.innerHTML = icon(engine.paused ? "play" : "pause");
  pp.title = engine.paused ? "Play" : "Pause";
  const sh = $('[data-act="shuffle"]', bar);
  sh.classList.toggle("on", Q.shuffle);
  sh.title = Q.shuffle ? "Disable shuffle" : "Enable shuffle";
  const rp = $('[data-act="repeat"]', bar);
  rp.classList.toggle("on", Q.repeat !== "off");
  rp.innerHTML = icon("repeat") + (Q.repeat === "one" ? '<span class="one">1</span>' : "");
  rp.title = { off: "Enable repeat", all: "Enable repeat one", one: "Disable repeat" }[Q.repeat];
  $('[data-act="toggle-right"]', bar).classList.toggle("on", S.settings.rightPanel && ui.rightMode === "now");
  $('[data-act="open-queue"]', bar).classList.toggle("on", S.settings.rightPanel && ui.rightMode === "queue");
  $('[data-act="lyrics"]', bar).classList.toggle("on", ui.fullOpen && ui.fullMode === "lyrics");
  const v = engine.muted ? 0 : engine.volume;
  $('[data-act="mute"]', bar).innerHTML = icon(v === 0 ? "volMute" : v < 0.34 ? "volLow" : v < 0.67 ? "volMid" : "volHigh");
  sliders.vol.paint(v);
  $('[data-act="settings"]', bar).classList.toggle("on", S.settings.eqEnabled);
  if (ui.fullOpen) refreshFullControls();
}

function refreshTime() {
  const d = engine.duration, t = engine.currentTime;
  const bar = $("#bar");
  if (!sliders.seek.dragging) {
    sliders.seek.paint(d ? t / d : 0);
    setText($(".t.cur", bar), fmt(t));
  }
  setText($(".t.tot", bar), ui.showRemaining ? "-" + fmt(d - t) : fmt(d));
  const buf = engine.bufferedEnd();
  if (buf && d) $(".slider.seek .buf", bar).style.transform = `scaleX(${Math.min(1, buf / d)})`;
  if (ui.fullOpen) refreshFullTime();
}

/* ------------------------------------------------------------------ playing indicators */
function syncPlaying() {
  const t = curTrack();
  const paused = engine.paused;
  $$(".trow[data-tid]").forEach((r) => {
    const cur = t && r.dataset.tid === t.id;
    r.classList.toggle("current", !!cur);
    r.classList.toggle("paused", !!cur && paused);
  });
  $$("[data-act='play-ctx']").forEach((b) => {
    const on = isCtxPlaying(b.dataset.ctx);
    if (b.classList.contains("m-play")) b.innerHTML = icon(on ? "pause" : "play") + `<span>${on ? "Pause" : "Play"}</span>`;
    else if (b.matches(".play-fab, .a-play")) b.innerHTML = icon(on ? "pause" : "play");
    else b.classList.toggle("playing", on);
  });
  $$(".card[data-ctx], .quick-item[data-ctx]").forEach((c) => c.classList.toggle("playing", isCtxPlaying(c.dataset.ctx)));
  $$(".lib-item[data-ctx]").forEach((it) => {
    const playing = Q.ctxKey === it.dataset.ctx;
    it.classList.toggle("playing", playing);
    const spk = $(".spk", it);
    if (playing && !paused && !spk) it.insertAdjacentHTML("beforeend", `<span class="spk">${icon("volHigh")}</span>`);
    if ((!playing || paused) && spk) spk.remove();
  });
  $$(".mini-row.now .ov").forEach((o) => (o.innerHTML = icon(paused ? "play" : "pause")));
  document.title = t && !paused ? `${t.title} • ${artistsOf(t).join(", ")}` : APP_NAME;
  $("#full").classList.toggle("paused-fs", paused);
}

function refreshAll() {
  renderSidebar();
  renderView(false);
  renderRight();
  refreshBarTrack();
  refreshControls();
  if (ui.fullOpen) { renderFull(); }
}

/* ------------------------------------------------------------------ lyrics */
function parseLyrics(text) {
  if (!text || !text.trim()) return null;
  const lines = [];
  let synced = false;
  for (const raw of text.split(/\r?\n/)) {
    const stamps = [...raw.matchAll(/\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?\]/g)];
    const words = raw.replace(/\[[^\]]*\]/g, "").trim();
    if (/^\[(ar|ti|al|by|offset|length|re|ve):/i.test(raw.trim())) continue;
    if (stamps.length) {
      synced = true;
      for (const m of stamps) {
        const frac = m[3] ? +("0." + m[3].padStart(2, "0")) : 0;
        lines.push({ t: +m[1] * 60 + +m[2] + frac, text: words });
      }
    } else if (words) lines.push({ t: null, text: words });
  }
  if (synced) {
    const s = lines.filter((l) => l.t != null).sort((a, b) => a.t - b.t);
    return { synced: true, lines: withGaps(s) };
  }
  return { synced: false, lines };
}

/* Breaks with no words get Apple-Music-style dots: the intro, an empty timed line, and any long pause
   after a line has had time to be sung. Added gaps are marked "auto" so they're never saved back. */
function withGaps(lines) {
  const out = [];
  for (const l of lines) l.gap = !l.text;
  if (lines.length && lines[0].t > 3) out.push({ t: 0, text: "", gap: true, auto: true });
  lines.forEach((l, i) => {
    out.push(l);
    const n = lines[i + 1];
    if (!l.gap && n && !n.gap) {
      const sung = Math.min(6, 1.2 + l.text.length * 0.075);
      if (n.t - (l.t + sung) >= 5) out.push({ t: l.t + sung, text: "", gap: true, auto: true });
    }
  });
  return out;
}

function activeLine(ly, t) {
  if (!ly?.synced) return -1;
  let idx = -1;
  for (let i = 0; i < ly.lines.length; i++) if (ly.lines[i].t <= t + 0.25) idx = i; else break;
  return idx;
}

/* ------------------------------------------------------------------ full-screen player */
function openFull(mode) {
  if (!curTrack()) return toast("Play something first");
  if (isMobile()) ui.fullMode = mode || "none";
  else if (mode) ui.fullMode = mode;
  ui.fullOpen = true;
  const el = $("#full");
  clearTimeout(ui.fullCloseT);
  el.classList.remove("closing");
  el.classList.add("open");
  document.body.classList.add("full-open"); // pauses animations hidden behind the full player
  el.setAttribute("aria-hidden", "false");
  renderFull();
  refreshControls();
  startViz();
}
function closeFull() {
  ui.fullOpen = false;
  setFsHideUI(false);
  const el = $("#full");
  // slide away instead of vanishing
  el.classList.add("closing");
  clearTimeout(ui.fullCloseT);
  ui.fullCloseT = setTimeout(() => el.classList.remove("open", "closing"), 300);
  document.body.classList.remove("full-open");
  el.setAttribute("aria-hidden", "true");
  refreshControls();
}

// The moving background behind the full player. Each soft blob is blurred once into a small
// image here, then only moved/rotated by the GPU. Blurring the live layer every frame (the old
// way) re-ran a 90px blur over the whole screen up to 120 times a second.
const blobCache = new Map(), blobDone = new Map();
function ambientBlob(url) {
  if (blobCache.has(url)) return blobCache.get(url);
  const job = new Promise((res) => {
    const im = new Image();
    im.crossOrigin = "anonymous";
    im.onload = () => {
      try {
        const N = 160, src = document.createElement("canvas"), out = document.createElement("canvas");
        src.width = src.height = out.width = out.height = N;
        const g = src.getContext("2d");
        g.beginPath(); g.arc(N / 2, N / 2, N * 0.3, 0, Math.PI * 2); g.clip();
        g.drawImage(im, N * 0.2, N * 0.2, N * 0.6, N * 0.6);
        const o = out.getContext("2d");
        o.filter = `blur(${N * 0.085}px) saturate(1.6) brightness(.8)`;
        o.drawImage(src, 0, 0);
        const d = out.toDataURL("image/png");
        blobDone.set(url, d);
        res(d);
      } catch { res(null); }
    };
    im.onerror = () => res(null);
    im.src = url;
  });
  blobCache.set(url, job);
  if (blobCache.size > 24) blobCache.delete(blobCache.keys().next().value);
  return job;
}
function applyAmbient(el, url) {
  const bg = $(".fs-bg", el);
  if (!bg) return;
  const done = blobDone.get(url);
  if (done) { // already made: no fade, so switching tabs doesn't flash
    $$("div", bg).forEach((d) => (d.style.backgroundImage = `url(${done})`));
    bg.classList.add("ready", "instant");
    return;
  }
  ambientBlob(url).then((blob) => {
    if (!bg.isConnected) return;
    if (!blob) { bg.classList.add("raw", "ready"); return; } // couldn't read the image: old look, static
    $$("div", bg).forEach((d) => (d.style.backgroundImage = `url(${blob})`));
    requestAnimationFrame(() => bg.classList.add("ready"));
  });
}

function renderFull() {
  renderFullView();
  const t = curTrack();
  if (t && ui.fullOpen) applyAmbient($("#full"), trackArt(t).url);
}

function renderFullView() {
  const t = curTrack();
  const el = $("#full");
  if (!t) return closeFull();
  if (isMobile()) return renderFullMobile();
  const art = trackArt(t);
  const c = coll(Q.ctxKey);
  const liked = isLiked(t.id);
  el.innerHTML = `
    <div class="fs-bg"><div style="background-image:url(${art.url})"></div><div style="background-image:url(${art.url})"></div><div style="background-image:url(${art.url})"></div></div>
    <div class="fs-shade"></div>
    <canvas class="viz" ${S.settings.visualizer ? "" : 'style="display:none"'}></canvas>
    <div class="fs-top">
      <button class="fs-btn" data-act="close-full" title="Close (Esc)">${icon("chevDown")}</button>
      <span class="grabber"></span>
      <div class="ctx">Playing from ${c ? esc(c.kind.toLowerCase()) : "your library"}<b>${esc(c ? c.name : t.album)}</b></div>
      <div style="display:flex;gap:10px">
        <button class="fs-btn ${ui.fullMode === "lyrics" ? "on" : ""}" data-act="fs-mode" data-v="lyrics" title="Lyrics">${icon("mic")}</button>
        <button class="fs-btn ${ui.fullMode === "queue" ? "on" : ""}" data-act="fs-mode" data-v="queue" title="Up next">${icon("queue")}</button>
        <button class="fs-btn ${S.settings.visualizer ? "on" : ""}" data-act="fs-viz" title="Visualizer">${icon("wave")}</button>
        <button class="fs-btn" data-act="fs-native" title="Browser full screen">${icon(document.fullscreenElement ? "collapse" : "expand")}</button>
      </div>
    </div>
    <div class="fs-wrap ${ui.fullMode === "none" ? "solo" : "side mode-" + ui.fullMode}">
      <div class="fs-left">
        <div class="fs-art-box"><img class="fs-art" src="${art.url}" alt=""></div>
        <div class="fs-meta"><img class="fs-thumb" src="${art.url}" alt=""><div class="tt"><div class="name">${esc(t.title)}</div><div class="by">${esc(artistsOf(t).join(", "))} — ${esc(t.album)}</div></div>
          <button class="fs-btn ${liked ? "on" : ""}" data-act="like" data-tid="${t.id}">${icon(liked ? "heartFill" : "heart")}</button>
          <button class="fs-btn" data-act="track-menu" data-tid="${t.id}">${icon("more")}</button></div>
        <div class="fs-scrub"><div class="wave"><canvas></canvas></div>
          <div class="fs-times"><span class="a">0:00</span><span class="mid">${engine.isLossless(t) ? `<span class="badge">${icon("lossless")} Lossless</span>` : ""}${S.settings.eqEnabled ? `<span class="badge">EQ · ${esc(S.settings.eqPreset)}</span>` : ""}${engine.speed !== 1 ? `<span class="badge">${engine.speed}×</span>` : ""}</span><span class="b">0:00</span></div></div>
        <div class="fs-ctl">
          <button class="small" data-act="shuffle">${icon("shuffle")}</button>
          <button data-act="prev">${icon("prev")}</button>
          <button class="big" data-act="toggle">${icon("play")}</button>
          <button data-act="next">${icon("next")}</button>
          <button class="small" data-act="repeat">${icon("repeat")}</button>
        </div>
        <div class="fs-vol">${icon("volLow")}${sliderHTML("fsvol")}${icon("volHigh")}</div>
        <div class="fs-bottom">
          <button class="fs-btn ${ui.fullMode === "lyrics" ? "on" : ""}" data-act="fs-mode" data-v="lyrics" aria-label="Lyrics">${icon("mic")}</button>
          <button class="fs-btn ${S.settings.visualizer ? "on" : ""}" data-act="fs-viz" aria-label="Visualizer">${icon("wave")}</button>
          <button class="fs-btn ${ui.fullMode === "queue" ? "on" : ""}" data-act="fs-mode" data-v="queue" aria-label="Up next">${icon("queue")}</button>
        </div>
      </div>
      <div class="fs-right"></div>
    </div>`;
  sliders.fsvol = bindSlider($(".slider.fsvol", el), {
    get: () => engine.volume,
    onInput: (v) => engine.setVolume(v),
    onCommit: (v) => { engine.setVolume(v); S.settings.volume = v; save(); },
    label: (v) => Math.round(v * 100) + "%",
  });
  bindWave($(".wave", el));
  renderFullSide();
  refreshFullControls();
  refreshFullTime(true);
}

function renderFullSide() {
  const side = $("#full .fs-right");
  if (!side) return;
  const t = curTrack();
  if (ui.fullMode === "queue") {
    const up = upcoming(40);
    side.innerHTML = `<div class="fs-queue">
      ${Q.userQueue.length ? `<h3>Next in queue</h3>${Q.userQueue.map((id, i) => miniRow(byId.get(id), { uq: i })).join("")}<div style="height:24px"></div>` : ""}
      <h3>Continue playing</h3><p style="color:#ffffffa6;margin:0 0 8px">${Q.shuffle ? "Shuffle on · " : ""}${Q.repeat !== "off" ? `Repeat ${Q.repeat} · ` : ""}From ${esc(coll(Q.ctxKey)?.name || "your library")}</p>
      ${up.map((id, i) => miniRow(byId.get(id), { up: i })).join("") || '<p style="color:#ffffffa6">Nothing else queued.</p>'}</div>`;
    return;
  }
  if (ui.fullMode === "fx") { side.innerHTML = fxPanel(); bindFxPanel(side); return; }
  if (ui.fullMode === "info") { side.innerHTML = infoPanel(t); return; }
  if (ui.fullMode !== "lyrics") { side.innerHTML = ""; return; }
  const ly = parseLyrics(lyricsFor(t));
  if (!ly) {
    side.innerHTML = isAdmin()
      ? `<div class="lyrics-empty"><h3>No lyrics yet</h3><p>Paste lyrics for <b>${esc(t.name)}</b>, then tap along while it plays to sync them line by line — or drop in an .lrc file. Everyone sees what you save.</p>
      <button class="btn" data-act="edit-lyrics" data-tid="${t.id}">Add lyrics</button></div>`
      : `<div class="lyrics-empty"><h3>No lyrics yet</h3><p>Lyrics for <b>${esc(t.name)}</b> aren't out yet.</p></div>`;
    return;
  }
  if (ui.lyFix === t.id) { side.innerHTML = lyricsFixer(t, ly); bindLyricsFixer(side, t, ly); return; }
  side.innerHTML = `<div class="lyrics ${ly.synced ? "" : "unsynced"}">${ly.lines.map((l, i) =>
    `<p class="ly ${l.gap ? "gap" : ""}" data-i="${i}" ${l.t != null ? `data-t="${l.t}"` : ""}>${l.gap ? '<span class="dots" aria-label="Instrumental"><i></i><i></i><i></i></span>' : esc(l.text)}</p>`).join("")}
    ${isAdmin() ? `<p class="ly-tools"><button class="pill-btn ghost" data-act="ly-fix" data-tid="${t.id}">${icon("edit")} Fix lines</button><button class="pill-btn ghost" data-act="edit-lyrics" data-tid="${t.id}">Edit all</button></p>` : ""}</div>
    ${isMobile() ? `<div class="ly-side">${isAdmin() ? `<button class="gbtn glass sm" data-act="ly-fix" data-tid="${t.id}" aria-label="Fix lines">${icon("edit")}</button>` : ""}<button class="gbtn glass sm" data-act="fs-mode" data-v="fx" aria-label="Lyrics delay">${icon("timer")}</button></div>` : ""}`;
  const box = $(".lyrics", side);
  const mark = () => (ui.userScrolledLyrics = Date.now());
  box.addEventListener("wheel", mark, { passive: true });
  box.addEventListener("touchmove", mark, { passive: true });
  ui.lyricsParsed = ly;
  ui.lastLine = -2;
}

/* Fix lines: correct the words of any line in place, keeping its timing. */
const lrcStamp = (t) => {
  const m = Math.floor(t / 60), sec = t - m * 60;
  return `[${String(m).padStart(2, "0")}:${sec.toFixed(2).padStart(5, "0")}]`;
};
function lyricsFixer(t, ly) {
  return `<div class="ly-fix">
    <div class="ly-fix-head"><b>Fix lines</b><small>Tap a line and type the right words. Timing stays the same. Tap a time to hear that line.</small></div>
    <div class="ly-fix-list">${ly.lines.filter((l) => !l.auto).map((l, i) => `<div class="ly-fix-row" data-i="${i}">
      ${l.t != null ? `<button class="ly-fix-t" data-seek="${l.t}">${fmt(l.t)}</button>` : ""}
      <div class="ly-fix-text" contenteditable="plaintext-only" spellcheck="false" data-orig="${esc(l.text)}">${esc(l.text)}</div></div>`).join("")}</div>
    <div class="ly-fix-bar"><button class="pill-btn ghost" data-fix="cancel">Cancel</button><button class="pill-btn ghost" data-fix="download">${icon("download")} .lrc</button><button class="pill-btn" data-fix="save">Save</button></div>
  </div>`;
}
function bindLyricsFixer(side, t, ly) {
  const box = $(".ly-fix", side);
  const rows = ly.lines.filter((l) => !l.auto);
  const collect = () => $$(".ly-fix-text", box)
    .map((el, i) => (rows[i].t != null ? lrcStamp(rows[i].t) : "") + el.textContent.replace(/\s+/g, " ").trim())
    .join("\n");
  box.addEventListener("input", (e) => {
    const el = e.target.closest(".ly-fix-text");
    if (el) el.classList.toggle("changed", el.textContent.trim() !== el.dataset.orig);
  });
  box.addEventListener("keydown", (e) => {
    if (e.key === "Enter" && e.target.closest(".ly-fix-text")) {
      e.preventDefault();
      const next = e.target.closest(".ly-fix-row").nextElementSibling;
      if (next) $(".ly-fix-text", next).focus();
    }
    e.stopPropagation(); // keep the player's keyboard shortcuts out of the way while typing
  });
  box.addEventListener("click", (e) => {
    const seekB = e.target.closest("[data-seek]");
    if (seekB) { engine.seek(+seekB.dataset.seek); if (engine.paused) engine.play(); return; }
    const b = e.target.closest("[data-fix]");
    if (!b) return;
    const v = b.dataset.fix;
    if (v === "download") {
      const a = document.createElement("a");
      a.href = URL.createObjectURL(new Blob([collect() + "\n"], { type: "text/plain" }));
      a.download = `${t.title}.lrc`;
      a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 2000);
      return;
    }
    if (v === "save") {
      const n = $$(".ly-fix-text.changed", box).length;
      if (!n) { toast("No changes"); }
      else {
        saveLyrics(t.id, collect()).then((ok) => ok && toast(`Saved ${n} fixed line${n === 1 ? "" : "s"}`));
      }
    }
    ui.lyFix = null;
    renderFullSide();
  });
}

function refreshFullControls() {
  const el = $("#full");
  if (!el.classList.contains("open")) return;
  const pp = $('.fs-ctl [data-act="toggle"]', el);
  if (pp) pp.innerHTML = icon(engine.paused ? "play" : "pause");
  $('.fs-ctl [data-act="shuffle"]', el)?.classList.toggle("on", Q.shuffle);
  const r = $('.fs-ctl [data-act="repeat"]', el);
  if (r) { r.classList.toggle("on", Q.repeat !== "off"); r.innerHTML = Q.repeat === "one" ? icon("repeatOne") : icon("repeat"); }
  sliders.fsvol?.paint(engine.muted ? 0 : engine.volume);
}

function refreshFullTime(force = false) {
  const el = $("#full");
  const d = engine.duration, t = engine.currentTime;
  const a = $(".fs-times .a", el), b = $(".fs-times .b", el);
  if (!a) return;
  drawWave(force); // reads its canvas size first, before the text below dirties layout
  setText(a, fmt(ui.waveDrag ?? t));
  setText(b, "-" + fmt(d - (ui.waveDrag ?? t)));
  if (sliders.fsseek && ui.waveDrag == null && $(".slider.fsseek", el)) sliders.fsseek.paint(d ? t / d : 0);
  // lyrics
  const ly = ui.lyricsParsed;
  const box = $(".lyrics", el);
  if (ui.fullMode === "lyrics" && ly?.synced && box) {
    const idx = activeLine(ly, t - S.settings.lyricsDelay);
    if (idx !== ui.lastLine || force) {
      ui.lastLine = idx;
      $$(".ly", box).forEach((p, i) => {
        p.classList.toggle("on", i === idx);
        p.classList.toggle("done", i < idx);
        p.style.setProperty("--blur", Math.min(Math.abs(i - Math.max(idx, 0)) * 0.7, 3) + "px");
      });
      const on = $(".ly.on", box) || $(".ly", box);
      if (on && Date.now() - ui.userScrolledLyrics > 2500) {
        box.scrollTo({ top: on.offsetTop - box.clientHeight * 0.32, behavior: force ? "auto" : "smooth" });
      }
    }
    const g = idx >= 0 && ly.lines[idx].gap ? ly.lines[idx] : null;
    if (g) {
      const end = ly.lines[idx + 1]?.t ?? d;
      const f = Math.max(0, Math.min(1, (t - S.settings.lyricsDelay - g.t) / Math.max(0.5, end - g.t)));
      $$(".ly.on .dots i", box).forEach((dot, k) => (dot.style.opacity = (0.28 + 0.72 * Math.max(0, Math.min(1, f * 3 - k))).toFixed(2)));
    }
  }
}

function bindWave(wave) {
  const canvas = $("canvas", wave);
  const pos = (e) => clamp((e.clientX - wave.getBoundingClientRect().left) / wave.clientWidth, 0, 1);
  wave.addEventListener("pointermove", (e) => { ui.waveHover = pos(e); if (ui.waveDragging) ui.waveDrag = pos(e) * engine.duration; drawWave(true); });
  wave.addEventListener("pointerleave", () => { ui.waveHover = null; drawWave(true); });
  wave.addEventListener("pointerdown", (e) => { wave.setPointerCapture(e.pointerId); ui.waveDragging = true; ui.waveDrag = pos(e) * engine.duration; drawWave(true); });
  wave.addEventListener("pointerup", (e) => { if (!ui.waveDragging) return; ui.waveDragging = false; engine.seek(pos(e) * engine.duration); ui.waveDrag = null; });
  ui.waveCanvas = canvas;
  ui.waveKey = null;
}

function drawWave() {
  const c = ui.waveCanvas;
  const t = curTrack();
  if (!c || !t || !c.isConnected) return;
  const dpr = devicePixelRatio || 1;
  const w = c.clientWidth, h = c.clientHeight;
  if (c.width !== w * dpr) { c.width = w * dpr; c.height = h * dpr; ui.waveKey = null; }
  const ctx = c.getContext("2d");
  if (ui.wavePeaksFor !== t.id) {
    const raw = t.peaks || Array(120).fill(0.5);
    // stretch the contrast: loud masters have nearly flat RMS
    const sorted = raw.filter((p) => p > 0.02).sort((a, b) => a - b);
    const lo = sorted[Math.floor(sorted.length * 0.05)] ?? 0, hi = sorted[sorted.length - 1] ?? 1;
    ui.wavePeaks = raw.map((p) => (p <= 0.02 ? 0 : 0.18 + 0.82 * clamp((p - lo) / (hi - lo || 1), 0, 1) ** 1.4));
    ui.wavePeaksFor = t.id;
  }
  const peaks = ui.wavePeaks;
  const n = Math.min(peaks.length, Math.floor(w / 3.2));
  const bw = w / n;
  const prog = (ui.waveDrag ?? engine.currentTime) / (engine.duration || 1);
  const key = `${t.id}|${w}|${Math.floor(prog * n)}|${ui.waveHover == null ? -1 : Math.floor(ui.waveHover * n)}`;
  if (key === ui.waveKey) return;
  ui.waveKey = key;
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, w, h);
  for (let i = 0; i < n; i++) {
    const p = peaks[Math.floor((i / n) * peaks.length)];
    const v = Math.max(0.06, p);
    const bh = v * h;
    const x = i * bw;
    const frac = i / n;
    ctx.fillStyle = frac <= prog ? "#fff" : ui.waveHover != null && frac <= ui.waveHover ? "#ffffff80" : "#ffffff40";
    ctx.beginPath();
    ctx.roundRect(x + 0.6, (h - bh) / 2, Math.max(1, bw - 1.4), bh, 1.5);
    ctx.fill();
  }
}

let vizRunning = false;
function startViz() {
  if (vizRunning) return;
  vizRunning = true;
  const data = new Uint8Array(1024);
  const loop = () => {
    const c = $("#full .viz");
    if (!ui.fullOpen || !c || !S.settings.visualizer || c.style.display === "none" || engine.paused || document.hidden || ui.fsHideUI) { vizRunning = false; return; }
    requestAnimationFrame(loop);
    const f = engine.frequencies(data);
    const dpr = devicePixelRatio || 1;
    const w = c.clientWidth, h = c.clientHeight;
    if (c.width !== w * dpr) { c.width = w * dpr; c.height = h * dpr; }
    const ctx = c.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);
    if (!f) return;
    const bars = 96;
    const bw = w / bars;
    const g = ctx.createLinearGradient(0, h, 0, 0);
    g.addColorStop(0, "#ffffffaa");
    g.addColorStop(1, "#ffffff00");
    ctx.fillStyle = g;
    for (let i = 0; i < bars; i++) {
      // log-spaced bins
      const lo = Math.floor(Math.pow(i / bars, 2) * 600) + 1;
      const hi = Math.floor(Math.pow((i + 1) / bars, 2) * 600) + 2;
      let m = 0;
      for (let k = lo; k < hi; k++) m = Math.max(m, f[k]);
      const bh = (m / 255) ** 1.6 * h;
      ctx.fillRect(i * bw + 1, h - bh, bw - 2, bh);
    }
  };
  loop();
}

/* ------------------------------------------------------------------ menus */
function openMenu(x, y, items, head = "") {
  const m = $("#menu");
  const html = (list) => list.map((it) => {
    if (typeof it === "string") return '<div class="msep"></div>';
    if (it.html) return it.html;
    return `<div class="mi ${it.danger ? "danger" : ""}" role="menuitem" tabindex="-1" data-mi="${it.id}">${it.icon ? icon(it.icon) : '<span class="ic"></span>'}<span class="grow">${esc(it.label)}</span>${it.sub ? icon("chevRight") + `<div class="sub-menu">${html(it.sub)}</div>` : ""}</div>`;
  }).join("");
  const actions = new Map();
  const isItem = (it) => it && typeof it === "object" && !it.html;
  const collect = (list) => list.forEach((it) => { if (isItem(it)) { actions.set(it.id, it); if (it.sub) collect(it.sub); } });
  let n = 0;
  const tag = (list) => list.forEach((it) => { if (isItem(it)) { it.id = "m" + n++; if (it.sub) tag(it.sub); } });
  tag(items);
  collect(items);
  m.innerHTML = (isMobile() ? head : "") + html(items);
  m.classList.add("open");
  if (isMobile()) { m.style.left = m.style.top = ""; return bindMenuClick(m, actions, html, items, head); }
  const r = m.getBoundingClientRect();
  const left = clamp(x, 8, innerWidth - r.width - 8);
  const top = clamp(y, 8, innerHeight - r.height - 8);
  m.style.left = left + "px";
  m.style.top = top + "px";
  if (left + r.width + 230 > innerWidth) $$(".sub-menu", m).forEach((s) => s.classList.add("left"));
  bindMenuClick(m, actions, html, items, head);
}

function bindMenuClick(m, actions, html, items, head) {
  m.onclick = (e) => {
    const b = e.target.closest("[data-mi]");
    if (!b) return;
    const it = actions.get(b.dataset.mi);
    if (it?.sub) {
      if (!isMobile()) return;
      m.innerHTML = `<button class="mi" data-back>${icon("chevLeft")}<span class="grow">${esc(it.label)}</span></button><div class="msep"></div>${html(it.sub)}`;
      $("[data-back]", m).onclick = (ev) => { ev.stopPropagation(); m.innerHTML = head + html(items); };
      return;
    }
    closeMenu();
    it?.run?.();
  };
}
function closeMenu() { $("#menu").classList.remove("open"); }

function trackMenu(ids, x, y, { ctx } = {}) {
  ids = [].concat(ids);
  const t = byId.get(ids[0]);
  if (!t) return;
  const liked = ids.every(isLiked);
  const c = coll(ctx);
  const inPlaylist = c?.type === "playlist" ? c.playlist : null;
  const items = [
    { label: "Add to playlist", icon: "plus", sub: [
      { label: "New playlist", icon: "plus", run: () => { const p = createPlaylist(null, ids); toast(`Added to ${p.name}`); refreshAll(); go(`#/playlist/${p.id}`); } },
      ...(S.playlists.length ? ["-"] : []),
      ...S.playlists.map((p) => ({ label: p.name, run: () => addToPlaylist(p.id, ids) })),
    ] },
    inPlaylist ? { label: "Remove from this playlist", icon: "trash", run: () => removeFromPlaylist(inPlaylist.id, ids) } : null,
    { label: liked ? "Remove from your Liked Songs" : "Save to your Liked Songs", icon: liked ? "checkCircle" : "plusCircle", run: () => toggleLike(ids) },
    ids.some((id) => Q.userQueue.includes(id)) ? { label: "Remove from queue", icon: "trash", run: () => { Q.userQueue = Q.userQueue.filter((id) => !ids.includes(id)); saveSession(); renderRight(); toast("Removed from queue"); } } : null,
    ids.some(isDownloaded) ? { label: "Remove download", icon: "trash", run: () => removeDownloads(ids.filter(isDownloaded)) } : null,
    { label: "Add to queue", icon: "queue", run: () => addToQueue(ids) },
    { label: "Play next", icon: "next", run: () => playNext(ids) },
    /^rec:(because:|discover$|forgotten$)/.test(ctx || "") ? { label: "Not interested", icon: "close", run: () => {
      dismiss(ids); refreshAll(); toast(ids.length > 1 ? `You won't see these ${ids.length} songs in suggestions` : `You won't see ${t.title} in suggestions`);
    } } : null,
    "-",
    ...(ids.length === 1 ? [
      { label: "Start station", icon: "radio", run: () => { playContext("radio:track:" + t.id); toast("Starting a station from this song"); } },
      { label: "Go to artist", icon: "user", run: () => go(`#/artist/${enc(t.artist)}`) },
      { label: "Go to album", icon: "note", run: () => go(`#/album/${enc(t.album)}`) },
      { label: "View credits", icon: "list", run: () => showCredits(t) },
      isAdmin() ? { label: lyricsFor(t) ? "Edit lyrics" : "Add lyrics", icon: "mic", run: () => editLyrics(t.id) } : null,
      "-",
      { label: "Copy song name", icon: "edit", run: () => navigator.clipboard?.writeText(`${t.title} — ${artistsOf(t).join(", ")}`).then(() => toast("Copied")) },
    ] : []),
    ...(ids.length === 1 && byId.get(ids[0])?.imported ? [{ label: "Edit details", icon: "edit", run: () => editDetailsModal(ids[0]) }] : []),
    ...(ids.every((id) => byId.get(id)?.imported) ? ["-", { label: ids.length > 1 ? `Remove ${ids.length} imported songs` : "Remove from library", icon: "trash", danger: true, run: () => removeImported(ids) }] : []),
    ...(isAdmin() && ids.every((id) => !byId.get(id)?.imported && !byId.get(id)?.device) ? ["-", { label: ids.length > 1 ? `Remove ${ids.length} songs for everyone` : "Remove song for everyone", icon: "trash", danger: true, run: () => hideForEveryone(ids) }] : []),
  ].filter(Boolean);
  const head = `<div class="sheet-head"><img src="${trackArt(t).url}" alt=""><div><b>${esc(ids.length > 1 ? `${ids.length} songs` : t.title)}</b><small>${esc(ids.length > 1 ? "Selected" : artistsOf(t).join(", "))}</small></div></div><div class="msep"></div>`;
  openMenu(x, y, items, head);
}

/** "Make public" / "Make private" for one of your playlists. */
function publicItem(p) {
  const on = social.mine().playlists.includes(p.id);
  return { label: on ? "Make private" : "Make public", icon: on ? "close" : "user", run: () => people.setListPublic(p, !on, () => account.saveNow(() => account.pick(S))) };
}

function collMenu(key, x, y) {
  const c = coll(key);
  if (!c) return;
  const ids = c.ids;
  const items = [
    { label: "Add to queue", icon: "queue", run: () => addToQueue(ids) },
    { label: "Play next", icon: "next", run: () => playNext(ids) },
    { label: "Shuffle play", icon: "shuffle", run: () => playContext(key, null, { shuffle: true }) },
    "-",
    { label: "Add to playlist", icon: "plus", sub: [
      { label: "New playlist", icon: "plus", run: () => { const p = createPlaylist(c.type === "playlist" ? c.name + " (copy)" : c.name, ids); refreshAll(); go(`#/playlist/${p.id}`); } },
      ...(S.playlists.length ? ["-"] : []),
      ...S.playlists.filter((p) => "playlist:" + p.id !== key).map((p) => ({ label: p.name, run: () => addToPlaylist(p.id, ids) })),
    ] },
  ];
  if (c.type === "playlist") {
    items.push("-",
      { label: "Change cover", icon: "upload", run: () => choosePlaylistImage(c.playlist.id) },
      ...(c.playlist.image ? [{ label: "Remove cover", icon: "close", run: () => { delete c.playlist.image; delete c.playlist.color; save(); refreshAll(); } }] : []),
      { label: c.playlist.pinned ? "Remove from Favorites" : "Add to Favorites", icon: "pin", run: () => { c.playlist.pinned = !c.playlist.pinned; save(); refreshAll(); toast(c.playlist.pinned ? "Added to Favorites" : "Removed from Favorites"); } },
      ...(social.mine() ? [publicItem(c.playlist)] : []),
      { label: "Rename", icon: "edit", run: () => { go(c.href); setTimeout(() => { const h = $(".hero h1"); if (h) { h.focus(); document.getSelection().selectAllChildren(h); } }, 50); } },
      { label: "Delete", icon: "trash", danger: true, run: () => confirmModal(`Delete from Your Library?`, `This will delete <b>${esc(c.name)}</b> from Your Library.`, "Delete", () => deletePlaylist(c.playlist.id)) });
  }
  if (c.type === "artist") { const more = artistPages.menuItems(c.name); if (more.length) items.push("-", ...more); }
  if (c.type === "album") items.push("-", { label: "Go to artist", icon: "user", run: () => go(`#/artist/${enc(c.owner)}`) });
  if (c.type === "rec" && key !== "rec:mix") items.push("-", { label: "Not interested", icon: "close", run: () => hideShelf(key.slice(4), c.name) });
  const rm = [];
  if ((c.type === "album" || c.type === "artist") && libraryItems().some((it) => it.key === key)) {
    rm.push({ label: "Remove from Your Library", icon: "trash", run: () => removeFromLibrary(key) });
  }
  if (S.recents.some((r) => r.key === key)) {
    rm.push({ label: "Remove from recently played", icon: "trash", run: () => { S.recents = S.recents.filter((r) => r.key !== key); save(); refreshAll(); toast("Removed from recently played"); } });
  }
  if (key === "liked" && ids.length) {
    rm.push({ label: "Clear Liked Songs", icon: "trash", danger: true, run: () => confirmModal("Clear Liked Songs?", `This removes all <b>${ids.length}</b> songs from your Liked Songs.`, "Clear", () => { S.liked = []; save(); refreshAll(); toast("Liked Songs cleared"); }) });
  }
  if (ids.some(isDownloaded)) rm.push({ label: "Remove download", icon: "trash", run: () => removeDownloads(ids.filter(isDownloaded)) });
  if (rm.length) items.push("-", ...rm);
  openMenu(x, y, items, `<div class="sheet-head"><img src="${c.art.url}" alt="" style="${c.type === "artist" ? "border-radius:50%" : ""}"><div><b>${esc(c.name)}</b><small>${esc(c.sub || c.kind)}</small></div></div><div class="msep"></div>`);
}

/* ------------------------------------------------------------------ removing things */
/** Take an album or artist out of Your Library; it comes back if you play or like something from it. */
function removeFromLibrary(key) {
  S.libRemoved = { ...(S.libRemoved || {}), [key]: new Date().toISOString() };
  S.recents = S.recents.filter((r) => r.key !== key);
  save();
  refreshAll();
  toast("Removed from Your Library");
}

/** Admin only: take songs off Nocturne for everyone (they can be put back from the account page). */
function hideForEveryone(ids) {
  if (!isAdmin()) return toast("Only the admin can remove songs");
  const names = ids.map((id) => byId.get(id)?.title).filter(Boolean);
  confirmModal(ids.length > 1 ? `Remove ${ids.length} songs for everyone?` : "Remove this song for everyone?",
    `<b>${esc(names.slice(0, 3).join(", "))}${names.length > 3 ? "…" : ""}</b> will disappear from Nocturne for every listener. You can put ${ids.length > 1 ? "them" : "it"} back from your account page.`,
    "Remove", async () => {
      try {
        for (const id of ids) await account.hideSong(catalog, id);
        applyHidden();
        refreshAll();
        toast(ids.length > 1 ? "Songs removed" : "Song removed");
      } catch (e) { toast(e.message); }
    });
}

/** Drop songs the admin removed from what this device shows (and keep them aside for the admin's list). */
function applyHidden() {
  const hide = new Set(catalog.hidden || []);
  const all = [...tracks, ...hiddenTracks];
  tracks = all.filter((t) => !hide.has(t.id));
  hiddenTracks = all.filter((t) => hide.has(t.id));
  byId.clear();
  tracks.forEach((t) => byId.set(t.id, t));
  if (Q.current && hide.has(Q.current)) { if (!engine.paused) engine.pause(); }
  Q.userQueue = Q.userQueue.filter((id) => !hide.has(id));
}

/* ------------------------------------------------------------------ account */
// Each account has its own library; the one you had before signing in (the guest library) is
// put aside and comes back when you sign out. "nocturne.owner" says whose library S holds.
const GUEST_KEY = "nocturne.guest", OWNER_KEY = "nocturne.owner";
const owner = () => localStorage.getItem(OWNER_KEY) || "";
const setOwner = (name) => (name ? localStorage.setItem(OWNER_KEY, name) : localStorage.removeItem(OWNER_KEY));

/** Replace the library on screen with `data` (an account's, the guest's, or null for empty). */
function applySynced(data) {
  const d = store.defaults();
  for (const k of account.SYNCED) {
    if (k === "settings") continue;
    S[k] = data?.[k] ?? d[k];
  }
  const cur = S.settings, dev = { volume: cur.volume, sidebarCollapsed: cur.sidebarCollapsed, rightPanel: cur.rightPanel };
  S.settings = { ...d.settings, ...(data?.settings || {}), ...dev };
  S.settings.glass = { ...d.settings.glass, ...(data?.settings?.glass || {}) };
  lastSynced = JSON.stringify(account.pick(S));
  store.save(S);
  const st = S.settings;
  engine.setSoundCheck(st.soundCheck);
  engine.setSpeed(st.speed);
  engine.setEQ(st.eqGains, st.eqEnabled);
  engine.crossfadeSeconds = st.crossfade;
  engine.setPitch(st.pitch);
  engine.setReverb(st.reverb);
  applyAccent();
  applyGlass();
}

/** Signing in: keep the guest library aside and start from an empty one (the account's arrives next). */
function enterAccount(name) {
  if (!owner()) {
    try { localStorage.setItem(GUEST_KEY, JSON.stringify(account.pick(S))); } catch { /* quota */ }
  }
  setOwner(name);
  S.signals = {}; recsVer++; // skips belong to the listening history they came from
  applySynced(null);
}

/** Signed out (or the session ended): bring the guest library back. */
function leaveAccount({ render = true } = {}) {
  if (!owner()) return;
  setOwner("");
  let guest = null;
  try { guest = JSON.parse(localStorage.getItem(GUEST_KEY) || "null"); } catch { guest = null; }
  S.signals = {}; recsVer++;
  applySynced(guest);
  if (render) afterSwitch();
}

function afterSwitch() {
  setUserName();
  if (/^#\/(playlist|liked|library|stats|recap)/.test(location.hash)) go("#/");
  refreshAll();
  renderTop();
  if (ui.fullOpen) renderFullSide();
}

function setUserName() {
  const u = account.currentUser();
  USER = u ? u.username : ui.defaultUser || "You";
}

/** Sign-in state, the shared catalog and your synced library, brought up to date. */
async function syncAccount({ quiet = true } = {}) {
  const before = JSON.stringify([catalog.hidden, Object.keys(catalog.lyrics || {}).length]);
  catalog = await account.catalog();
  if (JSON.stringify([catalog.hidden, Object.keys(catalog.lyrics || {}).length]) !== before) applyHidden();
  if (account.signedIn()) {
    await account.refresh();
    if (account.signedIn()) {
      try {
        const data = await account.pull(account.pick(S));
        if (data) applySynced(data);
        else lastSynced = JSON.stringify(account.pick(S));
      } catch (e) { if (!quiet) toast(e.message); }
      social.loadMine();
      artistPages.preload();
      social.sendPlays();
    }
  }
  setUserName();
  refreshAll();
  renderTop();
  if (ui.fullOpen) renderFullSide();
}

function accountModal() {
  const u = account.currentUser();
  if (!u) return signInModal();
  const st = S.settings;
  const hiddenList = isAdmin() ? hiddenTracks : [];
  const edits = Object.keys(catalog.lyrics || {}).length;
  const m = modal(`<div class="modal-head"><h2>Account</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <div class="acct-card"><span class="avatar big">${avatarInner()}</span><div><b>${esc(u.username)}</b>${u.admin ? '<span class="badge">Admin</span>' : ""}<small>${account.isDirty() ? "Saving your library…" : "Your library is saved to your account"}</small></div></div>
    <div class="row"><div class="lbl"><b>Profile</b><small>${social.mine()?.public ? `Public${social.mine().showLikes ? ", with your liked songs" : ". Your liked songs are hidden"}` : "Private. Only you can see it"}</small></div><span class="row-btns"><button class="pill-btn ghost" data-a="view-profile">View</button><button class="pill-btn" data-a="edit-profile">Edit</button></span></div>
    <div class="row"><div class="lbl"><b>Your stats</b><small>Minutes, top songs and artists, streaks and recaps</small></div><button class="pill-btn ghost" data-a="stats">Open ${icon("chevRight")}</button></div>
    ${artistPages.accountRows()}
    <div class="row"><div class="lbl"><b>Sound &amp; playback</b><small>Crossfade, EQ, sleep timer, look</small></div><button class="pill-btn ghost" data-a="settings">Open ${icon("chevRight")}</button></div>
    <div class="row"><div class="lbl"><b>Password</b></div><button class="pill-btn ghost" data-a="password">Change</button></div>
    <div class="row"><div class="lbl"><b>Switch account</b><small>Sign in as someone else</small></div><button class="pill-btn ghost" data-a="switch">Switch</button></div>
    <div class="row"><div class="lbl"><b>Sign out</b><small>Your library stays in your account and leaves this device</small></div><button class="pill-btn ghost" data-a="signout">Sign out</button></div>
    ${u.admin ? `<h3>Admin</h3>
    ${artistPages.adminRow()}
    <div class="row"><div class="lbl"><b>Lyrics you've changed</b><small>${edits ? plural(edits, "song") + " use your edited lyrics" : "None yet. Use Edit lyrics on any song"}</small></div></div>
    <div class="row"><div class="lbl"><b>Removed songs</b><small>${hiddenList.length ? "Hidden from everyone" : "None"}</small></div></div>
    ${hiddenList.map((t) => `<div class="row sub"><div class="lbl"><b>${esc(t.title)}</b><small>${esc(t.artist)}</small></div><button class="pill-btn ghost" data-unhide="${esc(t.id)}">Put back</button></div>`).join("")}` : ""}
    <h3>Remove</h3>
    <div class="row"><div class="lbl"><b>Listening history</b><small>Play counts, recently played and skips</small></div><button class="pill-btn ghost danger" data-a="clear-history">Clear</button></div>
    <div class="row"><div class="lbl"><b>Liked Songs</b><small>${plural(S.liked.length, "song")}</small></div><button class="pill-btn ghost danger" data-a="clear-liked" ${S.liked.length ? "" : "disabled"}>Clear</button></div>
    <div class="row"><div class="lbl"><b>Playlists</b><small>${plural(S.playlists.length, "playlist")}</small></div><button class="pill-btn ghost danger" data-a="clear-playlists" ${S.playlists.length ? "" : "disabled"}>Delete all</button></div>
    <div class="row"><div class="lbl"><b>Downloads</b><small>${plural(S.downloads.length, "song")} on this device</small></div><button class="pill-btn ghost danger" data-a="clear-downloads" ${S.downloads.length ? "" : "disabled"}>Remove all</button></div>
    <div class="row"><div class="lbl"><b>Settings</b><small>Sound, EQ, effects and look back to default</small></div><button class="pill-btn ghost danger" data-a="reset-settings">Reset</button></div>
    <div class="row"><div class="lbl"><b>Delete account</b><small>Removes your account and everything saved in it</small></div><button class="pill-btn ghost danger" data-a="delete">Delete</button></div>`, { wide: true });
  const el = m.el;
  const ask = (title, text, btn, fn) => { m.close(); confirmModal(title, text, btn, fn); };
  el.addEventListener("click", async (e) => {
    const un = e.target.closest("[data-unhide]");
    if (un) {
      try { await account.unhideSong(catalog, un.dataset.unhide); applyHidden(); refreshAll(); toast("Song is back"); m.close(); accountModal(); }
      catch (err) { toast(err.message); }
      return;
    }
    const to = e.target.closest("[data-go]");
    if (to) { m.close(); go(to.dataset.go); return; }
    const b = e.target.closest("[data-a]");
    if (!b) return;
    switch (b.dataset.a) {
      case "settings": m.close(); settingsModal(); return;
      case "view-profile": m.close(); go("#/u/" + u.username); return;
      case "edit-profile": m.close(); people.editProfile(); return;
      case "stats": m.close(); go("#/stats"); return;
      case "password": m.close(); passwordModal(); return;
      case "switch": m.close(); signInModal(); return;
      case "signout":
        b.disabled = true;
        await account.flush(() => account.pick(S));
        await social.sendPlays();
        await account.signOut();
        m.close();
        leaveAccount();
        toast("Signed out");
        return;
      case "clear-history":
        return ask("Clear listening history?", "Your play counts, recently played, skips and listening stats will be cleared. Total plays on songs and artists stay.", "Clear", clearHistory);
      case "clear-liked":
        return ask("Clear Liked Songs?", `This removes all <b>${S.liked.length}</b> songs from your Liked Songs.`, "Clear", () => { S.liked = []; save(); refreshAll(); toast("Liked Songs cleared"); });
      case "clear-playlists":
        return ask("Delete all playlists?", `This deletes <b>${plural(S.playlists.length, "playlist")}</b>.`, "Delete", () => { S.recents = S.recents.filter((r) => !r.key.startsWith("playlist:")); S.playlists = []; save(); go("#/"); refreshAll(); toast("Playlists deleted"); });
      case "clear-downloads":
        return ask("Remove all downloads?", "Downloaded songs will stream again instead.", "Remove", () => removeDownloads(S.downloads.slice()));
      case "reset-settings":
        return ask("Reset settings?", "Sound, EQ, effects and look go back to how they started.", "Reset", () => {
          const keep = { volume: S.settings.volume };
          applySynced({ ...account.pick(S), settings: { ...store.defaults().settings, ...keep } });
          save();
          refreshAll();
          toast("Settings reset");
        });
      case "delete": m.close(); deleteAccountModal(); return;
    }
  });
}

function signInModal(mode = "in") {
  if (!account.hasServer()) return toast("Accounts need the internet. Check your connection");
  const up = mode === "up";
  const m = modal(`<div class="modal-head"><h2>${up ? "Create account" : "Sign in"}</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <p class="hint">${up ? "Your likes, playlists and history are saved to your account and follow you to every device. What you play counts toward songs' and artists' totals. Your profile starts private." : "Sign in to get your likes, playlists and history on this device."}</p>
    <form class="acct-form" autocomplete="on">
      <label>Username<input class="field" name="username" autocomplete="username" autocapitalize="none" spellcheck="false" required minlength="3" maxlength="20"></label>
      <label>Password<input class="field" name="password" type="password" autocomplete="${up ? "new-password" : "current-password"}" required minlength="${up ? 8 : 1}"></label>
      ${up ? `<label class="code-row" hidden>Setup code<input class="field" name="code" autocomplete="off" autocapitalize="characters" spellcheck="false"><small>This username is reserved. Enter the setup code you were given.</small></label>` : ""}
      <p class="form-err" role="alert"></p>
      <button class="btn accent wide" type="submit">${up ? "Create account" : "Sign in"}</button>
    </form>
    <p class="hint center">${up ? 'Have an account? <a href="#" data-sw="in">Sign in</a>' : 'New here? <a href="#" data-sw="up">Create an account</a>'}</p>`);
  const el = m.el, form = $("form", el), err = $(".form-err", el);
  $$("input", el).forEach((i) => i.addEventListener("keydown", (e) => e.stopPropagation()));
  const name = form.elements.username;
  if (up) name.addEventListener("input", () => { $(".code-row", el).hidden = name.value.trim().toLowerCase() !== account.ADMIN; });
  setTimeout(() => name.focus(), 50);
  $("[data-sw]", el).addEventListener("click", (e) => { e.preventDefault(); m.close(); signInModal(e.target.dataset.sw); });
  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    err.textContent = "";
    const btn = $("button[type=submit]", form);
    btn.disabled = true;
    const u = name.value.trim(), p = form.elements.password.value;
    try {
      if (account.signedIn()) { await account.flush(() => account.pick(S)); await social.sendPlays(); await account.signOut(); }
      if (up) await account.signUp(u, p, form.elements.code?.value);
      else await account.signIn(u, p);
      enterAccount(account.currentUser().username);
      m.close();
      toast(up ? `Welcome, ${account.currentUser().username}` : `Signed in as ${account.currentUser().username}`);
      await syncAccount({ quiet: false });
    } catch (ex) {
      err.textContent = ex.message;
      btn.disabled = false;
    }
  });
}

function passwordModal() {
  const m = modal(`<div class="modal-head"><h2>Change password</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <form class="acct-form">
      <label>Current password<input class="field" name="old" type="password" autocomplete="current-password" required></label>
      <label>New password<input class="field" name="password" type="password" autocomplete="new-password" required minlength="8"></label>
      <p class="form-err" role="alert"></p>
      <button class="btn accent wide" type="submit">Change password</button>
    </form>
    <p class="hint">Other devices will be signed out.</p>`);
  const form = $("form", m.el), err = $(".form-err", m.el);
  $$("input", m.el).forEach((i) => i.addEventListener("keydown", (e) => e.stopPropagation()));
  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    try { await account.changePassword(form.elements.old.value, form.elements.password.value); m.close(); toast("Password changed"); }
    catch (ex) { err.textContent = ex.message; }
  });
}

function deleteAccountModal() {
  const m = modal(`<div class="modal-head"><h2>Delete account</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <p class="hint">This permanently deletes <b>${esc(account.currentUser().username)}</b> and the library saved in it. What's on this device stays here.</p>
    <form class="acct-form">
      <label>Password<input class="field" name="password" type="password" autocomplete="current-password" required></label>
      <p class="form-err" role="alert"></p>
      <button class="btn danger wide" type="submit">Delete my account</button>
    </form>`);
  const form = $("form", m.el), err = $(".form-err", m.el);
  $$("input", m.el).forEach((i) => i.addEventListener("keydown", (e) => e.stopPropagation()));
  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    try {
      await account.deleteAccount(form.elements.password.value);
      m.close();
      leaveAccount();
      toast("Account deleted");
    } catch (ex) { err.textContent = ex.message; }
  });
}

/* ------------------------------------------------------------------ modals */
function modal(html, { wide = false, onClose } = {}) {
  const root = $("#modal-root");
  root.innerHTML = `<div class="modal-back"><div class="modal ${wide ? "wide" : ""}" role="dialog" aria-modal="true">${html}</div></div>`;
  const back = $(".modal-back", root);
  const close = () => { root.innerHTML = ""; onClose?.(); document.removeEventListener("keydown", esc_); };
  const esc_ = (e) => { if (e.key === "Escape") { e.stopPropagation(); close(); } };
  document.addEventListener("keydown", esc_, true);
  back.addEventListener("pointerdown", (e) => { if (e.target === back) close(); });
  $$("[data-close]", root).forEach((b) => b.addEventListener("click", close));
  return { el: $(".modal", root), close };
}

function confirmModal(title, body, action, run) {
  const m = modal(`<div class="modal-head"><h2>${title}</h2></div><p style="color:var(--sub)">${body}</p>
    <div class="modal-foot"><button class="btn plain" data-close>Cancel</button><button class="btn accent" data-ok>${action}</button></div>`);
  $("[data-ok]", m.el).onclick = () => { m.close(); run(); };
}

function showCredits(t) {
  const rows = [
    ["Performed by", artistsOf(t).join(", ")],
    ["Album", t.album],
    ["Duration", fmt(t.duration)],
    ["Format", t.lossless ? "FLAC (lossless) + MP3" : t.imported ? "Imported file" : "MP3"],
    ["Loudness", t.lufs != null ? `${t.lufs.toFixed(1)} LUFS integrated` : "—"],
    ["Added", t.added ? new Date(t.added).toLocaleString() : "—"],
    ["Notes", t.comment || "—"],
    ...(social.song(t) ? [["Plays by everyone", social.song(t).plays.toLocaleString()], ["Likes", social.song(t).likes.toLocaleString()]] : []),
    ["Plays by you", plays(t.id).toLocaleString()],
  ];
  modal(`<div class="modal-head"><h2>Credits</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <h3 style="margin-top:0">${esc(t.title)}</h3>
    ${rows.map(([k, v]) => `<div class="row" style="border-bottom:1px solid var(--line)"><div class="lbl"><small>${k}</small><b>${esc(v)}</b></div></div>`).join("")}`);
}

/** Admin only: save lyrics for everyone. Returns true when saved. */
async function saveLyrics(id, text) {
  if (!isAdmin()) { toast("Only the admin can change lyrics"); return false; }
  try {
    await account.setLyrics(catalog, id, text);
    ui.lyFix = null;
    if (ui.fullOpen) renderFullSide();
    return true;
  } catch (e) {
    toast(e.message);
    return false;
  }
}

function editLyrics(id) {
  const t = byId.get(id);
  if (!t) return;
  if (!isAdmin()) return toast("Only the admin can change lyrics");
  const m = modal(`<div class="modal-head"><h2>Lyrics · ${esc(t.name)}</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <p class="hint">Paste plain lyrics (one line per row) or synced LRC like <code>[01:02.50] a line</code>. Then use <b>Tap to sync</b> to time each line while the song plays.</p>
    <textarea class="field" id="ly-text" spellcheck="false" placeholder="Paste lyrics here…">${esc(lyricsFor(byId.get(id)) || "")}</textarea>
    <div id="sync-ui" style="display:none"></div>
    <div class="modal-foot">
      <span class="left"><label style="cursor:pointer;text-decoration:underline">Import .lrc<input type="file" accept=".lrc,.txt,text/plain" hidden id="ly-file"></label>${catalog.lyrics?.[id] != null && t.lyrics ? ` · <a href="#" id="ly-reset" style="color:inherit" onclick="return false">Back to original</a>` : ""}</span>
      <button class="btn outline" id="ly-sync">${icon("sync")} Tap to sync</button>
      <button class="btn plain" data-close>Cancel</button>
      <button class="btn accent" id="ly-save">Save</button>
    </div>`, { wide: true, onClose: () => document.removeEventListener("keydown", syncKey, true) });
  const ta = $("#ly-text", m.el);
  ta.addEventListener("keydown", (e) => e.stopPropagation());
  $("#ly-file", m.el).addEventListener("change", async (e) => {
    const f = e.target.files[0];
    if (f) ta.value = await f.text();
  });
  $("#ly-save", m.el).onclick = async () => {
    const v = ta.value.trim();
    const btn = $("#ly-save", m.el);
    btn.disabled = true;
    // an empty box removes the lyrics for everyone (an empty override hides the built-in ones too)
    if (await saveLyrics(id, v)) { m.close(); toast(v ? "Lyrics saved for everyone" : "Lyrics removed"); }
    else btn.disabled = false;
  };
  const reset = $("#ly-reset", m.el);
  if (reset) reset.onclick = async () => {
    try { await account.resetLyrics(catalog, id); m.close(); toast("Back to the original lyrics"); if (ui.fullOpen) renderFullSide(); }
    catch (e) { toast(e.message); }
  };
  // ---- tap-to-sync
  let lines = [], stamps = [], syncing = false;
  const ui_ = $("#sync-ui", m.el);
  const draw = () => {
    ui_.innerHTML = `<div class="row"><div class="lbl"><b>Press <kbd>Space</kbd> or <b>Tap</b> as each line starts</b><small>${stamps.length}/${lines.length} timed · <kbd>Backspace</kbd> undo · now ${fmt(engine.currentTime)}</small></div>
      <div style="display:flex;gap:8px"><button class="btn outline" id="sy-back">−5s</button><button class="btn accent" id="sy-tap">Tap</button></div></div>
      <div class="sync-list">${lines.map((l, i) => `<div class="sync-line ${i < stamps.length ? "done" : i === stamps.length ? "next" : ""}"><span class="ts">${i < stamps.length ? fmt(stamps[i]) + "." + String(Math.floor((stamps[i] % 1) * 100)).padStart(2, "0") : "--:--"}</span><span>${esc(l || "♪")}</span></div>`).join("")}</div>`;
    $("#sy-tap", ui_).onclick = tap;
    $("#sy-back", ui_).onclick = () => engine.seek(engine.currentTime - 5);
    const nx = $(".sync-line.next", ui_);
    nx?.scrollIntoView({ block: "center" });
  };
  const tap = () => {
    if (stamps.length >= lines.length) return;
    stamps.push(engine.currentTime);
    if (stamps.length === lines.length) finish();
    else draw();
  };
  const finish = () => {
    const lrc = lines.map((l, i) => {
      if (i >= stamps.length) return l;
      const s = stamps[i];
      return `[${String(Math.floor(s / 60)).padStart(2, "0")}:${(s % 60).toFixed(2).padStart(5, "0")}]${l}`;
    }).join("\n");
    ta.value = lrc;
    syncing = false;
    ui_.style.display = "none";
    ta.style.display = "";
    $("#ly-sync", m.el).innerHTML = `${icon("sync")} Tap to sync`;
    toast("Synced — press Save to keep it");
  };
  function syncKey(e) {
    if (!syncing) return;
    if (e.code === "Space") { e.preventDefault(); e.stopPropagation(); tap(); }
    if (e.key === "Backspace") { e.preventDefault(); e.stopPropagation(); stamps.pop(); draw(); }
  }
  document.addEventListener("keydown", syncKey, true);
  $("#ly-sync", m.el).onclick = () => {
    if (syncing) return finish();
    const parsed = parseLyrics(ta.value);
    if (!parsed) return toast("Paste some lyrics first");
    lines = parsed.lines.map((l) => l.text);
    stamps = [];
    syncing = true;
    ta.style.display = "none";
    ui_.style.display = "";
    $("#ly-sync", m.el).innerHTML = `${icon("check")} Finish`;
    if (Q.current !== id) { const c = coll("album:" + t.album); playContext(c.key, id); }
    else { engine.seek(0); engine.play(); }
    draw();
    clearInterval(ui.syncTick);
    ui.syncTick = setInterval(() => { if (!syncing || !ui_.isConnected) return clearInterval(ui.syncTick); const s = $(".lbl small", ui_); if (s) s.innerHTML = `${stamps.length}/${lines.length} timed · <kbd>Backspace</kbd> undo · now ${fmt(engine.currentTime)}`; }, 250);
  };
}

function settingsModal() {
  const st = S.settings;
  const m = modal(`<div class="modal-head"><h2>Sound &amp; playback</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <div class="row"><div class="lbl"><b>Crossfade songs</b><small>Blend the end of one song into the next</small></div>
      <div class="range-row"><span>Off</span>${sliderHTML("xf")}<span class="xf-v" style="width:32px;color:#fff">${st.crossfade ? st.crossfade + "s" : "Off"}</span></div></div>
    <div class="row"><div class="lbl"><b>Sound Check</b><small>Play every song at the same loudness (−12 LUFS)</small></div><button class="switch ${st.soundCheck ? "on" : ""}" data-sw="soundCheck"></button></div>
    <div class="row"><div class="lbl"><b>Lossless audio</b><small>Stream the FLAC master when one exists</small></div><button class="switch ${st.lossless ? "on" : ""}" data-sw="lossless"></button></div>
    <div class="row"><div class="lbl"><b>Playback speed</b><small>Pitch is preserved</small></div><div class="seg" data-seg="speed">${[0.75, 1, 1.25, 1.5].map((v) => `<button class="${st.speed === v ? "on" : ""}" data-v="${v}">${v}×</button>`).join("")}</div></div>
    <div class="row"><div class="lbl"><b>Sleep timer</b><small>${ui.sleepAt ? "Stops at " + new Date(ui.sleepAt).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }) : ui.sleepEndOfTrack ? "Stops when this song ends" : "Off"}</small></div><div class="seg" data-seg="sleep">${[["off", "Off"], ["15", "15m"], ["30", "30m"], ["60", "1h"], ["end", "End of song"]].map(([v, l]) => `<button data-v="${v}" class="${(v === "off" && !ui.sleepAt && !ui.sleepEndOfTrack) || (v === "end" && ui.sleepEndOfTrack) ? "on" : ""}">${l}</button>`).join("")}</div></div>
    <div class="row"><div class="lbl"><b>Artwork backdrop</b><small>Blur the playing song's artwork behind the whole app</small></div><button class="switch ${st.backdrop !== false ? "on" : ""}" data-sw="backdrop"></button></div>
    <div class="row"><div class="lbl"><b>Visualizer</b><small>Spectrum bars in the full-screen player</small></div><button class="switch ${st.visualizer ? "on" : ""}" data-sw="visualizer"></button></div>
    <div class="row"><div class="lbl"><b>Accent colour</b></div><div class="swatches">${["#fa2d48", "#1ed760", "#ff9f0a", "#bf5af2", "#0a84ff", "#ffd60a", "#ffffff"].map((c) => `<button class="swatch ${st.accent === c ? "on" : ""}" data-accent="${c}" style="background:${c}" title="${c}"></button>`).join("")}</div></div>
    <div class="row"><div class="lbl"><b>Liquid glass</b><small>Material, frost, tint and refraction</small></div><button class="pill-btn ghost" data-act="glass">Customize ${icon("chevRight")}</button></div>
    <h3>Discord</h3>
    <div class="row"><div class="lbl"><b>Show what you're playing</b><small class="dc-sub"></small></div><span class="dc-act"></span></div>
    <small class="dc-err" style="display:none;color:#ff6b6b;padding:0 0 8px"></small>
    <h3>Suggestions</h3>
    <div class="row"><div class="lbl"><b>Hidden suggestions</b><small>${S.dismissed.length ? `${plural(S.dismissed.length, "suggestion")} you marked Not interested` : "Nothing hidden"}</small></div><button class="pill-btn ghost" data-act="recs-reset" ${S.dismissed.length ? "" : "disabled"}>Show again</button></div>
    <h3>Equalizer</h3>
    <div class="row" style="padding-top:0"><div class="lbl"><small>Works on everything you play. Boosts are given automatic headroom so they don't clip.</small></div><button class="switch ${st.eqEnabled ? "on" : ""}" data-sw="eqEnabled"></button></div>
    <div class="seg" data-seg="preset" style="margin-bottom:8px">${Object.keys(EQ_PRESETS).map((p) => `<button class="${st.eqPreset === p ? "on" : ""}" data-v="${p}">${p}</button>`).join("")}</div>
    <svg class="eq-curve" viewBox="0 0 500 90" preserveAspectRatio="none"></svg>
    <div class="eq ${st.eqEnabled ? "" : "off"}">${EQ_BANDS.map((f, i) => `<div class="eq-band"><span class="v">${st.eqGains[i] > 0 ? "+" : ""}${st.eqGains[i]}</span><input type="range" min="-12" max="12" step="0.5" value="${st.eqGains[i]}" data-band="${i}"><span>${f >= 1000 ? f / 1000 + "k" : f}</span></div>`).join("")}</div>`, { wide: true });
  const el = m.el;
  const dcPaint = () => {
    const u = discord.user();
    $(".dc-sub", el).textContent = u ? `Connected as ${u}. Your Discord profile shows the song while this tab is open.`
      : "Connect Discord and your profile shows \u201cListening to Nocturne\u201d with the song while this tab is open. You sign in on Discord's own page.";
    $(".dc-act", el).innerHTML = u
      ? `<button class="switch ${discord.enabled() ? "on" : ""}" data-dc="toggle"></button> <button class="pill-btn ghost" data-dc="out">Disconnect</button>`
      : `<button class="pill-btn ghost" data-dc="in">Connect</button>`;
    const err = discord.lastError(), e = $(".dc-err", el);
    e.textContent = err || ""; e.style.display = err ? "block" : "none";
  };
  dcPaint();
  discord.onChange(() => el.isConnected && dcPaint());
  $(".dc-act", el).addEventListener("click", (e) => {
    const b = e.target.closest("[data-dc]"); if (!b) return;
    if (b.dataset.dc === "in") discord.signIn();
    else if (b.dataset.dc === "out") { discord.signOut(); toast("Discord disconnected"); }
    else discord.setEnabled(!discord.enabled());
  });
  const curve = () => {
    const svg = $(".eq-curve", el);
    const g = st.eqGains;
    const pts = g.map((v, i) => [i * (500 / 9), 45 - v * 3.4]);
    let d = `M${pts[0][0]},${pts[0][1]}`;
    for (let i = 1; i < pts.length; i++) {
      const [x0, y0] = pts[i - 1], [x1, y1] = pts[i];
      const cx = (x0 + x1) / 2;
      d += ` C${cx},${y0} ${cx},${y1} ${x1},${y1}`;
    }
    svg.innerHTML = `<line x1="0" x2="500" y1="45" y2="45" stroke="#ffffff22"/><path d="${d} L500,90 L0,90 Z" fill="${st.accent}" opacity="${st.eqEnabled ? 0.18 : 0.06}"/><path d="${d}" fill="none" stroke="${st.accent}" stroke-width="2.5" opacity="${st.eqEnabled ? 1 : 0.35}" vector-effect="non-scaling-stroke"/>`;
  };
  curve();
  const xf = bindSlider($(".slider.xf", el), {
    get: () => st.crossfade / 12,
    onInput: (v) => { const s = Math.round(v * 12); $(".xf-v", el).textContent = s ? s + "s" : "Off"; },
    onCommit: (v) => { st.crossfade = Math.round(v * 12); engine.crossfadeSeconds = st.crossfade; $(".xf-v", el).textContent = st.crossfade ? st.crossfade + "s" : "Off"; xf.paint(st.crossfade / 12); save(); },
    label: (v) => Math.round(v * 12) + "s",
    step: 1 / 12,
  });
  xf.paint(st.crossfade / 12);
  $$("[data-sw]", el).forEach((b) => b.addEventListener("click", () => {
    const k = b.dataset.sw;
    st[k] = !st[k];
    b.classList.toggle("on", st[k]);
    if (k === "soundCheck") engine.setSoundCheck(st[k]);
    if (k === "lossless") { engine.setLossless(st[k]); refreshAll(); }
    if (k === "eqEnabled") { engine.setEQ(null, st[k]); $(".eq", el).classList.toggle("off", !st[k]); curve(); refreshControls(); }
    if (k === "visualizer" && ui.fullOpen) renderFull();
    if (k === "backdrop") { S.settings.backdrop = st[k]; setBackdrop(); }
    save();
  }));
  $$("[data-seg]", el).forEach((seg) => seg.addEventListener("click", (e) => {
    const b = e.target.closest("button");
    if (!b) return;
    $$("button", seg).forEach((x) => x.classList.toggle("on", x === b));
    const v = b.dataset.v;
    if (seg.dataset.seg === "speed") { st.speed = +v; engine.setSpeed(+v); }
    if (seg.dataset.seg === "sleep") {
      ui.sleepAt = null; ui.sleepEndOfTrack = false;
      if (v === "end") ui.sleepEndOfTrack = true;
      else if (v !== "off") ui.sleepAt = Date.now() + +v * 60000;
      toast(v === "off" ? "Sleep timer off" : v === "end" ? "Will stop at the end of this song" : `Sleep timer set for ${v} minutes`);
    }
    if (seg.dataset.seg === "preset") {
      st.eqPreset = v;
      st.eqGains = EQ_PRESETS[v].slice();
      if (!st.eqEnabled && v !== "Flat") { st.eqEnabled = true; $('[data-sw="eqEnabled"]', el).classList.add("on"); $(".eq", el).classList.remove("off"); }
      engine.setEQ(st.eqGains, st.eqEnabled);
      $$("[data-band]", el).forEach((r, i) => { r.value = st.eqGains[i]; r.previousElementSibling.textContent = (st.eqGains[i] > 0 ? "+" : "") + st.eqGains[i]; });
      curve();
      refreshControls();
    }
    save();
  }));
  $$("[data-band]", el).forEach((r) => r.addEventListener("input", () => {
    const i = +r.dataset.band;
    st.eqGains[i] = +r.value;
    r.previousElementSibling.textContent = (st.eqGains[i] > 0 ? "+" : "") + st.eqGains[i];
    st.eqPreset = "Custom";
    $$('[data-seg="preset"] button', el).forEach((x) => x.classList.remove("on"));
    if (!st.eqEnabled) { st.eqEnabled = true; $('[data-sw="eqEnabled"]', el).classList.add("on"); $(".eq", el).classList.remove("off"); }
    engine.setEQ(st.eqGains, true);
    curve();
    save();
  }));
  $$("[data-accent]", el).forEach((b) => b.addEventListener("click", () => {
    st.accent = b.dataset.accent;
    applyAccent();
    $$("[data-accent]", el).forEach((x) => x.classList.toggle("on", x === b));
    curve();
    save();
    refreshAll();
  }));
}

function keysModal() {
  const keys = [
    ["Play / pause", "Space"], ["Next song", "Shift →"], ["Previous song", "Shift ←"], ["Seek ±5 seconds", "← →"],
    ["Volume up / down", "↑ ↓"], ["Mute", "M"], ["Shuffle", "S"], ["Repeat", "R"], ["Like current song", "L"],
    ["Full-screen player", "F"], ["Lyrics", "Y"], ["Queue", "Q"], ["Search", "/"], ["Sound & playback", "E"],
    ["Close / back", "Esc"], ["This list", "?"],
  ];
  modal(`<div class="modal-head"><h2>Keyboard shortcuts</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <div class="keys">${keys.map(([k, v]) => `<div class="key"><span>${k}</span><span>${v.split(" ").map((x) => `<kbd>${x}</kbd>`).join("")}</span></div>`).join("")}</div>`, { wide: true });
}

/* ------------------------------------------------------------------ toast */
let toastTimer;
function toast(msg) {
  const t = $("#toast");
  t.textContent = msg;
  t.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove("show"), 2600);
}

/* ------------------------------------------------------------------ import */
async function analyse(file) {
  try {
    const buf = await file.arrayBuffer();
    const AC = window.OfflineAudioContext || window.webkitOfflineAudioContext;
    const ac = new AC(1, 44100, 44100);
    const audio = await ac.decodeAudioData(buf);
    const ch = audio.getChannelData(0);
    const bins = 160, step = Math.floor(ch.length / bins);
    const peaks = [];
    let total = 0;
    for (let i = 0; i < bins; i++) {
      let s = 0;
      for (let k = i * step; k < (i + 1) * step; k += 4) s += ch[k] * ch[k];
      const rms = Math.sqrt(s / (step / 4));
      peaks.push(rms);
      total += s;
    }
    const top = Math.max(...peaks) || 1;
    const rmsAll = Math.sqrt(total / (ch.length / 4));
    return { duration: audio.duration, peaks: peaks.map((p) => +(p / top).toFixed(3)), lufs: +(20 * Math.log10(rmsAll || 1e-9) - 0.7).toFixed(1) };
  } catch {
    return { duration: 0, peaks: null, lufs: null };
  }
}

const AUDIO_EXT = /\.(mp3|flac|wav|wave|m4a|mp4|aac|alac|ogg|oga|opus|webm)$/i;
let importing = false;

/** Add audio files to your library: reads their tags and cover, skips songs you already have. */
async function importFiles(files) {
  const list = [...files].filter((f) => AUDIO_EXT.test(f.name) || (f.type.startsWith("audio/") && !/\.(m3u8?|pls|cue)$/i.test(f.name)));
  if (!list.length) return toast("Those don't look like audio files (MP3, FLAC, WAV, M4A or OGG)");
  if (importing) return toast("Still importing. Try again in a moment");
  importing = true;
  const key = (title, artist, dur) => `${String(title).toLowerCase().trim()}|${String(artist).toLowerCase().trim()}|${Math.round(dur || 0)}`;
  const have = new Set(tracks.map((t) => key(t.title, t.artist, t.duration)));
  const haveFiles = new Set(tracks.filter((t) => t.imported).map((t) => t.fileKey));
  const added = [], dupes = [], failed = [];
  try {
    for (const [i, f] of list.entries()) {
      progressToast(`Importing ${i + 1} of ${list.length}: ${f.name}`, i / list.length);
      const fileKey = `${f.name}|${f.size}`;
      if (haveFiles.has(fileKey)) { dupes.push(f.name); continue; }
      const tags = await readTags(f).catch(() => ({}));
      const a = await analyse(f);
      if (!a.duration) { failed.push(f.name); continue; } // this browser can't decode it
      const base = f.name.replace(/\.[^.]+$/, "").replace(/^\d{1,3}[\s.\-_]+/, "");
      const [maybeArtist, maybeTitle] = base.includes(" - ") ? base.split(" - ", 2) : [null, base];
      const title = tags.title || maybeTitle.trim();
      const artist = tags.artist || tags.albumArtist || maybeArtist?.trim() || "Unknown artist";
      const k = key(title, artist, a.duration);
      if (have.has(k)) { dupes.push(f.name); continue; }
      const rec = {
        id: "imp-" + uid(), blob: f, title, artist, album: tags.album || "", picture: tags.picture || null,
        year: tags.year || "", trackNo: tags.track || 0, genre: tags.genre || "",
        ...a, added: new Date().toISOString(), fileName: f.name, fileKey,
      };
      await store.putImported(rec);
      const t = await trackFromImported(rec);
      tracks.push(t);
      byId.set(t.id, t);
      have.add(k);
      haveFiles.add(fileKey);
      added.push(t.id);
    }
  } finally {
    importing = false;
  }
  const parts = [];
  if (added.length) parts.push(`Added ${plural(added.length, "song")}`);
  if (dupes.length) parts.push(`${plural(dupes.length, "duplicate")} skipped`);
  if (failed.length) parts.push(`${plural(failed.length, "file")} this browser can't play`);
  progressToast(parts.join(" · ") || "Nothing added", null);
  if (!added.length) return;
  refreshAll();
  if (!Q.current) playContext("library", added[0]);
}

/** A toast that stays up while something runs; frac null = finished (hides after a moment). */
function progressToast(msg, frac) {
  const t = $("#toast");
  t.textContent = msg;
  t.style.setProperty("--p", frac == null ? 1 : frac);
  t.classList.toggle("progress", frac != null);
  t.classList.add("show");
  clearTimeout(toastTimer);
  if (frac == null) toastTimer = setTimeout(() => t.classList.remove("show"), 3600);
}

/** Every file inside dropped folders (where the browser lets us walk them). */
async function filesFromDrop(dt) {
  const entries = [...(dt.items || [])].map((it) => it.webkitGetAsEntry?.()).filter(Boolean);
  if (!entries.length || entries.every((e) => e.isFile)) return [...dt.files];
  const out = [];
  const walk = async (entry) => {
    if (entry.isFile) { out.push(await new Promise((res, rej) => entry.file(res, rej)).catch(() => null)); return; }
    const reader = entry.createReader();
    for (;;) {
      const batch = await new Promise((res) => reader.readEntries(res, () => res([])));
      if (!batch.length) break;
      for (const e of batch) await walk(e);
    }
  };
  for (const e of entries) await walk(e);
  return out.filter(Boolean);
}

/** Fix the title, artist, album, year or genre of a song you imported. */
async function editDetailsModal(id) {
  const t = byId.get(id);
  if (!t?.imported) return;
  const rec = await store.getImported(id);
  if (!rec) return toast("Couldn't find that file");
  const m = modal(`<div class="modal-head"><h2>Edit details</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <form class="acct-form">
      <label>Title<input class="field" name="title" required maxlength="200" value="${esc(rec.title)}"></label>
      <label>Artist<input class="field" name="artist" required maxlength="200" value="${esc(rec.artist)}"></label>
      <label>Album<input class="field" name="album" maxlength="200" value="${esc(rec.album || "")}" placeholder="Leave empty for a single"></label>
      <div class="form-pair"><label>Year<input class="field" name="year" inputmode="numeric" maxlength="4" value="${esc(rec.year || "")}"></label>
      <label>Genre<input class="field" name="genre" maxlength="60" value="${esc(rec.genre || "")}"></label></div>
      <p class="hint">From ${esc(rec.fileName || "an imported file")}. Changes stay on this device.</p>
      <button class="btn accent wide" type="submit">Save</button>
    </form>`);
  const form = $("form", m.el);
  $$("input", m.el).forEach((i) => i.addEventListener("keydown", (e) => e.stopPropagation()));
  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    const f = form.elements;
    Object.assign(rec, { title: f.title.value.trim(), artist: f.artist.value.trim(), album: f.album.value.trim(), year: f.year.value.trim(), genre: f.genre.value.trim() });
    await store.putImported(rec);
    Object.assign(t, await trackFromImported(rec, t));
    m.close();
    refreshAll();
    toast("Details saved");
  });
}

async function trackFromImported(rec, prev) {
  const feat = /\(feat\. ([^)]+)\)/.exec(rec.title);
  const t = {
    id: rec.id, title: rec.title, name: rec.title.replace(/\s*\(feat\. [^)]+\)/, ""), artist: rec.artist,
    featuring: feat ? feat[1] : null, album: rec.album || rec.title, single: !rec.album,
    duration: rec.duration || 0, src: URL.createObjectURL(rec.blob), lossless: null, lufs: rec.lufs, peaks: rec.peaks,
    added: rec.added, comment: `Imported from ${rec.fileName}`, imported: true, fileKey: rec.fileKey || `${rec.fileName}|${rec.blob?.size}`,
    year: rec.year || "", trackNo: rec.trackNo || 0, genre: rec.genre || "",
  };
  if (prev) { URL.revokeObjectURL(t.src); t.src = prev.src; if (prev.pic && rec.picture) { t.pic = prev.pic; return t; } }
  if (/\.flac$/i.test(rec.fileName || "")) t.comment += " (FLAC)";
  if (rec.picture) {
    const url = URL.createObjectURL(rec.picture);
    const { color } = await averageColor(url);
    t.pic = { url, color };
  }
  return t;
}

async function removeImported(ids) {
  for (const id of ids) {
    await store.deleteImported(id);
    const t = byId.get(id);
    if (t) URL.revokeObjectURL(t.src);
    byId.delete(id);
  }
  tracks = tracks.filter((t) => byId.has(t.id));
  Q.userQueue = Q.userQueue.filter((id) => byId.has(id));
  toast(`Removed ${plural(ids.length, "song")}`);
  refreshAll();
}

/* ------------------------------------------------------------------ events */
function selectRow(row, e) {
  const container = row.closest(".tracks");
  const rows = $$(".trow[data-tid]", container);
  const id = row.dataset.tid;
  if (e.shiftKey && ui.lastSel) {
    const a = rows.findIndex((r) => r.dataset.tid === ui.lastSel);
    const b = rows.indexOf(row);
    if (a >= 0) { const [lo, hi] = a < b ? [a, b] : [b, a]; rows.slice(lo, hi + 1).forEach((r) => ui.selected.add(r.dataset.tid)); }
  } else if (e.metaKey || e.ctrlKey) {
    ui.selected.has(id) ? ui.selected.delete(id) : ui.selected.add(id);
    ui.lastSel = id;
  } else {
    ui.selected = new Set([id]);
    ui.lastSel = id;
  }
  $$(".trow[data-tid]").forEach((r) => r.classList.toggle("sel", ui.selected.has(r.dataset.tid)));
}

function playRow(row) {
  const id = row.dataset.tid, ctx = row.dataset.ctx;
  if (Q.current === id && (Q.ctxKey === ctx || !ctx)) return engine.toggle();
  playContext(ctx || "album:" + byId.get(id).album, id);
}

document.addEventListener("click", (e) => {
  if (ui.fsHideUI && e.target.closest("#full")) { e.preventDefault(); e.stopPropagation(); setFsHideUI(false); return; }
  if (!e.target.closest("#menu")) closeMenu();
  const a = e.target.closest("[data-act]");
  const act = a?.dataset.act;
  if (act) {
    e.preventDefault();
    e.stopPropagation();
    if (people.act(act, a) || artistPages.act(act, a)) return;
    const r = a.getBoundingClientRect();
    switch (act) {
      case "back": history.back(); return;
      case "m-back": navDepth > 1 ? history.back() : go("#/"); return;
      case "tab": go(a.dataset.href); return;
      case "fwd": history.forward(); return;
      case "home": go("#/"); return;
      case "import": if (isAdmin()) $("#file-input").click(); else toast("Only the admin can add songs"); return;
      case "account": accountModal(); return;
      case "settings": settingsModal(); return;
      case "keys": keysModal(); return;
      case "toggle": engine.toggle(); return;
      case "next": next(); return;
      case "prev": prev(); return;
      case "shuffle": setShuffle(!Q.shuffle); return;
      case "repeat": cycleRepeat(); return;
      case "mute": engine.setMuted(!engine.muted && engine.volume > 0); if (engine.volume === 0) engine.setVolume(0.5); return;
      case "toggle-remaining": ui.showRemaining = !ui.showRemaining; refreshTime(); return;
      case "toggle-lossless": S.settings.lossless = !S.settings.lossless; engine.setLossless(S.settings.lossless); save(); toast(S.settings.lossless ? "Lossless on — playing FLAC" : "Lossless off — playing MP3"); refreshAll(); return;
      case "toggle-right":
        if (S.settings.rightPanel && ui.rightMode === "now") S.settings.rightPanel = false;
        else { S.settings.rightPanel = true; ui.rightMode = "now"; }
        save(); renderRight(); refreshControls(); return;
      case "open-queue":
        if (S.settings.rightPanel && ui.rightMode === "queue" && a.closest("#bar")) S.settings.rightPanel = false;
        else { S.settings.rightPanel = true; ui.rightMode = "queue"; }
        save(); renderRight(); refreshControls(); return;
      case "right-close": S.settings.rightPanel = false; save(); renderRight(); refreshControls(); return;
      case "lyrics": ui.fullOpen && ui.fullMode === "lyrics" ? closeFull() : openFull("lyrics"); return;
      case "open-full": openFull(); return;
      case "close-full": closeFull(); return;
      case "fs-mode": ui.fullMode = ui.fullMode === a.dataset.v ? "none" : a.dataset.v; renderFull(); refreshControls(); return;
      case "fs-viz": S.settings.visualizer = !S.settings.visualizer; save(); renderFull(); return;
      case "fs-hide-ui": setFsHideUI(!ui.fsHideUI); return;
      case "fs-native": document.fullscreenElement ? document.exitFullscreen() : $("#full").requestFullscreen?.(); setTimeout(renderFull, 200); return;
      case "edit-lyrics": editLyrics(a.dataset.tid); return;
      case "ly-fix": if (!isAdmin()) return toast("Only the admin can change lyrics"); ui.lyFix = a.dataset.tid; renderFullSide(); return;
      case "like": toggleLike(a.dataset.tid); return;
      case "like-all": { const c = coll(a.dataset.ctx); toggleLike(c.ids); return; }
      case "play-ctx": {
        const key = a.dataset.ctx;
        if (Q.ctxKey === key && Q.current) engine.toggle();
        else playContext(key);
        return;
      }
      case "shuffle-ctx": {
        const key = a.dataset.ctx;
        if (Q.ctxKey === key) setShuffle(!Q.shuffle);
        else { Q.shuffle = !Q.shuffle; refreshControls(); }
        a.classList.toggle("on", Q.shuffle);
        return;
      }
      case "play-track": playContext(a.dataset.ctx, a.dataset.tid); return;
      case "track-menu": {
        const row = a.closest(".trow");
        const ids = row && ui.selected.has(row.dataset.tid) ? [...ui.selected] : [a.dataset.tid];
        trackMenu(ids, r.left, r.bottom + 4, { ctx: row?.dataset.ctx });
        return;
      }
      case "coll-menu": collMenu(a.dataset.ctx, r.left, r.bottom + 4); return;
      case "create-menu":
        openMenu(r.left, r.bottom + 6, [
          { label: "Playlist", icon: "note", run: () => { const p = createPlaylist(); refreshAll(); go(`#/playlist/${p.id}`); setTimeout(() => { const h = $(".hero h1"); h?.focus(); document.getSelection().selectAllChildren(h); }, 60); } },
          ...(isAdmin() ? [{ label: "Import music files", icon: "upload", run: () => $("#file-input").click() },
            { label: "Import a folder", icon: "upload", run: () => $("#folder-input").click() }] : []),
        ]);
        return;
      case "new-playlist": { const p = createPlaylist(); refreshAll(); go(`#/playlist/${p.id}`); return; }
      case "pl-add": addToPlaylist(a.dataset.pid, [a.dataset.tid]); return;
      case "lib-filter": S.settings.libraryFilter = S.settings.libraryFilter === a.dataset.v ? "all" : a.dataset.v; save(); renderSidebar(); return;
      case "lib-search": ui.libSearchOpen = !ui.libSearchOpen; ui.focusLibSearch = ui.libSearchOpen; if (!ui.libSearchOpen) ui.libTerm = ""; renderSidebar(); return;
      case "search-forget":
        localStorage.setItem(SEARCHES_KEY, JSON.stringify(recentSearches().filter((x) => x !== a.dataset.q)));
        renderView(false);
        return;
      case "search-clear-all": localStorage.removeItem(SEARCHES_KEY); renderView(false); return;
      case "page-sort":
        if (a.dataset.page === "albums") ui.albumSort = a.dataset.v; else ui.artistSort = a.dataset.v;
        renderView(false);
        return;
      case "clear-history":
        confirmModal("Clear listening history?", "Your play counts, recently played, skips and listening stats will be cleared. Total plays on songs and artists stay.", "Clear", clearHistory);
        return;
      case "rec-dismiss": hideShelf(a.dataset.key, a.dataset.title); return;
      case "recs-reset": {
        S.dismissed = []; recsVer++; save(); refreshAll();
        a.disabled = true;
        const small = a.closest(".row")?.querySelector("small");
        if (small) small.textContent = "Nothing hidden";
        toast("Hidden suggestions are back on Home");
        return;
      }
      case "pl-cover": choosePlaylistImage(a.dataset.pid); return;
      case "lib-sort":
        openMenu(r.left, r.bottom + 4, [
          { html: '<div style="padding:8px 12px;color:var(--sub);font-size:12px;font-weight:700">Sort by</div>' },
          ...[["recents", "Recents"], ["alpha", "Alphabetical"], ["creator", "Creator"]].map(([v, l]) => ({ label: l, icon: S.settings.librarySort === v ? "check" : null, run: () => { S.settings.librarySort = v; save(); renderSidebar(); } })),
        ]);
        return;
      case "collapse-side": S.settings.sidebarCollapsed = !S.settings.sidebarCollapsed; save(); renderSidebar(); return;
      case "clear-queue": Q.userQueue = []; renderRight(); toast("Queue cleared"); return;
      case "uq-remove": Q.userQueue.splice(+a.dataset.uq, 1); renderRight(); if (ui.fullOpen) renderFullSide(); return;
      case "jump": jumpTo(a); return;
      case "credits": showCredits(byId.get(a.dataset.tid)); return;
      case "music-permission": android?.requestMusicPermission(); return;
      case "start-radio": playContext("radio:track:" + a.dataset.tid); toast("Starting a station from this song"); return;
      case "download-ctx": { const c = coll(a.dataset.ctx); downloadIds(c.ids, c.name); return; }
      case "undownload-ctx": removeDownloads(coll(a.dataset.ctx).ids); return;
      case "download-track": downloadIds([a.dataset.tid], byId.get(a.dataset.tid).title); return;
      case "undownload-track": removeDownloads([a.dataset.tid]); return;
      case "fav-artist": {
        const n = a.dataset.v, on = !S.favArtists.includes(n);
        S.favArtists = on ? [...S.favArtists, n] : S.favArtists.filter((x) => x !== n);
        save(); toast(on ? `Following ${n}` : `Unfollowed ${n}`); renderView(false); return;
      }
      case "artist-about": $(".a-about")?.scrollIntoView({ behavior: "smooth", block: "center" }); return;
      case "more-text": a.classList.toggle("clamp"); return;
      case "fs-goto-album": { const t = curTrack(); closeFull(); go(`#/album/${enc(t.album)}`); return; }
      case "glass": $("#modal-root").innerHTML = ""; go("#/glass"); return;
    }
    return;
  }
  // links on rows/cards
  const lyr = e.target.closest(".ly[data-t]");
  if (lyr) { engine.seek(+lyr.dataset.t); if (engine.paused) engine.play(); ui.userScrolledLyrics = 0; return; }
  if (isMobile() && e.target.closest("#bar .np")) { if (ui.swallowClick) ui.swallowClick = false; else openFull(); return; }
  const row = e.target.closest(".trow[data-tid]");
  if (row && !e.target.closest("a")) {
    if (isMobile()) return playRow(row);
    if (e.target.closest(".n") && !row.closest(".song-list")) return playRow(row);
    if (row.closest(".song-list")) return playRow(row);
    selectRow(row, e);
    return;
  }
  const nav = e.target.closest("[data-href]");
  if (nav && !e.target.closest("a")) { go(nav.dataset.href); return; }
  if (!e.target.closest(".trow")) {
    if (ui.selected.size) { ui.selected.clear(); $$(".trow.sel").forEach((r) => r.classList.remove("sel")); }
  }
});

document.addEventListener("dblclick", (e) => {
  const row = e.target.closest(".trow[data-tid]");
  if (row && !e.target.closest("button, a")) playRow(row);
});

document.addEventListener("contextmenu", (e) => {
  const row = e.target.closest(".trow[data-tid]");
  if (row) {
    e.preventDefault();
    if (!ui.selected.has(row.dataset.tid)) selectRow(row, {});
    trackMenu([...ui.selected], e.clientX, e.clientY, { ctx: row.dataset.ctx });
    return;
  }
  const mr = e.target.closest(".mini-row[data-tid]");
  if (mr) { e.preventDefault(); trackMenu([mr.dataset.tid], e.clientX, e.clientY); return; }
  const c = e.target.closest("[data-ctx]:not([data-act])");
  if (c && c.dataset.ctx && coll(c.dataset.ctx)) { e.preventDefault(); collMenu(c.dataset.ctx, e.clientX, e.clientY); }
});

document.addEventListener("keydown", (e) => {
  const tag = e.target.tagName;
  if (tag === "INPUT" || tag === "TEXTAREA" || e.target.isContentEditable) {
    if (e.key === "Escape") e.target.blur();
    return;
  }
  if ($("#modal-root").children.length) return;
  if (e.metaKey || e.ctrlKey || e.altKey) return;
  const k = e.key;
  if (k === " ") { e.preventDefault(); engine.toggle(); }
  else if (k === "ArrowRight" && e.shiftKey) next();
  else if (k === "ArrowLeft" && e.shiftKey) prev();
  else if (k === "ArrowRight") engine.seek(engine.currentTime + 5);
  else if (k === "ArrowLeft") engine.seek(engine.currentTime - 5);
  else if (k === "ArrowUp") { e.preventDefault(); engine.setVolume(engine.volume + 0.05); S.settings.volume = engine.volume; save(); }
  else if (k === "ArrowDown") { e.preventDefault(); engine.setVolume(engine.volume - 0.05); S.settings.volume = engine.volume; save(); }
  else if (k === "m" || k === "M") engine.setMuted(!engine.muted);
  else if (k === "s" || k === "S") setShuffle(!Q.shuffle);
  else if (k === "r" || k === "R") cycleRepeat();
  else if ((k === "l" || k === "L") && Q.current) toggleLike(Q.current);
  else if (k === "f" || k === "F") ui.fullOpen ? closeFull() : openFull();
  else if (k === "y" || k === "Y") ui.fullOpen && ui.fullMode === "lyrics" ? closeFull() : openFull("lyrics");
  else if (k === "q" || k === "Q") { S.settings.rightPanel = true; ui.rightMode = ui.rightMode === "queue" ? "now" : "queue"; renderRight(); refreshControls(); }
  else if (k === "e" || k === "E") settingsModal();
  else if (k === "/") { e.preventDefault(); $("#q").focus(); }
  else if (k === "?") keysModal();
  else if (k === "Escape") { if ($("#menu").classList.contains("open")) closeMenu(); else if (ui.fullOpen) closeFull(); else if (ui.selected.size) { ui.selected.clear(); $$(".trow.sel").forEach((r) => r.classList.remove("sel")); } }
  else if ((k === "Delete" || k === "Backspace") && ui.selected.size) {
    const c = coll(ui.viewCtx);
    if (c?.type === "playlist") removeFromPlaylist(c.playlist.id, [...ui.selected]);
  }
  else if (k === "Enter" && ui.selected.size === 1) {
    const row = $(`.trow.sel[data-tid]`);
    if (row) playRow(row);
  }
});

$("#main-scroll").addEventListener("scroll", onMainScroll, { passive: true });
window.addEventListener("resize", () => { if (ui.fullOpen) drawWave(); });

// ---- drag & drop: tracks onto playlists, reordering, and files from the desktop
let dragIds = null;
document.addEventListener("dragstart", (e) => {
  const row = e.target.closest?.(".trow[data-tid]");
  if (!row) return;
  dragIds = ui.selected.has(row.dataset.tid) ? [...ui.selected] : [row.dataset.tid];
  e.dataTransfer.effectAllowed = "copyMove";
  e.dataTransfer.setData("text/plain", dragIds.map((id) => byId.get(id).title).join(", "));
  const ghost = document.createElement("div");
  ghost.textContent = dragIds.length > 1 ? `${dragIds.length} songs` : byId.get(dragIds[0]).title;
  ghost.style.cssText = "position:fixed;top:-100px;padding:6px 12px;background:#282828;color:#fff;border-radius:4px;font:14px system-ui";
  document.body.appendChild(ghost);
  e.dataTransfer.setDragImage(ghost, 10, 10);
  setTimeout(() => ghost.remove(), 0);
});
document.addEventListener("dragend", () => { dragIds = null; $$(".drop-target, .drag-over").forEach((x) => x.classList.remove("drop-target", "drag-over")); });
let dropDepth = 0;
const hasFiles = (e) => [...(e.dataTransfer?.types || [])].includes("Files");
document.addEventListener("dragenter", (e) => { if (hasFiles(e) && isAdmin()) { dropDepth++; $("#drop").classList.add("show"); } });
document.addEventListener("dragleave", (e) => { if (hasFiles(e) && --dropDepth <= 0) { dropDepth = 0; $("#drop").classList.remove("show"); } });
document.addEventListener("dragover", (e) => {
  if (hasFiles(e)) { e.preventDefault(); return; }
  if (!dragIds) return;
  $$(".drop-target, .drag-over").forEach((x) => x.classList.remove("drop-target", "drag-over"));
  const li = e.target.closest(".lib-item[data-drop]");
  if (li) { e.preventDefault(); li.classList.add("drop-target"); return; }
  const row = e.target.closest(".trow[data-tid]");
  if (row && coll(ui.viewCtx)?.type === "playlist" && row.closest(".tracks")?.dataset.ctx === ui.viewCtx) { e.preventDefault(); row.classList.add("drag-over"); }
});
document.addEventListener("drop", (e) => {
  if (hasFiles(e)) {
    e.preventDefault();
    dropDepth = 0;
    $("#drop").classList.remove("show");
    if (isAdmin()) filesFromDrop(e.dataTransfer).then(importFiles);
    else toast("Only the admin can add songs");
    return;
  }
  if (!dragIds) return;
  const li = e.target.closest(".lib-item[data-drop]");
  if (li) {
    e.preventDefault();
    const key = li.dataset.ctx;
    if (key === "liked") toggleLike(dragIds, true);
    else addToPlaylist(key.slice(9), dragIds);
    return;
  }
  const row = e.target.closest(".trow[data-tid]");
  const c = coll(ui.viewCtx);
  if (row && c?.type === "playlist") {
    e.preventDefault();
    const p = c.playlist;
    const moving = dragIds.filter((id) => p.trackIds.includes(id));
    const rest = p.trackIds.filter((id) => !moving.includes(id));
    const at = rest.indexOf(row.dataset.tid);
    rest.splice(at < 0 ? rest.length : at, 0, ...moving);
    p.trackIds = rest;
    save();
    renderView(false);
  }
});
$("#file-input").addEventListener("change", (e) => { if (isAdmin()) importFiles(e.target.files); e.target.value = ""; });
$("#folder-input").addEventListener("change", (e) => { if (isAdmin()) importFiles(e.target.files); e.target.value = ""; });

/* ------------------------------------------------------------------ phone chrome */
const TABS = ["home", "new", "radio", "library", "search"];
function renderTabbar() {
  const r = route().name;
  if (TABS.includes(r)) ui.tab = r;
  const tab = ui.tab || "home";
  const b = (id, href, ic, icOn, label) =>
    `<button class="tab ${tab === id ? "on" : ""}" data-act="tab" data-href="${href}" aria-label="${label}">${icon(tab === id ? icOn : ic)}<span>${label}</span></button>`;
  $("#tabbar").innerHTML = `<div class="tabs glass">${b("home", "#/", "home", "homeFill", "Home") + b("new", "#/new", "newTab", "newTabFill", "New") + b("radio", "#/radio", "radio", "radioFill", "Radio") +
    b("library", "#/library", "library", "libraryFill", "Library") + b("search", "#/search/", "search", "searchBold", "Search")}</div>`;
}
window.addEventListener("hashchange", renderTabbar);

// swipe the mini player sideways to skip, swipe the full-screen player down to close
function swipe(el, { onMove, onEnd, axis }) {
  let x0, y0, active = false, locked = null;
  el.addEventListener("touchstart", (e) => {
    if (e.touches.length !== 1 || e.target.closest(".slider, .wave, .lyrics, .fs-queue, .fs-right, .grange, .mfs-tabs")) return;
    x0 = e.touches[0].clientX; y0 = e.touches[0].clientY; active = true; locked = null;
  }, { passive: true });
  el.addEventListener("touchmove", (e) => {
    if (!active) return;
    const dx = e.touches[0].clientX - x0, dy = e.touches[0].clientY - y0;
    if (!locked && Math.hypot(dx, dy) > 10) locked = Math.abs(dx) > Math.abs(dy) ? "x" : "y";
    if (locked === axis) onMove(dx, dy);
  }, { passive: true });
  el.addEventListener("touchend", (e) => {
    if (!active) return;
    active = false;
    const t = e.changedTouches[0];
    if (locked === axis) onEnd(t.clientX - x0, t.clientY - y0);
  });
}

function bindGestures() {
  const np = $("#bar .np");
  swipe($("#bar"), {
    axis: "x",
    onMove: (dx) => { np.style.transform = `translateX(${dx * 0.6}px)`; np.style.opacity = 1 - Math.min(Math.abs(dx) / 300, 0.6); },
    onEnd: (dx) => {
      np.style.transition = "transform .2s, opacity .2s";
      np.style.transform = ""; np.style.opacity = "";
      setTimeout(() => (np.style.transition = ""), 220);
      if (dx < -70) next(); else if (dx > 70) prev();
      ui.swallowClick = Math.abs(dx) > 10;
    },
  });
  const full = $("#full");
  swipe(full, {
    axis: "y",
    onMove: (dx, dy) => { if (dy > 0) { full.style.transition = "none"; full.style.transform = `translateY(${dy}px)`; } },
    onEnd: (dx, dy) => {
      full.style.transition = "transform .28s cubic-bezier(.2,.8,.2,1)";
      if (dy > 130) {
        full.style.transform = "translateY(100%)";
        setTimeout(() => { closeFull(); full.style.transform = ""; full.style.transition = ""; }, 280);
      } else {
        full.style.transform = "";
        setTimeout(() => (full.style.transition = ""), 300);
      }
    },
  });
}

let wasMobile = isMobile();
window.addEventListener("resize", () => {
  if (isMobile() === wasMobile) return;
  wasMobile = isMobile();
  closeMenu();
  refreshBarTrack();
  renderSidebar();
  renderView(false);
  if (ui.fullOpen) renderFull();
});

/* ------------------------------------------------------------------ engine events */
/** Native playback: tell the phone what comes next, so it can go on by itself (gapless or crossfade). */
function syncUpcoming() {
  if (!engine.native) return;
  let t = null;
  if (!ui.sleepEndOfTrack && Q.current) {
    if (Q.repeat === "one") t = curTrack();
    else { const n = peekNext(); t = n ? byId.get(n.id) || null : null; }
  }
  engine.setUpcoming(t);
}
// the phone moved on to the next song by itself: catch the queue up without reloading anything
engine.addEventListener("advance", (e) => {
  const id = e.detail?.id;
  if (!id) return;
  if (Q.current) signal(Q.current, id === Q.current ? "replay" : "complete");
  newPlay();
  if (Q.repeat !== "one" || id !== Q.current) {
    const n = peekNext();
    if (n && n.id === id) {
      if (n.user) Q.userQueue.shift();
      else {
        if (n.wrap && Q.shuffle) {
          const i = Q.order[n.pos];
          Q.order = [i, ...shuffled(Q.order.filter((x) => x !== i))];
        }
        Q.pos = n.pos;
      }
      Q.fromUser = !!n.user;
    } else {
      const at = Q.order.findIndex((i) => Q.ids[i] === id);
      if (at >= 0) { Q.pos = at; Q.fromUser = false; }
    }
    Q.current = id;
  }
  saveSession();
  renderRight();
});
engine.addEventListener("trackchange", () => {
  syncUpcoming();
  setBackdrop();
  refreshBarTrack();
  renderRight();
  syncPlaying();
  updateMediaSession();
  if (ui.fullOpen) renderFull();
  renderSidebar();
});
engine.addEventListener("play", () => { refreshControls(); syncPlaying(); renderSidebar(); setMediaState(); if (ui.fullOpen) startViz(); });
engine.addEventListener("pause", () => { refreshControls(); syncPlaying(); renderSidebar(); setMediaState(); saveSession(); });
engine.addEventListener("ended", () => {
  if (ui.sleepEndOfTrack) { ui.sleepEndOfTrack = false; toast("Sleep timer: goodnight"); return; }
  next({ auto: true });
});
engine.addEventListener("nearend", () => {
  if (Q.repeat === "one" || ui.sleepEndOfTrack) return;
  if (peekNext()) next({ crossfade: true });
});
engine.addEventListener("error", (e) => {
  const t = curTrack();
  if (t && engine.isLossless(t)) {
    // only this song falls back; lossless stays on for everything else
    const at = engine.currentTime;
    engine.noFlac.add(t.id);
    if (engine.native) engine.load(t, { autoplay: true, startAt: at });
    else { engine.reloadSource(); engine.play(); }
    toast("This song's lossless file wouldn't play here, so it's playing the MP3");
    refreshAll();
  } else toast("Couldn't play this song");
});
let lastSessionSave = 0;
document.addEventListener("visibilitychange", () => {
  if (document.hidden) return;
  refreshTime();
  if (ui.fullOpen) startViz();
});
engine.addEventListener("time", () => {
  // screen off / app in the background: skip the drawing, keep the bookkeeping
  if (!document.hidden) refreshTime();
  syncUpcoming();
  const now = Date.now();
  listen();
  if (!ui.countedPlay && Q.current && engine.duration > 0 && meter.heard >= Math.min(30, engine.duration * 0.5)) {
    ui.countedPlay = true;
    const at = Date.now(), t = curTrack(); // the same moment in both places: that's how the server knows it's one play
    if (t && !t.imported && !t.device) { meter.at = at; meter.sent = meter.heard; social.notePlay(t.id, at, meter.heard * 1000); }
    const first = !S.plays[Q.current];
    S.plays[Q.current] = (S.plays[Q.current] || 0) + 1;
    S.history = [{ id: Q.current, at: new Date(at).toISOString() }, ...(S.history || [])].slice(0, 300);
    save();
    if (first) renderSidebar();
  }
  if (now - lastSessionSave > 5000) { lastSessionSave = now; saveSession(); setMediaState(); }
  if (ui.sleepAt && now >= ui.sleepAt) { ui.sleepAt = null; engine.pause(); toast("Sleep timer: goodnight"); }
});

/* ------------------------------------------------------------------ media session */
function updateMediaSession() {
  androidPush(true);
  discordPush();
  const t = curTrack();
  if (!("mediaSession" in navigator) || !t) return;
  navigator.mediaSession.metadata = new MediaMetadata({
    title: t.title, artist: t.artist, album: t.album,
    artwork: [{ src: new URL(trackArt(t).url, location.href).href, sizes: "512x512" }],
  });
}
// Discord: only when the song, play state or position (a seek) really changes
let discordSig = "";
function discordPush() {
  const t = curTrack(), playing = !!t && !engine.paused;
  const startS = Math.round(Date.now() / 1000 - engine.currentTime / engine.speed);
  const sig = t ? `${t.id}|${playing}` : "";
  const moved = Math.abs(startS - (discordPush.start || 0)) > 3;
  if (sig === discordSig && !(playing && moved)) return;
  discordSig = sig; discordPush.start = startS;
  const art = t && new URL(trackArt(t).url, location.href).href;
  discord.nowPlaying(t && { title: t.title, artist: t.artist, album: t.album, art, durationMs: Math.round((engine.duration || 0) * 1000 / engine.speed) },
    playing, engine.currentTime * 1000 / engine.speed);
}
function setMediaState() {
  androidPush();
  discordPush();
  if (!("mediaSession" in navigator)) return;
  navigator.mediaSession.playbackState = engine.paused ? "paused" : "playing";
  try {
    if (engine.duration) navigator.mediaSession.setPositionState({ duration: engine.duration, position: Math.min(engine.currentTime, engine.duration), playbackRate: engine.speed });
  } catch { /* not supported */ }
}
if ("mediaSession" in navigator) {
  const ms = navigator.mediaSession;
  ms.setActionHandler("play", () => engine.play());
  ms.setActionHandler("pause", () => engine.pause());
  ms.setActionHandler("previoustrack", prev);
  ms.setActionHandler("nexttrack", () => next());
  try {
    ms.setActionHandler("seekto", (d) => engine.seek(d.seekTime));
    ms.setActionHandler("seekbackward", (d) => engine.seek(engine.currentTime - (d.seekOffset || 10)));
    ms.setActionHandler("seekforward", (d) => engine.seek(engine.currentTime + (d.seekOffset || 10)));
  } catch { /* older browsers */ }
}

/* ------------------------------------------------------------------ Android app */
// When running inside the Android app, mirror playback to its media notification and
// take commands from the notification, lock screen and headset buttons.
const android = window.NocturneAndroid;
let androidArt = null;
function androidPush(newTrack = false) {
  if (!android) return;
  const t = curTrack();
  try {
    if (t && (newTrack || androidArt === null)) sendArtwork(trackArt(t).url, cover("album:" + t.album, { title: t.single ? t.name : t.album, subtitle: t.artist }).url);
    // with native playback the phone already knows what's playing and keeps the notification right
    if (engine.native) return;
    android.update(JSON.stringify(t ? {
      title: t.title, artist: t.artist, albumArtist: t.artist, album: t.album, playing: !engine.paused,
      position: engine.currentTime, duration: engine.duration, speed: engine.speed,
    } : { title: "" }));
  } catch { /* bridge gone */ }
}
function sendArtwork(url, fallback = null) {
  if (url === androidArt) return;
  androidArt = url;
  if (url.startsWith("data:image/jpeg") || url.startsWith("data:image/png")) return android.setArtwork(url);
  const im = new Image();
  // covers can come from another site (GitHub in the streaming app): ask for CORS so the
  // canvas stays readable, otherwise toDataURL throws and the notification gets no art
  im.crossOrigin = "anonymous";
  const giveUp = () => { if (fallback) { androidArt = null; sendArtwork(fallback); } };
  im.onload = () => {
    try {
      const c = document.createElement("canvas");
      c.width = c.height = 512;
      const side = Math.min(im.naturalWidth, im.naturalHeight);
      c.getContext("2d").drawImage(im, (im.naturalWidth - side) / 2, (im.naturalHeight - side) / 2, side, side, 0, 0, 512, 512);
      android.setArtwork(c.toDataURL("image/jpeg", 0.88));
    } catch { giveUp(); }
  };
  im.onerror = giveUp;
  im.src = url;
}
/** Songs already on the phone, from Android's media library (nothing is copied). */
async function loadDeviceTracks() {
  if (!android?.deviceLibrary) return;
  let lib;
  try { lib = JSON.parse(android.deviceLibrary()); } catch { return; }
  ui.deviceAllowed = !!lib.permission;
  for (const t of tracks.filter((x) => x.device)) byId.delete(t.id);
  tracks = tracks.filter((x) => !x.device);
  const have = new Set(tracks.map((t) => (t.title + "|" + t.artist).toLowerCase()));
  const firstOfAlbum = new Map();
  for (const d of lib.tracks || []) {
    const ext = ((d.file || "").match(/\.([a-z0-9]+)$/i)?.[1] || "mp3").toLowerCase();
    const title = d.title || (d.file || "Untitled").replace(/\.[^.]+$/, "");
    const artist = !d.artist || d.artist === "<unknown>" ? "Unknown artist" : d.artist;
    if (have.has((title + "|" + artist).toLowerCase())) continue; // already bundled
    const feat = /\(feat\. ([^)]+)\)/.exec(title);
    const src = `${lib.base}audio/${d.id}.${ext}`;
    const t = {
      id: "dev-" + d.id, title, name: title.replace(/\s*\(feat\. [^)]+\)/, ""), artist, featuring: feat ? feat[1] : null,
      album: d.album && d.album !== "<unknown>" ? d.album : title, single: !d.album || d.album === "<unknown>",
      duration: d.duration || 0, src, lossless: ext === "flac" ? src : null, lufs: null, peaks: null,
      added: d.added ? new Date(d.added * 1000).toISOString() : null, comment: "On this phone: " + (d.file || ""), device: true,
    };
    tracks.push(t);
    byId.set(t.id, t);
    if (!firstOfAlbum.has(t.album)) firstOfAlbum.set(t.album, { art: `${lib.base}art/${d.id}.jpg`, tracks: [] });
    firstOfAlbum.get(t.album).tracks.push(t);
  }
  // embedded cover art, when the files have it; generated covers otherwise
  for (const { art, tracks: list } of firstOfAlbum.values()) {
    const im = new Image();
    im.onload = async () => {
      const { color } = await averageColor(art);
      list.forEach((t) => (t.pic = { url: art, color }));
      clearTimeout(ui.artTimer);
      ui.artTimer = setTimeout(refreshAll, 150);
    };
    im.src = art;
  }
}

function deviceCard() {
  if (!android?.deviceLibrary || ui.deviceAllowed) return "";
  return `<div class="device-card"><div>${icon("note")}</div><div class="tt"><b>Show the music on your phone</b><small>Nocturne plays the songs already on this device. Nothing is copied or uploaded.</small></div><button class="pill-btn" data-act="music-permission">Allow</button></div>`;
}

if (android) {
  document.documentElement.classList.add("in-app");
  window.nocturneLibraryChanged = async () => {
    await loadDeviceTracks();
    refreshAll();
    if (ui.deviceAllowed) toast(`Found ${plural(tracks.filter((t) => t.device).length, "song")} on this phone`);
  };
  window.nocturneCommand = (cmd, arg) => {
    if (cmd === "play") engine.play();
    else if (cmd === "pause") engine.pause();
    else if (cmd === "toggle") engine.toggle();
    else if (cmd === "next") next();
    else if (cmd === "prev") prev();
    else if (cmd === "seek") engine.seek(+arg);
  };
  // the Android back button: close what's open, then go back, then leave the app
  window.nocturneBack = () => {
    if ($("#menu").classList.contains("open")) { closeMenu(); return true; }
    if ($("#modal-root").children.length) { document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape" })); return true; }
    if (ui.fullOpen) { closeFull(); return true; }
    if (route().name !== "home") { navDepth > 1 ? history.back() : go("#/"); return true; }
    return false;
  };
  // the app is always "mobile": there is no drag-and-drop or keyboard
  document.addEventListener("visibilitychange", async () => {
    if (document.hidden) return;
    androidPush();
    // pick up songs added to the phone while the app was in the background
    const before = tracks.filter((t) => t.device).length;
    await loadDeviceTracks();
    if (tracks.filter((t) => t.device).length !== before) refreshAll();
  });
}

/* ------------------------------------------------------------------ boot */
/* ------------------------------------------------------------------ liquid glass */
// Glass is backdrop blur + saturation + a tinted film + a specular rim (CSS), plus, on Chromium
// (Android's WebView, Chrome), real refraction: an SVG displacement map per glass shape that
// bends whatever is behind the edge of the pane.
const canRefract = /\bChrom(e|ium)\/\d+/.test(navigator.userAgent) && !/CriOS/.test(navigator.userAgent);
const glassFilters = new Set();
const glassSeen = new WeakSet();
let glassRO = null, glassQueued = false;

function applyGlass() {
  const g = S.settings.glass, r = document.documentElement;
  r.dataset.glass = g.material;
  r.classList.toggle("lg-refract", g.material === "quality" && g.refract && canRefract);
  r.classList.toggle("lg-noblur", !g.frost || g.material === "fastest");
  r.style.setProperty("--g-blur", (g.frost ? Math.max(1, g.blur * 2.5) : 0) + "px");
  r.style.setProperty("--g-sat", (1 + g.colour / 100).toFixed(2));
  const a = g.film / 100;
  r.style.setProperty("--g-fill", g.tint == null
    ? `rgba(255,255,255,${(0.05 + a * 0.2).toFixed(3)})`
    : `hsla(${g.tint},90%,62%,${(0.06 + a * 0.4).toFixed(3)})`);
  r.style.setProperty("--g-fill-fast", g.tint == null
    ? `rgba(58,58,62,${(0.86).toFixed(2)})`
    : `hsla(${g.tint},35%,${20 + a * 14}%,0.9)`);
  // desktop panels follow the same settings
  const solid = g.material === "fastest";
  r.style.setProperty("--d-blur", (solid || !g.frost ? 0 : g.blur * 11) + "px");
  r.style.setProperty("--d-sat", (1 + g.colour / 140).toFixed(2));
  const pa = solid ? 0.92 : Math.min(0.92, 0.3 + a * 0.7);
  r.style.setProperty("--pane-bd", g.tint == null ? `rgba(14,14,18,${pa.toFixed(2)})` : `hsla(${g.tint},35%,12%,${pa.toFixed(2)})`);
  queueGlass();
}

function glassFilter(w, h, rad) {
  w = Math.round(w); h = Math.round(h);
  rad = Math.round(Math.min(rad, w / 2, h / 2));
  const id = `lg-${w}-${h}-${rad}`;
  if (glassFilters.has(id)) return id;
  glassFilters.add(id);
  const sc = 0.5, cw = Math.max(2, Math.round(w * sc)), ch = Math.max(2, Math.round(h * sc));
  const cv = document.createElement("canvas");
  cv.width = cw; cv.height = ch;
  const cx = cv.getContext("2d"), img = cx.createImageData(cw, ch), d = img.data;
  const band = Math.max(6, Math.min(rad || 12, Math.min(w, h) / 2) * 0.95);
  for (let y = 0; y < ch; y++) {
    for (let x = 0; x < cw; x++) {
      const lx = (x + 0.5) / sc - w / 2, ly = (y + 0.5) / sc - h / 2;
      const qx = Math.abs(lx) - (w / 2 - rad), qy = Math.abs(ly) - (h / 2 - rad);
      let dist, nx, ny;
      if (qx > 0 && qy > 0) {
        const L = Math.hypot(qx, qy) || 1;
        dist = rad - L; nx = (qx / L) * Math.sign(lx); ny = (qy / L) * Math.sign(ly);
      } else if (qx > qy) { dist = w / 2 - Math.abs(lx); nx = Math.sign(lx); ny = 0; }
      else { dist = h / 2 - Math.abs(ly); nx = 0; ny = Math.sign(ly); }
      const k = dist < band ? Math.pow(1 - Math.max(dist, 0) / band, 2.2) : 0;
      const o = (y * cw + x) * 4;
      d[o] = 128 + nx * k * 127; d[o + 1] = 128 + ny * k * 127; d[o + 2] = 128; d[o + 3] = 255;
    }
  }
  cx.putImageData(img, 0, 0);
  const scale = clamp(Math.min(w, h) * 0.5, 14, 56);
  let defs = $("#lg-defs");
  if (!defs) {
    document.body.insertAdjacentHTML("beforeend", '<svg id="lg-defs" width="0" height="0" style="position:absolute" aria-hidden="true"></svg>');
    defs = $("#lg-defs");
  }
  defs.insertAdjacentHTML("beforeend", `<filter id="${id}" filterUnits="userSpaceOnUse" x="0" y="0" width="${w}" height="${h}" color-interpolation-filters="sRGB">
    <feImage href="${cv.toDataURL()}" x="0" y="0" width="${w}" height="${h}" preserveAspectRatio="none" result="m"/>
    <feDisplacementMap in="SourceGraphic" in2="m" scale="${scale}" xChannelSelector="R" yChannelSelector="G"/></filter>`);
  return id;
}

function refreshGlass() {
  glassQueued = false;
  if (!document.documentElement.classList.contains("lg-refract")) return;
  if (!glassRO) glassRO = new ResizeObserver(() => queueGlass());
  for (const el of $$(".glass")) {
    if (!glassSeen.has(el)) { glassSeen.add(el); glassRO.observe(el); }
    const w = el.offsetWidth, h = el.offsetHeight;
    if (!w || !h) continue;
    const rad = parseFloat(getComputedStyle(el).borderTopLeftRadius) || 0;
    el.style.setProperty("--lg", `url(#${glassFilter(w, h, rad)})`);
  }
}
function queueGlass() {
  if (glassQueued) return;
  glassQueued = true;
  requestAnimationFrame(refreshGlass);
}
new MutationObserver(queueGlass).observe(document.documentElement, { childList: true, subtree: true });

function viewGlass() {
  setPageColor("#1c1c1e");
  const g = S.settings.glass;
  const mats = [["fastest", "Fastest", "Tinted panes, no blur. Easiest on the battery."], ["balanced", "Balanced", "Frosted blur."], ["quality", "Quality", "Frosted blur with refraction at the edges."]];
  const tints = [null, 220, 0, 30, 52, 130, 188, 215, 270, 310];
  const rng = (k, min, max, step, val, label) => `<div class="g-row"><div class="g-l">${label}</div><span class="g-v" data-gv="${k}"></span></div>
    <input type="range" class="grange" data-gk="${k}" min="${min}" max="${max}" step="${step}" value="${val}">`;
  return `<div class="glass-page view-pad">
    <div class="g-head"><button class="gbtn glass" data-act="m-back" aria-label="Back">${icon("back")}</button><h1>Glass</h1></div>
    <div class="g-preview"><div class="g-stripes"></div>
      <div class="g-mini glass"><span class="g-art"></span><span class="g-lines"><i></i><i></i></span>${icon("play")}</div>
      <div class="g-tabs glass">${[["homeFill", "Home"], ["newTab", "New"], ["radio", "Radio"], ["library", "Library"], ["search", "Search"]].map(([ic, l], i) => `<span class="${i ? "" : "on"}">${icon(ic)}<small>${l}</small></span>`).join("")}</div></div>
    <h3 class="g-sec">Material</h3>
    <div class="g-card">${mats.map(([v, l, d]) => `<button class="g-opt ${g.material === v ? "on" : ""}" data-gmat="${v}"><span><b>${l}</b><small>${d}</small></span>${g.material === v ? icon("check") : ""}</button>`).join("")}
      <div class="g-row sw"><span class="g-ic">${icon("sparkle")}</span><div class="g-l">Liquid refraction${canRefract ? "" : "<small>Not supported in this browser</small>"}</div><button class="switch ${g.refract ? "on" : ""}" data-gsw="refract" ${g.material === "quality" && canRefract ? "" : "disabled"}></button></div>
      <div class="g-row sw"><span class="g-ic">${icon("snow")}</span><div class="g-l">Frost</div><button class="switch ${g.frost ? "on" : ""}" data-gsw="frost" ${g.material === "fastest" ? "disabled" : ""}></button></div>
      <div class="g-block"><span class="g-ic">${icon("drop")}</span>${rng("colour", 0, 150, 1, g.colour, "Colour")}</div>
      <div class="g-block"><span class="g-ic">${icon("aperture")}</span>${rng("blur", 0, 16, 1, g.blur, "Blur")}</div>
    </div>
    <h3 class="g-sec">Colour</h3>
    <div class="g-card">
      <div class="g-row"><span class="g-ic">${icon("palette")}</span><div class="g-l">Tint</div><span class="g-v">${g.tint == null ? "None" : g.tint + "°"}</span></div>
      <input type="range" class="grange hue" data-gk="tint" min="0" max="359" step="1" value="${g.tint ?? 0}">
      <div class="g-swatches">${tints.map((h) => `<button class="${g.tint === h ? "on" : ""}" data-gtint="${h ?? ""}" style="background:${h == null ? "linear-gradient(135deg,#fff 45%,#999 50%,#fff 55%)" : `hsl(${h},80%,60%)`}" aria-label="${h == null ? "No tint" : "Hue " + h}"></button>`).join("")}</div>
      <div class="g-block"><span class="g-ic">${icon("film")}</span>${rng("film", 0, 100, 1, g.film, "Film")}</div>
    </div>
    <p class="g-note">${isMobile() ? "Glass applies to the tab bar, the mini player and the full-screen player." : "Glass applies to the panels, the player bar and menus. Colour and Film show best with Artwork backdrop on."}</p>
  </div>`;
}

function bindGlassPage() {
  const page = $(".glass-page");
  if (!page) return;
  const g = S.settings.glass;
  const fmtV = { colour: (v) => v + "%", blur: (v) => v + " dp", film: (v) => v + "%" };
  const paint = () => {
    $$(".grange", page).forEach(paintRange);
    $$("[data-gv]", page).forEach((s) => (s.textContent = fmtV[s.dataset.gv](g[s.dataset.gv])));
  };
  page.addEventListener("input", (e) => {
    const k = e.target.dataset.gk;
    if (!k) return;
    g[k] = +e.target.value;
    if (k === "tint") $$("[data-gtint]", page).forEach((b) => b.classList.remove("on"));
    applyGlass(); paint();
  });
  page.addEventListener("change", () => save());
  page.addEventListener("click", (e) => {
    const b = e.target.closest("[data-gmat],[data-gsw],[data-gtint]");
    if (!b) return;
    if (b.dataset.gmat) g.material = b.dataset.gmat;
    if (b.dataset.gsw) g[b.dataset.gsw] = !g[b.dataset.gsw];
    if (b.dataset.gtint != null) g.tint = b.dataset.gtint === "" ? null : +b.dataset.gtint;
    applyGlass(); save(); renderView(false);
  });
  paint();
}

/** Range inputs paint their filled part from --p. */
function paintRange(r) {
  const p = ((r.value - r.min) / (r.max - r.min)) * 100;
  r.style.setProperty("--p", p + "%");
}

/* ------------------------------------------------------------------ New and Radio */
function viewNew() {
  const byDate = tracks.slice().sort((a, b) => (b.added || "").localeCompare(a.added || ""));
  const latest = byDate[0];
  setPageColor(latest ? trackArt(latest).color : "#222");
  const albums = [...new Set(byDate.map((t) => t.album))].map((n) => coll("album:" + n)).filter(Boolean);
  const hero = latest ? coll("album:" + latest.album) : null;
  return `<div class="page-bg"></div><div class="view-pad m-page">
    <h1 class="m-title">New</h1>
    ${hero ? `<div class="new-hero" data-href="${hero.href}"><img src="${hero.art.url}" alt=""><div class="nh-txt"><small>Latest release</small><b>${esc(hero.name)}</b><span>${esc(hero.owner)} · ${hero.kind}</span></div>${playBtn(hero.key)}</div>` : ""}
    ${byDate.length ? `<div class="shelf"><div class="shelf-head"><h2>Latest songs</h2></div>${trackTable({ key: "mix:fresh", ids: byDate.slice(0, 10).map((t) => t.id) }, { compact: true })}</div>` : `<div class="empty"><h3>Nothing new yet</h3></div>`}
    ${shelf("New releases", albums.map((c) => card(c, { sub: `${c.kind} · ${esc(c.owner)}` })))}
  </div>`;
}

function stationIds(seed) {
  // like the Android app's autoplay: no songs marked Not interested or skipped again and again (unless it's the seed)
  const all = tracks.filter((t) => seed === "track:" + t.id || !avoidInMixes(t.id));
  const hash = (s) => { let h = 2166136261; for (const ch of s) h = Math.imul(h ^ ch.charCodeAt(0), 16777619); return h >>> 0; };
  const day = new Date().toDateString();
  const score = (t) => (hash(t.id + seed + day) % 1000) / 1000 - Math.min(plays(t.id), 20) * 0.02;
  let first = [];
  if (seed.startsWith("artist:")) first = all.filter((t) => artistsOf(t).includes(seed.slice(7)));
  else if (seed.startsWith("album:")) first = all.filter((t) => t.album === seed.slice(6));
  else if (seed.startsWith("track:")) {
    const t0 = byId.get(seed.slice(6));
    first = t0 ? [t0, ...all.filter((t) => t !== t0 && (t.album === t0.album || artistsOf(t).some((a) => artistsOf(t0).includes(a))))] : [];
  }
  const firstSet = new Set(first);
  const head = seed.startsWith("track:") ? first.slice(0, 1).concat(first.slice(1).sort((a, b) => score(a) - score(b))) : first.sort((a, b) => score(a) - score(b));
  const rest = all.filter((t) => !firstSet.has(t)).sort((a, b) => score(a) - score(b));
  return [...head, ...rest].map((t) => t.id);
}

function stationName(seed) {
  if (!seed) return "Your Station";
  if (seed.startsWith("track:")) return (byId.get(seed.slice(6))?.title || "Song") + " Station";
  return seed.slice(seed.indexOf(":") + 1) + " Radio";
}

function viewRadio() {
  setPageColor("#3a1020");
  const artists = allArtists().sort((a, b) => b.main - a.main || b.feat - a.feat);
  const albums = allAlbums().filter((a) => !a.single);
  const station = (seed, art, sub) => `<button class="station" data-act="play-ctx" data-ctx="radio:${esc(seed)}">
      <span class="st-art"><img src="${art}" alt=""><span class="st-badge glass">${icon("radio")}</span></span>
      <b>${esc(stationName(seed))}</b><small>${esc(sub)}</small></button>`;
  const first = tracks[0];
  return `<div class="page-bg"></div><div class="view-pad m-page">
    <h1 class="m-title">Radio</h1>
    ${tracks.length ? `<button class="radio-hero" data-act="play-ctx" data-ctx="radio:">
      <span class="rh-bg" style="background-image:url(${trackArt(first).url})"></span>
      <span class="rh-txt"><small>${icon("radio")} Live from your library</small><b>Your Station</b><span>Endless mix of everything you have, the songs you play most come up less often.</span></span>
      <span class="rh-play">${icon("play")}</span></button>` : `<div class="empty"><h3>No songs yet</h3></div>`}
    ${artists.length ? `<div class="shelf"><div class="shelf-head"><h2>Artist stations</h2></div><div class="stations">${artists.map((a) => station("artist:" + a.name, artistArt(a.name).url, "Songs by and with " + a.name)).join("")}</div></div>` : ""}
    ${albums.length ? `<div class="shelf"><div class="shelf-head"><h2>Album stations</h2></div><div class="stations">${albums.map((a) => station("album:" + a.name, albumArt(a.name).url, "Starts with " + a.name)).join("")}</div></div>` : ""}
  </div>`;
}

/* ------------------------------------------------------------------ offline downloads */
const AUDIO_CACHE = "nocturne-audio-v1";
const isRemote = (t) => { try { return new URL(t.src, location.href).origin !== location.origin; } catch { return false; } };
const isDownloaded = (id) => S.downloads.includes(id);
let downloading = false;

const unversioned = (url) => url.split("?")[0];

/** Downloads whose song file has changed since (its address carries a new version): remove the
 *  old copy and fetch the new one in the background. */
function refreshStaleDownloads(stale) {
  if (!stale.length) return;
  S.downloads = S.downloads.filter((id) => !stale.includes(id));
  save();
  if (navigator.onLine) setTimeout(() => downloadIds(stale, stale.length > 1 ? "Updated songs" : "Updated song"), 4000);
}

async function hydrateDownloads() {
  if (engine.native) return hydrateNativeDownloads();
  if (!("caches" in window) || !S.downloads.length) return;
  const stale = [];
  try {
    const cache = await caches.open(AUDIO_CACHE);
    for (const id of S.downloads) {
      const t = byId.get(id);
      if (!t) continue;
      let found = false;
      for (const url of [t.src, t.lossless].filter(Boolean)) {
        const res = await cache.match(url);
        if (res) { engine.offline.set(url, URL.createObjectURL(await res.blob())); found = true; }
        else await cache.delete(unversioned(url)).catch(() => {});
        // older copies of this song (other versions) are no longer needed
        for (const k of await cache.keys(unversioned(url), { ignoreSearch: true })) if (k.url !== new URL(url, location.href).href) await cache.delete(k);
      }
      if (!found && isRemote(t)) stale.push(id);
    }
  } catch { /* storage unavailable */ }
  refreshStaleDownloads(stale);
}

/** Native playback reads downloads from the app's own store; move any older browser-cache copies there. */
async function hydrateNativeDownloads() {
  if (!S.downloads.length) return;
  const cache = "caches" in window ? await caches.open(AUDIO_CACHE).catch(() => null) : null;
  const stale = [];
  for (const id of S.downloads) {
    const t = byId.get(id);
    if (!t) continue;
    let found = false;
    for (const url of [t.src, t.lossless].filter(Boolean)) {
      if (engine.hasDownload(url)) { engine.offline.set(url, true); found = true; continue; }
      engine.removeDownload(unversioned(url)); // a copy saved before songs had versions
      try {
        const res = await cache?.match(url);
        if (!res) continue;
        await engine.saveDownload(url, await res.blob());
        await cache.delete(url);
        found = true;
      } catch { /* keep the old copy; try again next launch */ }
    }
    if (!found && isRemote(t)) stale.push(id);
  }
  refreshStaleDownloads(stale);
}

async function downloadIds(ids, label) {
  if (!engine.native && !("caches" in window)) return toast("Downloads aren't available here");
  if (downloading) return toast("Already downloading");
  const todo = ids.map((id) => byId.get(id)).filter((t) => t && isRemote(t) && !isDownloaded(t.id));
  if (!todo.length) return toast(ids.every(isDownloaded) ? "Already downloaded" : "These songs are already on this device");
  downloading = true;
  const cache = engine.native ? null : await caches.open(AUDIO_CACHE);
  let done = 0;
  try {
    for (const t of todo) {
      toast(`Downloading ${done + 1} of ${todo.length}…`);
      const url = engine.lossless && t.lossless ? t.lossless : t.src;
      const res = await fetch(url);
      if (!res.ok) throw new Error(res.status);
      const blob = await res.blob();
      if (engine.native) await engine.saveDownload(url, blob);
      else {
        await cache.put(url, new Response(blob, { headers: { "Content-Type": blob.type || "audio/mpeg" } }));
        engine.offline.set(url, URL.createObjectURL(blob));
      }
      S.downloads.push(t.id);
      done++;
      save();
    }
    toast(`${label} downloaded`);
  } catch {
    toast(done ? `Downloaded ${done} of ${todo.length} — check your connection` : "Download failed — check your connection");
  }
  downloading = false;
  refreshAll();
}

async function removeDownloads(ids) {
  const cache = "caches" in window ? await caches.open(AUDIO_CACHE) : null;
  for (const id of ids) {
    const t = byId.get(id);
    if (!t) continue;
    for (const url of [t.src, t.lossless].filter(Boolean)) {
      if (engine.native) engine.removeDownload(url);
      const b = engine.offline.get(url);
      if (typeof b === "string") URL.revokeObjectURL(b);
      engine.offline.delete(url);
      await cache?.delete(url);
    }
  }
  S.downloads = S.downloads.filter((id) => !ids.includes(id));
  save();
  toast("Removed download");
  refreshAll();
}

/* ------------------------------------------------------------------ phone pages */
function mobileCollection(c, body) {
  const key = c.key;
  const first = byId.get(c.ids[0]);
  const date = c.type === "album" && first?.added ? new Date(first.added).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" }) : "";
  const total = c.ids.reduce((s, id) => s + byId.get(id).duration, 0);
  const counts = people.countsText(c.ids.map((id) => byId.get(id)));
  const sub = [c.kind, date || plural(c.ids.length, "song"), c.ids.length ? fmtLong(total) : ""].filter(Boolean).join(" · ");
  const remote = c.ids.some((id) => isRemote(byId.get(id)));
  const allDl = c.ids.length && c.ids.every((id) => !isRemote(byId.get(id)) || isDownloaded(id));
  const about = c.desc || (c.type === "album" ? first?.comment : "") || "";
  const isPl = c.type === "playlist";
  return `<div class="page-bg strong"></div>
    <div class="m-hero">
      <img class="art" src="${c.art.url}" alt="">
      <h1 ${isPl ? 'contenteditable="true" data-edit="name" spellcheck="false"' : ""}>${esc(c.name)}</h1>
      ${c.owner ? `<div class="m-owner">${c.type === "album" ? `<a href="#/artist/${enc(c.owner)}">${esc(c.owner)}</a>` : esc(c.owner)}</div>` : ""}
      <div class="m-sub">${esc(sub)}</div>
      ${c.type === "album" && counts ? `<div class="m-sub">${counts}</div>` : ""}
      ${c.ids.length ? `<div class="m-actions">
        <button class="gbtn glass ${Q.shuffle && Q.ctxKey === key ? "on" : ""}" data-act="shuffle-ctx" data-ctx="${esc(key)}" aria-label="Shuffle">${icon("shuffle")}</button>
        <button class="m-play" data-act="play-ctx" data-ctx="${esc(key)}">${icon(isCtxPlaying(key) ? "pause" : "play")}<span>${isCtxPlaying(key) ? "Pause" : "Play"}</span></button>
        ${remote ? `<button class="gbtn glass ${allDl ? "on" : ""}" data-act="${allDl ? "undownload-ctx" : "download-ctx"}" data-ctx="${esc(key)}" aria-label="${allDl ? "Downloaded" : "Download"}">${icon(allDl ? "downloaded" : "download")}</button>`
          : `<button class="gbtn glass" data-act="coll-menu" data-ctx="${esc(key)}" aria-label="More">${icon("more")}</button>`}
      </div>` : ""}
      ${isPl ? `<div class="m-about" contenteditable="true" data-edit="desc" data-ph="Add a description" spellcheck="false">${esc(c.playlist.description)}</div>` : about ? `<div class="m-about clamp" data-act="more-text">${esc(about)}<b>MORE</b></div>` : ""}
    </div>
    ${c.ids.length ? `<div class="m-songs-head"><h2>Songs</h2><button class="gbtn glass sm" data-act="coll-menu" data-ctx="${esc(key)}" aria-label="Options">${icon("sort")}</button></div>` : ""}
    ${body}`;
}

function mobileArtist(name, c) {
  const main = allAlbums().filter((a) => a.artist === name).map((a) => coll("album:" + a.name));
  const appears = allAlbums().filter((a) => a.artist !== name && tracks.some((t) => t.album === a.name && artistsOf(t).includes(name))).map((a) => coll("album:" + a.name));
  const totalPlays = c.ids.reduce((s, id) => s + plays(id), 0);
  const fav = S.favArtists.includes(name);
  const latest = [...main, ...appears].sort((a, b) => (byId.get(b.ids[0]).added || "").localeCompare(byId.get(a.ids[0]).added || ""))[0];
  const top = { ...c, ids: c.ids.slice(0, 10) };
  const minutes = Math.round(c.ids.reduce((s, id) => s + byId.get(id).duration, 0) / 60);
  const about = artistPages.bioOf(name) || `${name} has ${plural(c.ids.length, "song")} in your library across ${plural(main.length + appears.length, "release")}, about ${minutes} minutes of music.` +
    (c.ids[0] ? ` Most played: ${byId.get(c.ids[0]).title}.` : "");
  return `<div class="a-hero">
      <div class="a-img" style="background-image:url(${c.art.url})"></div>
      <h1 class="a-name">${esc(name)} ${artistPages.seal(name)}</h1>
      <div class="a-btns">
        <button class="gbtn glass" data-act="artist-about" data-v="${esc(name)}" aria-label="About">${icon("info")}</button>
        <button class="a-play" data-act="play-ctx" data-ctx="${esc(c.key)}" aria-label="Play">${icon(isCtxPlaying(c.key) ? "pause" : "play")}</button>
        <button class="gbtn glass ${fav ? "on" : ""}" data-act="fav-artist" data-v="${esc(name)}" aria-label="Favourite">${icon(fav ? "starFill" : "star")}</button>
      </div>
      <div class="a-pill glass">${icon("wave")} ${people.listenersText(name) || `${plural(totalPlays, "play")} by you · ${plural(c.ids.length, "song")}`}</div>
      ${people.artistText(name) ? `<div class="a-nums">${people.artistText(name)}<br>${plural(totalPlays, "play")} by you · ${plural(c.ids.length, "song")}</div>` : ""}
      ${artistPages.owned(name) ? `<div class="a-own">${artistPages.statsButton(name)}${artistPages.bioButton(name)}</div>` : ""}
    </div>
    <div class="view-pad a-body">
      ${latest ? `<div class="a-latest" data-href="${latest.href}"><img src="${latest.art.url}" alt=""><div><small>${new Date(byId.get(latest.ids[0]).added || Date.now()).getFullYear()}</small><b>${esc(latest.name)}</b><small>${plural(latest.ids.length, "song")}</small></div>
        <button class="icon-btn" data-act="like-all" data-ctx="${esc(latest.key)}" aria-label="Save">${icon(latest.ids.every(isLiked) ? "check" : "plus")}</button></div>` : ""}
      <h2 class="a-h">About</h2><p class="a-about">${esc(about)}</p>
      <div class="m-songs-head flush"><h2>Top Songs</h2><button class="gbtn glass sm" data-act="shuffle-ctx" data-ctx="${esc(c.key)}" aria-label="Shuffle">${icon("shuffle")}</button></div>
    </div>
    ${trackTable(top, { compact: true, pub: true })}
    <div class="view-pad" style="padding-top:28px">
      ${shelf("Albums", main.map((a) => card(a, { sub: `${new Date(byId.get(a.ids[0]).added || Date.now()).getFullYear()} · ${a.kind}` })))}
      ${shelf("Appears on", appears.map((a) => card(a)))}
      ${shelf("Fans also like", similarArtists(name).map((a) => card(a, { round: true, sub: "Artist" })))}
      ${artistPages.footer(name)}
    </div>`;
}

/* ------------------------------------------------------------------ phone full-screen player */
/** "Hide controls": only the cover, full screen. Tap anywhere to bring the controls back. */
function setFsHideUI(on) {
  ui.fsHideUI = !!on;
  $("#full").classList.toggle("fs-hide-ui", ui.fsHideUI);
}
const FS_TABS = [["none", "disc", "Artwork"], ["lyrics", "lyrics", "Lyrics"], ["queue", "queue", "Up next"], ["fx", "sliders", "Effects"], ["info", "info", "Info"]];
const FX_PRESETS = [
  { name: "Original", speed: 1, pitch: 0, reverb: 0 },
  { name: "Slowed + Reverb", speed: 0.85, pitch: -2.8, reverb: 0.45 },
  { name: "Sped Up", speed: 1.25, pitch: 3.9, reverb: 0 },
  { name: "Nightcore", speed: 1.2, pitch: 5, reverb: 0.1 },
];

function renderFullMobile() {
  const t = curTrack();
  const el = $("#full");
  const art = trackArt(t);
  const mode = FS_TABS.some(([v]) => v === ui.fullMode) ? ui.fullMode : "none";
  ui.fullMode = mode;
  const liked = isLiked(t.id);
  const title = mode === "none" ? t.album : FS_TABS.find(([v]) => v === mode)[2];
  el.innerHTML = `
    <div class="fs-bg"><div style="background-image:url(${art.url})"></div><div style="background-image:url(${art.url})"></div><div style="background-image:url(${art.url})"></div></div>
    <div class="fs-shade"></div>
    <div class="mfs mode-${mode}" style="--art:url(${art.url})">
      <div class="mfs-art" data-act="fs-hide-ui"><img src="${art.url}" alt=""></div>
      <div class="mfs-cover"><img src="${art.url}" alt=""></div>
      <div class="mfs-top">
        <button class="gbtn glass" data-act="close-full" aria-label="Close">${icon("chevDown")}</button>
        <div class="mfs-title">${esc(title)}</div>
        <button class="gbtn glass" data-act="track-menu" data-tid="${t.id}" aria-label="More">${icon("more")}</button>
      </div>
      <div class="mfs-panel fs-right"></div>
      <div class="mfs-card">
        <div class="tt" data-act="fs-goto-album"><div class="name">${esc(t.name)}</div><div class="by">${esc(artistsOf(t).join(", "))}</div></div>
        ${mode === "none" ? `<button class="mfs-icon" data-act="fs-hide-ui" aria-label="Hide controls" title="Hide controls">${icon("expand")}</button>` : ""}
        <button class="mfs-icon ${liked ? "on" : ""}" data-act="like" data-tid="${t.id}" aria-label="Like">${icon(liked ? "heartFill" : "heart")}</button>
      </div>
      <div class="mfs-scrub">${sliderHTML("fsseek")}<div class="fs-times"><span class="a">0:00</span><span class="mid">${engine.isLossless(t) ? `${icon("lossless")} Lossless` : ""}</span><span class="b">0:00</span></div></div>
      <div class="mfs-ctl fs-ctl">
        <button class="plain" data-act="shuffle" aria-label="Shuffle">${icon("shuffle")}</button>
        <button class="mfs-skip" data-act="prev" aria-label="Previous">${icon("prev")}</button>
        <button class="mfs-play" data-act="toggle" aria-label="Play">${icon("play")}</button>
        <button class="mfs-skip" data-act="next" aria-label="Next">${icon("next")}</button>
        <button class="plain" data-act="repeat" aria-label="Repeat">${icon("repeat")}</button>
      </div>
      <div class="mfs-tabs glass">${FS_TABS.map(([v, ic, l]) => `<button class="${mode === v ? "on" : ""}" data-act="fs-mode" data-v="${v}" aria-label="${l}">${icon(ic)}</button>`).join("")}</div>
    </div>`;
  sliders.fsseek = bindSlider($(".slider.fsseek", el), {
    get: () => (engine.duration ? engine.currentTime / engine.duration : 0),
    onInput: (v) => { ui.waveDrag = v * engine.duration; refreshFullTime(); },
    onCommit: (v) => { ui.waveDrag = null; engine.seek(v * engine.duration); },
    label: (v) => fmt(v * engine.duration),
    step: 0.02,
  });
  renderFullSide();
  refreshFullControls();
  refreshFullTime(true);
}

function fxPanel() {
  const st = S.settings;
  const presets = [...FX_PRESETS, ...S.fxPresets];
  const same = (p) => Math.abs(p.speed - st.speed) < 0.005 && Math.abs(p.pitch - st.pitch) < 0.05 && Math.abs(p.reverb - st.reverb) < 0.005;
  const row = (k, label, min, max, step, val) => `<div class="fx-row"><span class="fx-l">${label}</span><span class="fx-v" data-fxv="${k}"></span><button class="fx-reset" data-fxreset="${k}">Reset</button></div>
    <input type="range" class="grange" data-fx="${k}" min="${min}" max="${max}" step="${step}" value="${val}">`;
  const sleepOn = (v) => (v === "off" && !ui.sleepAt && !ui.sleepEndOfTrack) || (v === "end" && ui.sleepEndOfTrack) || (ui.sleepMins === +v && ui.sleepAt);
  return `<div class="fx">
    <div class="fx-h">Presets</div>
    <div class="fx-presets">${presets.map((p, i) => `<button class="${same(p) ? "on" : ""}" data-fxpreset="${i}">${esc(p.name)}${i >= FX_PRESETS.length ? `<span class="x" data-fxdel="${i - FX_PRESETS.length}" aria-label="Delete">${icon("close")}</span>` : ""}</button>`).join("")}
      <button data-fxsave>${icon("plus")} Save</button></div>
    ${row("speed", "Speed", 0.5, 2, 0.01, st.speed)}
    ${row("pitch", "Pitch", -12, 12, 0.1, st.pitch)}
    ${engine.pitchUnavailable ? `<p class="fx-note">Pitch shifting isn't supported on this device.</p>` : ""}
    ${row("reverb", "Reverb", 0, 1, 0.01, st.reverb)}
    ${row("lyricsDelay", "Lyrics delay", -3, 3, 0.05, st.lyricsDelay)}
    <div class="fx-h" style="margin-top:22px">Sleep timer</div>
    <div class="fx-chips">${[["off", "Off"], ["5", "5 min"], ["15", "15 min"], ["30", "30 min"], ["45", "45 min"], ["end", "End of song"]].map(([v, l]) => `<button class="${sleepOn(v) ? "on" : ""}" data-sleep="${v}">${l}</button>`).join("")}</div>
    <button class="fx-more" data-act="settings">${icon("equalizer")} Equalizer, crossfade &amp; more</button>
  </div>`;
}

const FX_FMT = {
  speed: (v) => (+v).toFixed(2) + "×",
  pitch: (v) => (v > 0 ? "+" : "") + (+v).toFixed(1) + " st",
  reverb: (v) => Math.round(v * 100) + "%",
  lyricsDelay: (v) => (v > 0 ? "+" : "") + (+v).toFixed(2) + " s",
};
const FX_DEFAULT = { speed: 1, pitch: 0, reverb: 0, lyricsDelay: 0 };

function setFx(k, v, { persist = true } = {}) {
  const st = S.settings;
  st[k] = v;
  if (k === "speed") engine.setSpeed(v);
  if (k === "pitch") engine.setPitch(v);
  if (k === "reverb") engine.setReverb(v);
  if (k === "lyricsDelay") ui.lastLine = -2;
  if (persist) save();
}

function bindFxPanel(side) {
  const st = S.settings;
  const paint = () => {
    $$("[data-fx]", side).forEach((r) => { r.value = st[r.dataset.fx]; paintRange(r); });
    $$("[data-fxv]", side).forEach((s) => (s.textContent = FX_FMT[s.dataset.fxv](st[s.dataset.fxv])));
  };
  side.addEventListener("input", (e) => {
    const k = e.target.dataset.fx;
    if (!k) return;
    let v = +e.target.value;
    if (k === "speed" && Math.abs(v - 1) < 0.03) v = 1;
    if (k === "pitch" && Math.abs(v) < 0.25) v = 0;
    if (k === "lyricsDelay" && Math.abs(v) < 0.08) v = 0;
    setFx(k, v, { persist: false });
    paint();
  });
  side.addEventListener("change", () => { save(); renderFullSide(); });
  side.addEventListener("click", (e) => {
    const b = e.target.closest("[data-fxreset],[data-fxpreset],[data-fxsave],[data-fxdel],[data-sleep]");
    if (!b) return;
    e.stopPropagation();
    if (b.dataset.fxdel != null) { S.fxPresets.splice(+b.dataset.fxdel, 1); save(); }
    else if (b.dataset.fxreset) setFx(b.dataset.fxreset, FX_DEFAULT[b.dataset.fxreset]);
    else if (b.dataset.fxpreset != null) {
      const p = [...FX_PRESETS, ...S.fxPresets][+b.dataset.fxpreset];
      setFx("speed", p.speed); setFx("pitch", p.pitch); setFx("reverb", p.reverb);
    } else if (b.dataset.fxsave != null) {
      const name = `Preset ${S.fxPresets.length + 1}`;
      S.fxPresets.push({ name, speed: st.speed, pitch: st.pitch, reverb: st.reverb });
      save();
      toast(`Saved as “${name}”`);
    } else if (b.dataset.sleep) {
      const v = b.dataset.sleep;
      ui.sleepAt = null; ui.sleepEndOfTrack = false; ui.sleepMins = null;
      if (v === "end") ui.sleepEndOfTrack = true;
      else if (v !== "off") { ui.sleepAt = Date.now() + +v * 60000; ui.sleepMins = +v; }
      toast(v === "off" ? "Sleep timer off" : v === "end" ? "Will stop at the end of this song" : `Sleep timer set for ${v} minutes`);
    }
    renderFullSide();
  });
  paint();
}

function infoPanel(t) {
  const lossless = engine.isLossless(t);
  const rows = [
    ["Title", esc(t.title)],
    ["Artist", byline(t)],
    ["Album", `<a href="#/album/${enc(t.album)}" data-act="fs-goto-album">${esc(t.album)}</a>`],
    ["Length", fmt(t.duration)],
    ["Playing", lossless ? "FLAC · Lossless" : (t.src.split(".").pop() || "").split("?")[0].toUpperCase() || "Audio"],
    ["Loudness", t.lufs != null ? `${t.lufs.toFixed(1)} LUFS${S.settings.soundCheck ? " · Sound Check on" : ""}` : "—"],
    ...(social.song(t) ? [["Plays by everyone", social.song(t).plays.toLocaleString()], ["Likes", social.song(t).likes.toLocaleString()]] : []),
    ["Plays by you", plays(t.id).toLocaleString()],
    ["Added", t.added ? new Date(t.added).toLocaleDateString(undefined, { month: "long", day: "numeric", year: "numeric" }) : "—"],
    ["Offline", !isRemote(t) ? "On this device" : isDownloaded(t.id) ? "Downloaded" : "Streaming"],
  ];
  if (t.comment) rows.push(["Note", esc(t.comment)]);
  return `<div class="info">${rows.map(([k, v]) => `<div class="info-row"><span>${k}</span><b>${v}</b></div>`).join("")}
    ${isRemote(t) ? `<button class="fx-more" data-act="${isDownloaded(t.id) ? "undownload-track" : "download-track"}" data-tid="${t.id}">${icon(isDownloaded(t.id) ? "trash" : "download")} ${isDownloaded(t.id) ? "Remove download" : "Download for offline"}</button>` : ""}
    <button class="fx-more" data-act="credits" data-tid="${t.id}">${icon("note")} Song credits</button></div>`;
}

/** The blurred artwork behind the whole desktop app. */
function setBackdrop() {
  const el = $("#backdrop");
  if (!el) return;
  const t = curTrack();
  const url = S.settings.backdrop !== false && t ? trackArt(t).url : "";
  if (el.dataset.url === url) return;
  el.dataset.url = url;
  const layers = $$(".bd", el);
  const next = layers.find((l) => !l.classList.contains("on")) || layers[0];
  next.style.backgroundImage = url ? `url(${url})` : "none";
  layers.forEach((l) => l.classList.toggle("on", l === next));
  document.documentElement.classList.toggle("has-backdrop", !!url);
  if (t) document.documentElement.style.setProperty("--np-tint", trackArt(t).color);
}

function applyAccent() {
  document.documentElement.style.setProperty("--accent", S.settings.accent);
}

people.init({ esc, fmtLong, setPageColor, playBtn, card, shelf, trackRow, trackTable, trackArt, cover, coll, byId, emptyState, pageHead, modal, confirmModal, toast, renderView, createPlaylist, refreshAll, APP_NAME });
artistPages.init({ coll, emptyState, pageHead, modal, confirmModal, toast, renderView, APP_NAME, signIn: () => signInModal(),
  originalBio: (name) => artistPics[name]?.bio || "", artistNames: () => [...new Set(tracks.filter((t) => !t.imported && !t.device).flatMap(artistsOf))].sort((a, b) => a.localeCompare(b)) });
let booted = false;
// numbers or a page arrived from the server: redraw what shows them, without disturbing typing
social.onUpdate((what) => {
  if (!booted) return;
  const r = route().name;
  if (what === "me") { $("#topbar .top-right")?.removeAttribute("data-who"); renderTop(); }
  if (what === "stats") renderRight();
  if (document.activeElement?.isContentEditable || document.activeElement?.closest?.("#view form")) return;
  if (r === "search") {
    const el = $("#view .search-results");
    if (what === "page" && el && route().arg.trim()) { el.innerHTML = searchResults(route().arg); syncPlaying(); }
    return;
  }
  const uses = { stats: ["home", "discover", "artist", "album", "chart", "artist-stats"], page: ["u", "stats", "recap", "discover", "artist", "artist-stats", "artist-requests"], me: ["home", "library", "liked", "playlist", "u"] }[what];
  if (uses.includes(r)) renderView(false);
});

async function boot() {
  applyAccent();
  discord.onChange(() => { discordSig = ""; discordPush(); });
  discord.finishSignIn().then((back) => { if (back) settingsModal(); });
  const st = S.settings;
  engine.volume = st.volume;
  engine.soundCheck = st.soundCheck;
  engine.lossless = st.lossless;
  engine.speed = st.speed;
  engine.eqEnabled = st.eqEnabled;
  engine.eqGains = st.eqGains.slice();
  engine.crossfadeSeconds = st.crossfade;
  engine.pitch = st.pitch;
  engine.reverb = st.reverb;
  // the phone's notification fetches the cover itself if the page is asleep when a song changes
  engine.artFor = (t) => {
    const u = trackArt(t).url;
    return /^(data|blob):/.test(u) ? "" : new URL(u, location.href).href;
  };
  applyGlass();

  let lib = { tracks: [] };
  try {
    const res = await fetch("library.json", { cache: "no-cache" });
    if (res.ok) lib = await res.json();
  } catch { /* opened without the server: imports still work */ }
  if (lib.remote) lib = await remoteLibrary(lib);
  account.setBase(lib.api || "");
  if (account.hasServer()) social.refreshStats();
  // whose library is on this device: fix it up if the session ended while the app was closed
  if (account.signedIn() && !owner()) setOwner(account.currentUser().username);
  else if (!account.signedIn()) leaveAccount({ render: false });
  account.onChange((u) => { if (!u) leaveAccount(); }); // signed out elsewhere / session expired
  tracks = lib.tracks.slice();
  artistPics = lib.artists || {};
  albumPics = lib.albums || {};
  for (const rec of await store.allImported()) tracks.push(await trackFromImported(rec));
  tracks.forEach((t) => byId.set(t.id, t));
  await loadDeviceTracks();
  await hydrateDownloads();
  // the main artist in the library is the "you" of this app
  const counts = {};
  lib.tracks.forEach((t) => (counts[t.artist] = (counts[t.artist] || 0) + 1));
  USER = Object.entries(counts).sort((a, b) => b[1] - a[1])[0]?.[0] || "You";
  if (android && !lib.tracks.length) USER = "You";
  ui.defaultUser = USER;
  setUserName();
  applyHidden(); // from the last catalog this device saw; refreshed from the server below

  history.replaceState({ d: 1 }, "");
  navDepth = navMax = 1;
  buildBar();
  bindGestures();
  renderTabbar();
  renderTop();
  renderSidebar();
  restoreSession();
  setBackdrop();
  renderView();
  renderRight();
  refreshBarTrack();
  refreshControls();
  refreshTime();
  booted = true;
  if (!tracks.length && !android) toast("No library.json found — drag in some music to get started");
  // accounts and the shared catalog load after the player is up, so startup isn't held back
  if (account.hasServer()) syncAccount();
}

// The streaming app ships with a copy of the song list; the live one online wins when it can be reached.
async function remoteLibrary(local) {
  try {
    const ctl = new AbortController();
    const timer = setTimeout(() => ctl.abort(), 6000);
    const res = await fetch(local.remote, { cache: "no-cache", signal: ctl.signal });
    clearTimeout(timer);
    if (!res.ok) throw new Error(res.status);
    const lib = await res.json();
    const abs = (p) => (p ? new URL(p, local.remote).href : p);
    for (const t of lib.tracks) {
      t.src = abs(t.src);
      t.lossless = abs(t.lossless);
    }
    for (const a of [...Object.values(lib.artists || {}), ...Object.values(lib.albums || {})]) a.image = abs(a.image);
    return { ...lib, remote: local.remote };
  } catch {
    return local;
  }
}

// a mouse or touch click shouldn't leave the keyboard focus ring on a button
document.addEventListener("pointerup", (e) => {
  const b = e.target.closest("button");
  if (b && e.pointerType !== "") setTimeout(() => b.blur(), 0);
});

boot();

// handy for debugging from the console
window.player = { engine, Q, S, tracks: () => tracks, playContext, next, prev };
