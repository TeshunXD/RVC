// Accounts and the shared catalog, on Cloudflare D1 (binding DB).
//
//   POST   /api/signup          {username, password, code?}  → {token, user}
//   POST   /api/login           {username, password}         → {token, user}
//   POST   /api/logout
//   GET    /api/me                                           → {user}
//   POST   /api/password        {old, password}
//   DELETE /api/account         {password}
//   GET    /api/data                                         → {data, updated}
//   PUT    /api/data            {data}                       → {updated}
//   GET    /api/catalog                                      → {lyrics: {id: text}, hidden: [id]}
//   PUT    /api/lyrics/:id      {text}        admin only
//   DELETE /api/lyrics/:id                    admin only (back to the original lyrics)
//   PUT    /api/hidden/:id                    admin only (removes a song for everyone)
//   DELETE /api/hidden/:id                    admin only (puts it back)
//
// Profiles, public play counts, likes, follows and personal stats are in worker/social.js.
// Verified artist accounts and artist stats are in worker/artists.js.
//
// Sessions are random bearer tokens (only their SHA-256 is stored), so the same API works from
// the website and from the Android app, whose page lives on another origin.

import { handleSocial, beforeSave, afterSave, forgetAccount } from "./social.js";
import { handleArtists } from "./artists.js";

export const ADMIN = "teshun";
const SESSION_DAYS = 90;
const MAX_DATA = 512 * 1024;
const MAX_LYRICS = 64 * 1024;
const ITERATIONS = 100000; // the most PBKDF2 rounds Workers allow

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, PUT, DELETE, OPTIONS",
  "Access-Control-Allow-Headers": "Authorization, Content-Type",
  "Access-Control-Max-Age": "86400",
};

const json = (body, status = 200, extra = {}) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store", ...CORS, ...extra } });
const fail = (status, error) => json({ error }, status);

const enc = new TextEncoder();
const hex = (buf) => [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
const unhex = (s) => new Uint8Array(s.match(/../g).map((h) => parseInt(h, 16)));
const sha256 = async (s) => hex(await crypto.subtle.digest("SHA-256", enc.encode(s)));
const now = () => Date.now();

async function hashPassword(password, saltHex = null, iterations = ITERATIONS) {
  const salt = saltHex ? unhex(saltHex) : crypto.getRandomValues(new Uint8Array(16));
  const key = await crypto.subtle.importKey("raw", enc.encode(password), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt, iterations }, key, 256);
  return `pbkdf2$${iterations}$${hex(salt)}$${hex(bits)}`;
}

async function checkPassword(password, stored) {
  const [, it, salt, want] = stored.split("$");
  const got = (await hashPassword(password, salt, +it)).split("$")[3];
  // compare without stopping at the first difference
  let diff = got.length ^ want.length;
  for (let i = 0; i < Math.min(got.length, want.length); i++) diff |= got.charCodeAt(i) ^ want.charCodeAt(i);
  return diff === 0;
}

const validName = (u) => typeof u === "string" && /^[A-Za-z0-9_.]{3,20}$/.test(u);
const validPassword = (p) => typeof p === "string" && p.length >= 8 && p.length <= 200;
const isAdmin = (user) => !!user && user.username.toLowerCase() === ADMIN;
const publicUser = (u) => ({ username: u.username, admin: isAdmin(u), created: u.created });

async function body(request) {
  try { return await request.json(); } catch { return {}; }
}

// Slow down password guessing: 10 failures per name or address in 15 minutes, then wait.
async function limited(env, key) {
  const row = await env.DB.prepare("SELECT count, first FROM attempts WHERE key = ?").bind(key).first();
  return row && row.count >= 10 && now() - row.first < 15 * 60000;
}
async function failed(env, key) {
  await env.DB.prepare(`INSERT INTO attempts (key, count, first) VALUES (?1, 1, ?2)
    ON CONFLICT(key) DO UPDATE SET count = CASE WHEN ?2 - first > 900000 THEN 1 ELSE count + 1 END,
      first = CASE WHEN ?2 - first > 900000 THEN ?2 ELSE first END`).bind(key, now()).run();
}

async function newSession(env, user) {
  const token = hex(crypto.getRandomValues(new Uint8Array(32)));
  await env.DB.prepare("INSERT INTO sessions (token, user_id, created, expires) VALUES (?, ?, ?, ?)")
    .bind(await sha256(token), user.id, new Date().toISOString(), now() + SESSION_DAYS * 86400000).run();
  return token;
}

async function currentUser(request, env) {
  const m = /^Bearer ([0-9a-f]{64})$/.exec(request.headers.get("Authorization") || "");
  if (!m) return null;
  const row = await env.DB.prepare(`SELECT u.id, u.username, u.pass, u.created, s.expires, s.token FROM sessions s
    JOIN users u ON u.id = s.user_id WHERE s.token = ?`).bind(await sha256(m[1])).first();
  if (!row || row.expires < now()) return null;
  return row;
}

