// Discord "Listening to Nocturne" from the browser, like the Android app: OAuth2 with PKCE
// (public client, no secret), then a gateway session that sets the presence while this tab is open.
// Discord's token and asset endpoints don't allow browser CORS, so worker/api.js relays those two calls.

const APP_ID = "1583122631429988518";
const SCOPES = "openid identify sdk.social_layer_presence";
const KEY = "nocturne.discord";
const PENDING = "nocturne.discord.pending";
const redirectUri = () => new URL("/player/", location.origin).href;

const listeners = new Set();
let error = null;
const emit = () => listeners.forEach((f) => f());
export const onChange = (f) => listeners.add(f);
export const lastError = () => error;
const setError = (e) => { error = e; emit(); };

const load = () => { try { return JSON.parse(localStorage.getItem(KEY)); } catch { return null; } };
const save = (a) => { a ? localStorage.setItem(KEY, JSON.stringify(a)) : localStorage.removeItem(KEY); emit(); };
export const user = () => load()?.username || null;
export const enabled = () => load()?.enabled !== false;

const b64url = (buf) => btoa(String.fromCharCode(...new Uint8Array(buf))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const random = (n) => b64url(crypto.getRandomValues(new Uint8Array(n)));

export async function signIn() {
  const verifier = random(48), state = random(24);
  const challenge = b64url(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier)));
  sessionStorage.setItem(PENDING, JSON.stringify({ verifier, state, back: location.hash }));
  const u = new URL("https://discord.com/oauth2/authorize");
  Object.entries({ client_id: APP_ID, response_type: "code", redirect_uri: redirectUri(), scope: SCOPES,
    state, code_challenge: challenge, code_challenge_method: "S256" }).forEach(([k, v]) => u.searchParams.set(k, v));
  location.assign(u.href);
}

async function relay(path, body, token) {
  const r = await fetch("/api/discord/" + path, {
    method: "POST",
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: "Bearer " + token } : {}) },
    body: JSON.stringify(body),
  });
  const data = await r.json().catch(() => ({}));
  if (!r.ok) throw Object.assign(new Error(data.error_description || data.error || "Discord HTTP " + r.status), { status: r.status });
  return data;
}

/** Call once at startup: finishes a sign-in if Discord just sent the browser back here. */
export async function finishSignIn() {
  const q = new URLSearchParams(location.search);
  if (!q.has("code") && !q.has("error")) return false;
  const pending = JSON.parse(sessionStorage.getItem(PENDING) || "null");
  sessionStorage.removeItem(PENDING);
  history.replaceState(null, "", location.pathname + (pending?.back || ""));
  if (q.get("error")) { setError(q.get("error") === "access_denied" ? "Discord sign-in was cancelled" : "Discord: " + (q.get("error_description") || q.get("error"))); return true; }
  if (!pending || q.get("state") !== pending.state) { setError("Discord sign-in didn't match. Try again."); return true; }
  try {
    const tok = await relay("token", { grant_type: "authorization_code", code: q.get("code"), code_verifier: pending.verifier, redirect_uri: redirectUri() });
    save({ access: tok.access_token, refresh: tok.refresh_token, expires: Date.now() + (tok.expires_in || 604800) * 1000,
      username: tok.username || "Discord", enabled: true });
    setError(null);
    if (last) show(...last);
  } catch (e) { setError("Couldn't connect to Discord: " + e.message); }
  return true;
}

export function signOut() { gateway.stop(); save(null); }
export function setEnabled(on) {
  const a = load(); if (!a) return;
  a.enabled = on; save(a);
  if (on && last) show(...last); else if (!on) gateway.stop();
}

let refreshing = null;
async function token() {
  const a = load(); if (!a) return null;
  if (a.expires - Date.now() > 60_000 || !a.refresh) return a.access;
  refreshing ||= relay("token", { grant_type: "refresh_token", refresh_token: a.refresh }).then((t) => {
    const n = { ...load(), access: t.access_token, refresh: t.refresh_token || a.refresh, expires: Date.now() + (t.expires_in || 604800) * 1000 };
    save(n); return n.access;
  }).catch((e) => {
    if (e.status === 400 || e.status === 401) { save(null); setError("Discord disconnected. Connect again in Settings."); }
    return null;
  }).finally(() => { refreshing = null; });
  return refreshing;
}

