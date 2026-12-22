// Your account: sign up / sign in against the Worker's /api, keep the session token, sync your
// library (likes, playlists, history, settings) between devices, and load the shared catalog
// (the admin's lyric fixes and removed songs).

const TOKEN_KEY = "nocturne.token";
const USER_KEY = "nocturne.user";
const SYNC_KEY = "nocturne.sync"; // {dirty, updated}

let base = "";             // "" = same site as the page
let token = localStorage.getItem(TOKEN_KEY) || "";
let user = null;
try { user = JSON.parse(localStorage.getItem(USER_KEY) || "null"); } catch { user = null; }
let sync = {};
try { sync = JSON.parse(localStorage.getItem(SYNC_KEY) || "{}"); } catch { sync = {}; }
const listeners = new Set();

export const ADMIN = "teshun";

/** Where the API lives. The website uses its own address; the Android app needs the full URL. */
export function setBase(url) { base = (url || "").replace(/\/+$/, ""); }
export const hasServer = () => !!base || !/^(127\.0\.0\.1|localhost)$/.test(location.hostname);
export const signedIn = () => !!token && !!user;
export const currentUser = () => (signedIn() ? user : null);
export const isAdmin = () => signedIn() && !!user.admin;
export function onChange(fn) { listeners.add(fn); return () => listeners.delete(fn); }
const changed = () => listeners.forEach((fn) => { try { fn(user); } catch { /* listener failed */ } });

function saveSync() { localStorage.setItem(SYNC_KEY, JSON.stringify(sync)); }

function setSession(t, u) {
  token = t || "";
  user = u || null;
  if (token) localStorage.setItem(TOKEN_KEY, token); else localStorage.removeItem(TOKEN_KEY);
  if (user) localStorage.setItem(USER_KEY, JSON.stringify(user)); else localStorage.removeItem(USER_KEY);
  changed();
}

export class ApiError extends Error {
  constructor(msg, status) { super(msg); this.status = status; }
}

/** A server path ("/api/picture/…") as an address this page can load. */
export const serverUrl = (path) => (path ? base + path : null);

export async function api(path, { method = "GET", body, auth = true, timeout = 12000, keepalive = false } = {}) {
  if (!hasServer()) throw new ApiError("Accounts need an internet connection to the Nocturne site", 0);
  const headers = {};
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (auth && token) headers.Authorization = "Bearer " + token;
  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), timeout);
  let res;
  try {
    res = await fetch(base + "/api/" + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal: ctl.signal, cache: "no-store", keepalive });
  } catch {
    throw new ApiError("Can't reach the server. Check your connection", 0);
  } finally {
    clearTimeout(timer);
  }
  let data = {};
  try { data = await res.json(); } catch { /* empty */ }
  if (res.status === 401 && auth && token) {
    // the session ended (signed out elsewhere, password changed, or expired)
    setSession("", null);
  }
  if (!res.ok) throw new ApiError(data.error || "Something went wrong (" + res.status + ")", res.status);
  return data;
}

// ------------------------------------------------------------------ accounts

export async function signUp(username, password, code) {
  const r = await api("signup", { method: "POST", body: { username, password, code: code || undefined }, auth: false });
  sync = { dirty: false, updated: 0 };
  saveSync();
  setSession(r.token, r.user);
  return r.user;
}

export async function signIn(username, password) {
  const r = await api("login", { method: "POST", body: { username, password }, auth: false });
  sync = { dirty: false, updated: 0 }; // the account's own library replaces what's on screen
  saveSync();
  setSession(r.token, r.user);
  return r.user;
}

export async function signOut() {
  try { await api("logout", { method: "POST" }); } catch { /* offline: forget it here anyway */ }
  sync = {};
  saveSync();
  setSession("", null);
}

/** Check the saved session is still good (and pick up the latest name/role). */
export async function refresh() {
  if (!token) return null;
  try {
    const r = await api("me");
    setSession(token, r.user);
  } catch (e) {
    if (e.status === 401) return null; // setSession already cleared it
  }
  return currentUser();
}

export async function changePassword(old, password) {
  await api("password", { method: "POST", body: { old, password } });
}

export async function deleteAccount(password) {
  await api("account", { method: "DELETE", body: { password } });
  sync = {};
  saveSync();
  setSession("", null);
}

// ------------------------------------------------------------------ library sync

/** The parts of the app's state that belong to the account (not to this device). */
export const SYNCED = ["liked", "playlists", "plays", "recents", "history", "favArtists", "fxPresets", "libRemoved", "settings"];
const DEVICE_SETTINGS = ["volume", "sidebarCollapsed", "rightPanel"];

export function pick(S) {
  const out = {};
  for (const k of SYNCED) out[k] = S[k];
  out.settings = { ...S.settings };
  for (const k of DEVICE_SETTINGS) delete out.settings[k];
  return out;
}