export async function handleApi(request, env) {
  if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: CORS });
  if (!env.DB) return fail(503, "Accounts aren't set up on this server");
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, "");
  const method = request.method;
  const ip = request.headers.get("CF-Connecting-IP") || "?";
  try {
    // ---------------------------------------------------------------- Discord relay (player/js/discord.js)
    // Discord's token and asset endpoints refuse browser CORS. Public client with PKCE: no secret here.
    if (path === "/api/discord/token" && method === "POST") return discordToken(await body(request), url.origin);
    if (path === "/api/discord/assets" && method === "POST") return discordAssets(request, await body(request));

    // ---------------------------------------------------------------- accounts
    if (path === "/api/signup" && method === "POST") {
      const { username, password, code } = await body(request);
      if (!validName(username)) return fail(400, "Usernames are 3–20 letters, numbers, dots or underscores");
      if (!validPassword(password)) return fail(400, "Passwords need at least 8 characters");
      if (await limited(env, "ip:" + ip)) return fail(429, "Too many tries. Wait 15 minutes");
      if (username.toLowerCase() === ADMIN) {
        // the admin name is reserved for its owner: it needs the one-time setup code
        const claim = await env.DB.prepare("SELECT value FROM meta WHERE key = 'admin_claim'").first();
        if (!claim || !code || (await sha256(String(code).trim().toUpperCase())) !== claim.value) {
          await failed(env, "ip:" + ip);
          return fail(403, "That username is reserved");
        }
      }
      const taken = await env.DB.prepare("SELECT 1 FROM users WHERE username = ?").bind(username).first();
      if (taken) return fail(409, "That username is taken");
      const created = new Date().toISOString();
      const res = await env.DB.prepare("INSERT INTO users (username, pass, created) VALUES (?, ?, ?)")
        .bind(username, await hashPassword(password), created).run();
      if (username.toLowerCase() === ADMIN) await env.DB.prepare("DELETE FROM meta WHERE key = 'admin_claim'").run();
      const user = { id: res.meta.last_row_id, username, created };
      return json({ token: await newSession(env, user), user: publicUser(user) }, 201);
    }

    if (path === "/api/login" && method === "POST") {
      const { username, password } = await body(request);
      if (typeof username !== "string" || typeof password !== "string") return fail(400, "Enter your username and password");
      const keyU = "u:" + username.toLowerCase(), keyI = "ip:" + ip;
      if (await limited(env, keyU) || await limited(env, keyI)) return fail(429, "Too many tries. Wait 15 minutes");
      const user = await env.DB.prepare("SELECT id, username, pass, created FROM users WHERE username = ?").bind(username).first();
      if (!user || !(await checkPassword(password, user.pass))) {
        await failed(env, keyU);
        await failed(env, keyI);
        return fail(401, "Wrong username or password");
      }
      await env.DB.prepare("DELETE FROM attempts WHERE key = ?").bind(keyU).run();
      return json({ token: await newSession(env, user), user: publicUser(user) });
    }

    if (path === "/api/catalog" && method === "GET") {
      const ly = await env.DB.prepare("SELECT track_id, text FROM lyrics").all();
      const hid = await env.DB.prepare("SELECT track_id FROM hidden").all();
      const lyrics = {};
      for (const r of ly.results) lyrics[r.track_id] = r.text;
      return json({ lyrics, hidden: hid.results.map((r) => r.track_id) });
    }

    // ---------------------------------------------------------------- profiles, plays and stats
    const social = await handleSocial({ request, env, path, method, url, json, fail, body, isAdmin, cors: CORS, getUser: () => currentUser(request, env) });
    if (social) return social;
    const artists = await handleArtists({ request, env, path, method, json, fail, body, isAdmin, ip, getUser: () => currentUser(request, env) });
    if (artists) return artists;

    // ---------------------------------------------------------------- signed in from here
    const user = await currentUser(request, env);
    if (!user) return fail(401, "Sign in again");

    if (path === "/api/me" && method === "GET") return json({ user: publicUser(user) });

    if (path === "/api/logout" && method === "POST") {
      await env.DB.prepare("DELETE FROM sessions WHERE token = ?").bind(user.token).run();
      return json({ ok: true });
    }

    if (path === "/api/password" && method === "POST") {
      const { old, password } = await body(request);
      if (!(await checkPassword(String(old || ""), user.pass))) return fail(403, "Your current password is wrong");
      if (!validPassword(password)) return fail(400, "Passwords need at least 8 characters");
      await env.DB.prepare("UPDATE users SET pass = ? WHERE id = ?").bind(await hashPassword(password), user.id).run();
      // sign out everywhere else
      await env.DB.prepare("DELETE FROM sessions WHERE user_id = ? AND token != ?").bind(user.id, user.token).run();
      return json({ ok: true });
    }

    if (path === "/api/account" && method === "DELETE") {
      const { password } = await body(request);
      if (!(await checkPassword(String(password || ""), user.pass))) return fail(403, "Wrong password");
      await forgetAccount(env, user.id);
      await env.DB.batch([
        env.DB.prepare("DELETE FROM sessions WHERE user_id = ?").bind(user.id),
        env.DB.prepare("DELETE FROM userdata WHERE user_id = ?").bind(user.id),
        env.DB.prepare("DELETE FROM users WHERE id = ?").bind(user.id),
      ]);
      return json({ ok: true });
    }

    if (path === "/api/data" && method === "GET") {
      const row = await env.DB.prepare("SELECT data, updated FROM userdata WHERE user_id = ?").bind(user.id).first();
      return json(row ? { data: JSON.parse(row.data), updated: row.updated } : { data: null, updated: 0 });
    }

    if (path === "/api/data" && method === "PUT") {
      const text = await request.text();
      if (text.length > MAX_DATA) return fail(413, "Too much data");
      let data;
      try { data = JSON.parse(text).data; } catch { return fail(400, "Bad data"); }
      if (!data || typeof data !== "object") return fail(400, "Bad data");
      await beforeSave(env, user);
      const updated = now();
      await env.DB.prepare(`INSERT INTO userdata (user_id, data, updated) VALUES (?1, ?2, ?3)
        ON CONFLICT(user_id) DO UPDATE SET data = ?2, updated = ?3`).bind(user.id, JSON.stringify(data), updated).run();
      await afterSave(env, user, data);
      return json({ updated });
    }

    // ---------------------------------------------------------------- admin: songs and lyrics
    const m = /^\/api\/(lyrics|hidden)\/(.+)$/.exec(path);
    if (m) {
      if (!isAdmin(user)) return fail(403, "Only the admin can change songs and lyrics");
      const id = decodeURIComponent(m[2]);
      if (id.length > 200) return fail(400, "Bad song");
      if (m[1] === "lyrics" && method === "PUT") {
        const { text } = await body(request);
        if (typeof text !== "string" || text.length > MAX_LYRICS) return fail(400, "Bad lyrics");
        await env.DB.prepare(`INSERT INTO lyrics (track_id, text, updated, by) VALUES (?1, ?2, ?3, ?4)
          ON CONFLICT(track_id) DO UPDATE SET text = ?2, updated = ?3, by = ?4`).bind(id, text, now(), user.username).run();
        return json({ ok: true });
      }
      if (m[1] === "lyrics" && method === "DELETE") {
        await env.DB.prepare("DELETE FROM lyrics WHERE track_id = ?").bind(id).run();
        return json({ ok: true });
      }
      if (m[1] === "hidden" && method === "PUT") {
        await env.DB.prepare("INSERT OR REPLACE INTO hidden (track_id, at, by) VALUES (?, ?, ?)").bind(id, now(), user.username).run();
        return json({ ok: true });
      }
      if (m[1] === "hidden" && method === "DELETE") {
        await env.DB.prepare("DELETE FROM hidden WHERE track_id = ?").bind(id).run();
        return json({ ok: true });
      }
    }
    return fail(404, "Not found");
  } catch (e) {
    return fail(500, "Server error");
  }
}