// ------------------------------------------------------------------ what's playing
let last = null, debounce = 0;
/** song: { title, artist, album, art, durationMs } or null */
export function nowPlaying(song, playing, positionMs) {
  last = [song, playing, positionMs];
  clearTimeout(debounce);
  debounce = setTimeout(() => show(song, playing, positionMs), 600);
}

const images = new Map();
async function imageFor(tok, url) {
  if (!/^https:\/\//.test(url)) return null;
  if (images.has(url)) return images.get(url);
  try {
    const r = await relay("assets", { urls: [url] }, tok);
    const p = r?.[0]?.external_asset_path;
    const v = p ? "mp:" + p : null;
    images.set(url, v); return v;
  } catch { return null; }
}

async function show(song, playing) {
  if (!user() || !enabled()) { gateway.stop(); return; }
  if (!song || !playing) { gateway.clear(); return; }
  const tok = await token(); if (!tok) return;
  const start = Date.now() - (last?.[2] || 0);
  const activity = { name: "Nocturne", type: 2, application_id: APP_ID, platform: "desktop",
    details: song.title.slice(0, 128), state: song.artist.slice(0, 128),
    timestamps: song.durationMs > 0 ? { start, end: start + song.durationMs } : { start } };
  const img = song.art && await imageFor(tok, song.art);
  if (img) activity.assets = { large_image: img, large_text: (song.album || song.title).slice(0, 128) };
  gateway.set(tok, activity);
}

// ------------------------------------------------------------------ gateway
const gateway = (() => {
  let ws = null, ready = false, seq = null, beat = 0, tok = null, pending = null, retries = 0, idle = 0;
  const send = (op, d) => ws?.readyState === 1 && ws.send(JSON.stringify({ op, d }));
  const presence = () => send(3, { since: null, afk: false, status: "online", activities: pending ? [pending] : [] });
  function close() {
    clearInterval(beat); clearTimeout(beat); ready = false; seq = null;
    if (ws) { ws.onclose = ws.onmessage = null; try { ws.close(1000); } catch { /* already closed */ } ws = null; }
  }
  function open() {
    close();
    const s = ws = new WebSocket("wss://gateway.discord.gg/?v=9&encoding=json");
    s.onmessage = (e) => {
      const m = JSON.parse(e.data);
      if (m.s != null) seq = m.s;
      if (m.op === 10) {
        const every = m.d.heartbeat_interval;
        beat = setTimeout(() => { send(1, seq); beat = setInterval(() => send(1, seq), every); }, every * Math.random());
        send(2, {
          token: "Bearer " + tok,
          capabilities: (1 << 4) | (1 << 5) | (1 << 12) | (1 << 16),
          intents: (1 << 12) | (1 << 18) | (1 << 19) | (1 << 22) | (1 << 23) | (1 << 27) | (1 << 28) | (1 << 29),
          properties: { os: navigator.platform || "Web", browser: "Nocturne", device: "",
            browser_user_agent: "Nocturne", browser_version: "1.0", client_version: "1.0",
            client_build_number: 1, native_build_number: 1, release_channel: "unknown" },
        });
      } else if (m.op === 0 && m.t === "READY") { ready = true; retries = 0; presence(); }
      else if (m.op === 1) send(1, seq);
      else if (m.op === 7 || (m.op === 9 && m.d)) { close(); setTimeout(() => pending && !ws && open(), 2000); }
      else if (m.op === 9) { close(); setError("Discord rejected the session. Disconnect and connect again."); }
    };
    s.onclose = (e) => {
      if (s !== ws) return;
      close();
      if (e.code === 4004) setError("Discord turned down the connection. Disconnect and connect again.");
      else if (pending && retries < 6) setTimeout(() => pending && !ws && open(), 2000 * 2 ** retries++);
    };
  }
  return {
    set(t, activity) {
      pending = activity; clearTimeout(idle);
      if (!ws || t !== tok) { tok = t; open(); } else if (ready) presence();
    },
    clear() { pending = null; if (ready) presence(); clearTimeout(idle); idle = setTimeout(() => this.stop(), 5 * 60_000); },
    stop() { pending = null; if (ready) presence(); close(); },
  };
})();