/** Combine two libraries (a device that was offline, or first sign-in): keep everything from both. */
export function merge(a, b) {
  const out = { ...a };
  const byKey = (arr, key) => new Map((arr || []).map((x) => [x[key], x]));
  const liked = byKey(a.liked, "id");
  for (const x of b.liked || []) if (!liked.has(x.id)) liked.set(x.id, x);
  out.liked = [...liked.values()].sort((x, y) => (x.at < y.at ? -1 : 1));
  const pls = byKey(a.playlists, "id");
  for (const p of b.playlists || []) {
    const mine = pls.get(p.id);
    if (!mine) pls.set(p.id, p);
    else pls.set(p.id, { ...mine, trackIds: [...new Set([...(mine.trackIds || []), ...(p.trackIds || [])])] });
  }
  out.playlists = [...pls.values()];
  out.plays = { ...(b.plays || {}) };
  for (const [k, v] of Object.entries(a.plays || {})) out.plays[k] = Math.max(v, out.plays[k] || 0);
  const rec = byKey(a.recents, "key");
  for (const r of b.recents || []) if (!rec.has(r.key) || rec.get(r.key).at < r.at) rec.set(r.key, r);
  out.recents = [...rec.values()].sort((x, y) => (x.at < y.at ? 1 : -1)).slice(0, 30);
  out.history = [...(a.history || []), ...(b.history || [])].sort((x, y) => (x.at < y.at ? 1 : -1))
    .filter((h, i, arr) => i === 0 || h.at !== arr[i - 1].at || h.id !== arr[i - 1].id).slice(0, 300);
  out.favArtists = [...new Set([...(a.favArtists || []), ...(b.favArtists || [])])];
  const fx = byKey(a.fxPresets, "name");
  for (const p of b.fxPresets || []) if (!fx.has(p.name)) fx.set(p.name, p);
  out.fxPresets = [...fx.values()];
  out.libRemoved = { ...(b.libRemoved || {}), ...(a.libRemoved || {}) };
  out.settings = { ...(b.settings || {}), ...(a.settings || {}) };
  return out;
}

/**
 * Bring this device and the account in line. Returns the library to use here, or null when
 * nothing changed. `local` is pick(S).
 */
export async function pull(local) {
  if (!signedIn()) return null;
  const r = await api("data");
  if (!r.data) {            // a brand-new account: this device's library becomes the account's
    await push(local);
    return null;
  }
  if (sync.dirty) {         // changes here that never reached the server
    if ((r.updated || 0) <= (sync.updated || 0)) { await push(local); return null; } // nobody else changed it
    const merged = merge(local, r.data);  // another device did too: keep both sides
    await push(merged);
    return merged;
  }
  sync.updated = r.updated;
  saveSync();
  return r.data;
}

let pushTimer = null, pushing = null, pending = null;

/** Note a local change; it's sent to the account a moment later (batched). */
export function queuePush(getLocal) {
  if (!signedIn()) return;
  if (!sync.dirty) { sync.dirty = true; saveSync(); }
  clearTimeout(pushTimer);
  pushTimer = setTimeout(() => push(getLocal()).catch(() => { /* stays dirty; retried on the next change or launch */ }), 1500);
}

export async function push(data) {
  if (!signedIn()) return;
  if (pushing) { pending = data; return pushing; }
  pushing = api("data", { method: "PUT", body: { data } }).then((r) => {
    sync = { dirty: false, updated: r.updated };
    saveSync();
  }).finally(() => {
    pushing = null;
    if (pending) { const p = pending; pending = null; push(p); }
  });
  return pushing;
}

export const isDirty = () => !!sync.dirty;

/** Send any change still waiting (before signing out). */
export async function flush(getLocal) {
  clearTimeout(pushTimer);
  if (!signedIn()) return;
  if (pushing) await pushing.catch(() => {});
  if (sync.dirty) await push(getLocal()).catch(() => {});
}

/** Save the library now and wait for it (before asking the server to use something in it). */
export async function saveNow(getLocal) {
  clearTimeout(pushTimer);
  if (pushing) await pushing.catch(() => {});
  await push(getLocal());
}

// ------------------------------------------------------------------ shared catalog

const CATALOG_KEY = "nocturne.catalog";

/** The admin's lyric changes and removed songs; the last copy is kept for offline starts. */
export async function catalog() {
  try {
    const c = await api("catalog", { auth: false, timeout: 6000 });
    localStorage.setItem(CATALOG_KEY, JSON.stringify(c));
    return c;
  } catch {
    try { return JSON.parse(localStorage.getItem(CATALOG_KEY)) || { lyrics: {}, hidden: [] }; } catch { return { lyrics: {}, hidden: [] }; }
  }
}

export function cachedCatalog() {
  try { return JSON.parse(localStorage.getItem(CATALOG_KEY)) || { lyrics: {}, hidden: [] }; } catch { return { lyrics: {}, hidden: [] }; }
}

function remember(c) { localStorage.setItem(CATALOG_KEY, JSON.stringify(c)); }

export async function setLyrics(c, id, text) {
  await api("lyrics/" + encodeURIComponent(id), { method: "PUT", body: { text } });
  c.lyrics[id] = text;
  remember(c);
}

export async function resetLyrics(c, id) {
  await api("lyrics/" + encodeURIComponent(id), { method: "DELETE" });
  delete c.lyrics[id];
  remember(c);
}

export async function hideSong(c, id) {
  await api("hidden/" + encodeURIComponent(id), { method: "PUT" });
  if (!c.hidden.includes(id)) c.hidden.push(id);
  remember(c);
}

export async function unhideSong(c, id) {
  await api("hidden/" + encodeURIComponent(id), { method: "DELETE" });
  c.hidden = c.hidden.filter((x) => x !== id);
  remember(c);
}