const DISCORD_APP_ID = "1583122631429988518";

async function discordToken(b, origin) {
  const form = new URLSearchParams({ client_id: DISCORD_APP_ID });
  if (b.grant_type === "authorization_code") {
    if (![origin, "https://nocturnemusic.pages.dev"].some((o) => b.redirect_uri === o + "/player/")) return fail(400, "Bad redirect");
    for (const k of ["grant_type", "code", "code_verifier", "redirect_uri"]) {
      if (typeof b[k] !== "string" || b[k].length > 512) return fail(400, "Bad request");
      form.set(k, b[k]);
    }
  } else if (b.grant_type === "refresh_token" && typeof b.refresh_token === "string" && b.refresh_token.length < 512) {
    form.set("grant_type", "refresh_token"); form.set("refresh_token", b.refresh_token);
  } else return fail(400, "Bad request");
  const r = await fetch("https://discord.com/api/oauth2/token", { method: "POST", body: form,
    headers: { "Content-Type": "application/x-www-form-urlencoded", Accept: "application/json" } });
  const tok = await r.json().catch(() => ({}));
  if (!r.ok) return json(tok, r.status);
  const me = await fetch("https://discord.com/api/v10/users/@me", { headers: { Authorization: "Bearer " + tok.access_token } })
    .then((x) => x.ok ? x.json() : {}).catch(() => ({}));
  return json({ access_token: tok.access_token, refresh_token: tok.refresh_token, expires_in: tok.expires_in,
    username: me.global_name || me.username || null });
}

async function discordAssets(request, b) {
  const auth = request.headers.get("Authorization") || "";
  const urls = Array.isArray(b.urls) ? b.urls.filter((u) => typeof u === "string" && u.startsWith("https://")).slice(0, 2) : [];
  if (!/^Bearer [\w.-]{10,200}$/.test(auth) || !urls.length) return fail(400, "Bad request");
  const r = await fetch(`https://discord.com/api/v10/applications/${DISCORD_APP_ID}/external-assets`, {
    method: "POST", headers: { Authorization: auth, "Content-Type": "application/json" }, body: JSON.stringify({ urls }) });
  return json(await r.json().catch(() => ({})), r.status);
}
