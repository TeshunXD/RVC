// Pages about people and numbers: profiles, public playlists, your listening stats, the monthly and
// yearly recap, and the chart. app.js passes in its helpers (init) and calls the views when routing.
import * as social from "./social.js";
import * as account from "./account.js";
import { icon } from "./icons.js";
import { seal } from "./artists.js";

let A; // app.js helpers
export function init(app) { A = app; }

export const n = (x) => (x || 0).toLocaleString();
export const many = (x, w) => `${n(x)} ${w}${x === 1 ? "" : "s"}`;
export const enc = encodeURIComponent;
export const e = (s) => A.esc(s);
export const back = (color) => { A.setPageColor(color || "#1d1530"); return `<div class="page-bg"></div>`; };
const spinner = `<div class="empty-state"><p>Loading…</p></div>`;
/** Something from the server that isn't here (yet): loading, offline, or an error. */
export const waiting = (c, title) => (c.error ? A.emptyState(title, e(c.error.message), c.error.status ? "" : `<button class="pill-btn" data-act="page-retry">Try again</button>`) : spinner);

export const face = (p, cls = "") => {
  const url = social.pictureUrl(p);
  return `<span class="face ${cls}">${url ? `<img src="${e(url)}" alt="">` : `<span>${e([...(p.name || p.username || "?")][0].toUpperCase())}</span>`}</span>`;
};
export const personCard = (p) => `<div class="card person" data-href="#/u/${enc(p.username)}"><div class="art">${face(p, "fill")}</div><div class="t">${e(p.name)}</div><div class="s">Profile</div></div>`;

/* ------------------------------------------------------------------ numbers on songs, albums and artists */
/** "1,234 plays · 12 likes" for a song or a list of songs; "" when unknown or nobody has played it. */
export function countsText(tracks) {
  const t = social.total([].concat(tracks));
  if (!t || (!t.plays && !t.likes)) return "";
  return [many(t.plays, "play"), t.likes ? many(t.likes, "like") : ""].filter(Boolean).join(" · ");
}
export const listenersText = (name) => { const a = social.artist(name); return a ? many(a.listeners, "monthly listener") : ""; };
export function artistText(name) {
  const a = social.artist(name);
  return a ? [many(a.plays, "total play"), many(a.followers, "follower")].join(" · ") : "";
}

/* ------------------------------------------------------------------ things you can play from these pages */
const inLibrary = (ids) => ids.filter((id) => A.byId.has(id));
/** Song lists on these pages, for the player: "chart", "top:<range>", "recap:<period>", "people:<user>/likes|top|pl/<id>". */
export function coll(type, arg) {
  const make = (name, ids, href, sub, extra = {}) => ({ key: arg ? `${type}:${arg}` : type, type, name, kind: "Playlist", ids: inLibrary(ids), href, sub, desc: sub, owner: "", art: A.cover(type + ":" + arg, { title: name, subtitle: sub }), ...extra });
  if (type === "chart") return make("Top songs", social.chart().map((x) => x.id), "#/chart", `Most played on ${A.APP_NAME}, last ${social.chartDays()} days`);
  if (type === "top") return make("Your top songs", (social.peek(statsPath())?.ranges[arg]?.songs || []).map(([id]) => id), "#/stats", "From your listening");
  if (type === "recap") return make("Recap", (social.peek(recapPath(arg))?.songs || []).map(([id]) => id), "#/recap/" + arg, "Your recap");
  if (type === "people") {
    const [user, what, id] = arg.split("/");
    const p = social.peek("u/" + user.toLowerCase());
    if (!p) return null;
    if (what === "likes") return make(`${p.name}'s liked songs`, p.likes || [], `#/u/${enc(user)}`, "Liked songs");
    if (what === "top") return make(`${p.name}'s top songs`, activityOf(p).songs.map(([x]) => x), `#/u/${enc(user)}`, "Top songs");
    const pl = p.playlists.find((x) => x.id === id);
    return pl ? make(pl.name, pl.trackIds, `#/u/${enc(user)}/${enc(id)}`, `Playlist by ${p.name}`, { desc: pl.description, art: listArt(pl) }) : null;
  }
  return null;
}
const listArt = (pl) => (pl.picture ? { url: social.pictureUrl(pl), color: "rgb(70,70,80)" } : A.byId.has(pl.trackIds[0]) ? A.trackArt(A.byId.get(pl.trackIds[0])) : A.cover("playlist:" + pl.id, { title: pl.name, subtitle: "Playlist" }));

/** A numbered song list with its own number at the end of each row (your plays, everyone's plays…). */
export function songList(key, rows, label) {
  const list = rows.filter(([id]) => A.byId.has(id));
  if (!list.length) return "";
  return `<div class="tracks counted" data-ctx="${e(key)}">${list.map(([id, c], i) => A.trackRow(A.byId.get(id), i, { ctx: key, compact: true, count: c, countLabel: label })).join("")}</div>`;
}

/* ------------------------------------------------------------------ chart */
export function viewChart() {
  const rows = social.chart().map((x) => [x.id, x.plays]).filter(([id]) => A.byId.has(id));
  const first = A.byId.get(rows[0]?.[0]);
  const top = back(first ? A.trackArt(first).color : "");
  return `${top}<div class="view-pad"><div class="page-head row-head"><div><h1>Top songs</h1><p>What everyone on ${A.APP_NAME} played most in the last ${social.chartDays()} days.</p></div>${rows.length ? A.playBtn("chart", "lg") : ""}</div></div>
    ${rows.length ? songList("chart", rows, "play") : A.emptyState("No plays yet", social.ready() ? "Songs show up here once people signed in to an account have played them." : "The chart needs an internet connection.")}`;
}
/** Home and Discover: the first five songs of the chart. */
export function chartShelf() {
  const rows = social.chart().slice(0, 5).map((x) => [x.id, x.plays]);
  const list = songList("chart", rows, "play");
  return list ? `<section class="shelf"><div class="shelf-head"><div><h2>Top songs on ${A.APP_NAME}</h2><p class="why">Most played by everyone in the last ${social.chartDays()} days</p></div><a class="more" href="#/chart">Show all</a></div>${list}</section>` : "";
}
/** People you can look at: Discover (everyone public) and search (matching names). */
export function peopleShelf(q = "") {
  if (!account.hasServer()) return "";
  const c = social.load("people?q=" + enc(q.trim().toLowerCase()), 5 * 60000);
  const list = (c.data?.people || []).filter((p) => q || p.username !== account.currentUser()?.username);
  return A.shelf(q ? "Profiles" : `People on ${A.APP_NAME}`, list.map(personCard));
}

/* ------------------------------------------------------------------ profiles */
function activityOf(p) {
  const a = p.activity;
  if (!a) return { songs: [], artists: [], when: "" };
  return a.month.plays ? { ...a.month, when: "Last 28 days" } : { ...a.all, when: "All time" };
}

export function viewUser(arg) {
  const [user, listId] = arg.split("/");
  const c = social.load("u/" + user.toLowerCase(), 30000), p = c.data;
  if (!p) return `${back()}<div class="view-pad">${waiting(c, "Can't show this profile")}</div>`;
  if (listId) return viewList(p, listId);
  const act = activityOf(p), mine = p.you ? social.mine() : null;
  const pic = social.pictureUrl(p);
  const top = back("#2a2140");
  const facts = [many(p.followers, "follower"), `${n(p.following)} following`, p.playlists.length ? many(p.playlists.length, "public playlist") : ""].filter(Boolean).join(" · ");
  const likes = p.likes ? inLibrary(p.likes) : [];
  const nothing = !likes.length && !act.songs.length && !p.playlists.length;
  const buttons = p.you
    ? `<button class="pill-btn" data-act="profile-edit">${icon("edit")} Edit profile</button><a class="pill-btn ghost" href="#/stats">Your stats</a>`
    : `<button class="pill-btn ${p.followed ? "ghost" : ""}" data-act="follow-user" data-user="${e(p.username)}" data-on="${p.followed ? "" : 1}">${p.followed ? "Following" : "Follow"}</button>`;
  return `${top}<div class="view-pad">
    <div class="p-head">${face(p, "huge")}<div class="p-info"><small>Profile</small><h1>${e(p.name)}</h1><p class="p-user">@${e(p.username)}</p>
      ${p.bio ? `<p class="p-bio">${e(p.bio)}</p>` : ""}<p class="p-facts">${facts}</p>${p.verified?.length ? `<p class="p-facts p-artist">${seal(p.verified[0])} Verified artist: ${p.verified.map((a) => `<a href="#/artist/${enc(a)}">${e(a)}</a>`).join(", ")}</p>` : ""}</div></div>
    <div class="p-actions">${buttons}${p.public ? `<button class="pill-btn ghost" data-act="copy-link" data-link="#/u/${e(p.username)}">Copy link</button>` : ""}${account.isAdmin() && !p.you && (pic || p.bio || p.name !== p.username) ? `<button class="pill-btn ghost danger" data-act="profile-reset" data-user="${e(p.username)}">Clear name, bio and picture</button>` : ""}</div>
    ${p.you && !p.public ? `<div class="note-card">${icon("info")}<div><b>Only you can see this</b><p>Turn on your profile so other people can find you, follow you and see the songs you like. You choose what's shown.</p></div><button class="pill-btn" data-act="profile-share">Share my profile</button></div>` : ""}
    ${p.you && p.public && mine && !mine.showLikes ? `<div class="note-card">${icon("heart")}<div><b>Your liked songs are hidden</b><p>Show them here so other people can see what you like.</p></div><button class="pill-btn" data-act="likes-show">Show my likes</button></div>` : ""}
  </div>
    ${act.songs.length ? `<div class="view-pad p-sec"><div class="shelf-head"><div><h2>Top songs</h2><p class="why">${act.when}</p></div></div></div>${songList(`people:${p.username}/top`, act.songs.slice(0, 5), "play")}` : ""}
    <div class="view-pad p-sec">
    ${A.shelf("Top artists", act.artists.slice(0, 8).map(([name, c2]) => [A.coll("artist:" + name), c2]).filter(([x]) => x).map(([x, c2]) => A.card(x, { round: true, sub: many(c2, "play") })))}
    ${A.shelf("Public playlists", p.playlists.map((pl) => { const x = coll("people", `${p.username}/pl/${pl.id}`); return A.card(x, { sub: many(x.ids.length, "song") }); }))}
    </div>
    ${likes.length ? `<div class="view-pad p-sec"><div class="shelf-head"><div><h2>Liked songs</h2><p class="why">${many(likes.length, "song")}</p></div></div></div>${A.trackTable({ key: `people:${p.username}/likes`, ids: likes }, { compact: true })}` : ""}
    <div class="view-pad p-sec">${p.you && mine?.following.length ? A.shelf("People you follow", mine.following.map(personCard)) : ""}
    ${nothing && !p.you ? A.emptyState("Nothing shared yet", `${e(p.name)} hasn't shared any music here.`) : ""}</div>`;
}

function viewList(p, id) {
  const c = coll("people", `${p.username}/pl/${id}`);
  if (!c) return `${back()}<div class="view-pad">${A.emptyState("Can't show this playlist", "It's private or was deleted.", `<a class="pill-btn" href="#/u/${enc(p.username)}">Go to ${e(p.name)}</a>`)}</div>`;
  const top = back(c.art.color), secs = c.ids.reduce((s, x) => s + A.byId.get(x).duration, 0);
  return `${top}<div class="view-pad">
    <div class="p-head"><img class="p-cover" src="${e(c.art.url)}" alt=""><div class="p-info"><small>Public playlist</small><h1>${e(c.name)}</h1>${c.desc ? `<p class="p-bio">${e(c.desc)}</p>` : ""}
      <p class="p-facts"><a href="#/u/${enc(p.username)}">${e(p.name)}</a> · ${many(c.ids.length, "song")}${c.ids.length ? `, ${A.fmtLong(secs)}` : ""}</p></div></div>
    <div class="p-actions">${c.ids.length ? A.playBtn(c.key, "lg") : ""}${!p.you && c.ids.length ? `<button class="pill-btn ghost" data-act="list-save" data-ctx="${e(c.key)}">${icon("plus")} Add to your playlists</button>` : ""}<button class="pill-btn ghost" data-act="copy-link" data-link="#/u/${e(p.username)}/${e(id)}">Copy link</button></div></div>
    ${c.ids.length ? A.trackTable(c, { compact: true }) : A.emptyState("No songs yet", "Songs added to this playlist show up here.")}`;
}

/* ------------------------------------------------------------------ your stats */
const statsPath = () => "me/stats?tz=" + social.tz();
const recapPath = (p) => `me/recap?${p.length === 4 ? "year" : "month"}=${p}&tz=${social.tz()}`;
const RANGES = [["month", "4 weeks"], ["half", "6 months"], ["all", "All time"]];
export const date = (ms) => new Date(ms).toLocaleDateString(undefined, { month: "long", day: "numeric", year: "numeric" });
export const tile = (value, label) => `<div class="tile"><b>${value}</b><span>${label}</span></div>`;
export const signInFirst = (title, text) => `${back()}<div class="view-pad">${A.pageHead(title)}${A.emptyState("Sign in to see this", text, `<button class="pill-btn" data-act="account">Sign in</button>`)}</div>`;
/** One bar per day, the last one is today. `day(i)` names a day. */
export function bars(daily, day) {
  const max = Math.max(...daily);
  return `<div class="bars" role="img" aria-label="Plays per day, last 28 days. Most in one day: ${max}.">${daily.map((v, i) => `<div class="bar" data-tip="${day(i)}: ${many(v, "play")}">${v === max && daily.indexOf(max) === i ? `<em>${n(v)}</em>` : ""}<i style="height:${v ? Math.max(3, (v / max) * 100) : 0}%"></i></div>`).join("")}</div><div class="bars-x"><span>${day(0)}</span><span>Today</span></div>`;
}
let range = "month";
export const setRange = (r) => { range = r; };

function topShelves(r, key) {
  const albums = r.albums.map(([name, c]) => [A.coll("album:" + name), c]).filter(([x]) => x);
  const artists = r.artists.map(([name, c]) => [A.coll("artist:" + name), c]).filter(([x]) => x);
  return `${r.songs.length ? `<div class="view-pad p-sec"><div class="shelf-head"><h2>Top songs</h2></div></div>${songList(key, r.songs, "play")}` : ""}
    <div class="view-pad p-sec">${A.shelf("Top artists", artists.map(([x, c]) => A.card(x, { round: true, sub: many(c, "play") })))}
    ${A.shelf("Top albums", albums.map(([x, c]) => A.card(x, { sub: many(c, "play") })))}</div>`;
}

export function viewStats() {
  if (!account.signedIn()) return signInFirst("Your stats", "Your listening is counted on your account, so it follows you to every device.");
  const c = social.load(statsPath(), 60000), s = c.data;
  if (!s) return `${back()}<div class="view-pad">${A.pageHead("Your stats")}${waiting(c, "Can't load your stats")}</div>`;
  const r = s.ranges[range], days = { month: 28, half: 183 }[range];
  const partial = days && s.since && s.since > Date.now() - days * 864e5 ? `Counted from ${date(s.since)}.` : "";
  const mins = s.minutesSince && r.plays ? `Minutes are measured from ${date(s.minutesSince)}.` : "";
  const max = Math.max(...s.daily), day = (i) => new Date(Date.now() - (27 - i) * 864e5).toLocaleDateString(undefined, { weekday: "short", month: "short", day: "numeric" });
  const first = A.byId.get(r.songs[0]?.[0]);
  const top = back(first ? A.trackArt(first).color : "");
  return `${top}<div class="view-pad">
    <div class="page-head row-head"><div><h1>Your stats</h1><p>Songs from the ${A.APP_NAME} library you played while signed in. Only you see this page.</p></div>${s.since ? `<a class="pill-btn" href="#/recap/${thisMonth()}">${icon("sparkle")} Your recap</a>` : ""}</div>
    <div class="chips page-chips">${RANGES.map(([v, l]) => `<button class="chip ${range === v ? "on" : ""}" data-act="stats-range" data-v="${v}">${l}</button>`).join("")}</div>
    ${r.plays ? `<div class="tiles">${s.minutesSince ? tile(n(r.minutes), r.minutes === 1 ? "minute" : "minutes") : ""}${tile(n(r.plays), r.plays === 1 ? "play" : "plays")}${tile(n(r.songCount), r.songCount === 1 ? "song" : "songs")}${tile(n(r.artistCount), r.artistCount === 1 ? "artist" : "artists")}${tile(n(s.streak.now), "day streak")}${s.streak.longest > s.streak.now ? tile(n(s.streak.longest), "longest streak, 6 months") : ""}</div>
      ${partial || mins ? `<p class="fine">${[partial, mins].filter(Boolean).join(" ")}</p>` : ""}` : A.emptyState("Nothing played in this time", "Play a song for 30 seconds and it counts here.", `<a class="pill-btn" href="#/discover">Find something to play</a>`)}
    ${max && range === "month" ? `<section class="shelf"><div class="shelf-head"><h2>Plays per day</h2></div>${bars(s.daily, day)}</section>` : ""}
  </div>${topShelves(r, "top:" + range)}`;
}

/* ------------------------------------------------------------------ recap */
const thisMonth = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`; };
const periodName = (p) => (p.length === 4 ? p : new Date(+p.slice(0, 4), +p.slice(5) - 1, 1).toLocaleDateString(undefined, { month: "long", year: "numeric" }));
/** The years and months there's anything to look back on, newest first. */
function periods(since) {
  const out = [], from = new Date(since || Date.now()), d = new Date();
  for (let y = d.getFullYear(); y >= from.getFullYear(); y--) {
    out.push(String(y));
    for (let m = y === d.getFullYear() ? d.getMonth() : 11; m >= (y === from.getFullYear() ? from.getMonth() : 0); m--) out.push(`${y}-${String(m + 1).padStart(2, "0")}`);
  }
  return out.slice(0, 40);
}

export function viewRecap(arg) {
  if (!account.signedIn()) return signInFirst("Your recap", "Your recap is made from what you play while signed in.");
  const p = /^20\d\d(-(0[1-9]|1[0-2]))?$/.test(arg) ? arg : thisMonth();
  const c = social.load(recapPath(p), 60000), r = c.data;
  if (!r) return `${back()}<div class="view-pad">${A.pageHead("Your recap")}${waiting(c, "Can't load your recap")}</div>`;
  const song = A.byId.get(r.songs[0]?.[0]), art = r.artists[0] && A.coll("artist:" + r.artists[0][0]);
  const top = back(song ? A.trackArt(song).color : "");
  const found = inLibrary(r.discovered);
  const running = Date.now() < r.to;
  const notes = [running ? "So far." : "", r.since > r.from && r.plays ? `Counted from ${date(r.since)}.` : "", r.partMinutes && r.minutes ? "Minutes don't include plays from before listening time was measured." : ""].filter(Boolean).join(" ");
  const best = r.bestDay && new Date(r.bestDay.day + "T12:00:00").toLocaleDateString(undefined, { weekday: "long", month: "long", day: "numeric" });
  return `${top}<div class="view-pad"><div class="page-head"><h1>${e(periodName(p))}</h1><p>Your recap${notes ? ". " + notes : ""}</p></div>
    <div class="chips page-chips">${periods(r.since).map((x) => `<a class="chip ${x === p ? "on" : ""}" href="#/recap/${x}">${e(periodName(x))}</a>`).join("")}</div>
    ${!r.plays ? A.emptyState("Nothing played", `You didn't play anything from the ${A.APP_NAME} library in ${e(periodName(p))}.`) : `
    <div class="recap">
      ${song ? `<div class="recap-card" data-href="#/album/${enc(song.album)}"><img src="${A.trackArt(song).url}" alt=""><div><small>Your top song</small><b>${e(song.title)}</b><span>${many(r.songs[0][1], "play")}</span></div></div>` : ""}
      ${art ? `<div class="recap-card" data-href="${art.href}"><img class="round-img" src="${art.art.url}" alt=""><div><small>Your top artist</small><b>${e(art.name)}</b><span>${many(r.artists[0][1], "play")}</span></div></div>` : ""}
    </div>
    <div class="tiles">${r.minutes ? tile(n(r.minutes), r.minutes === 1 ? "minute" : "minutes") : ""}${tile(n(r.plays), r.plays === 1 ? "play" : "plays")}${tile(n(r.days), r.days === 1 ? "day with music" : "days with music")}${found.length ? tile(n(found.length), found.length === 1 ? "song played for the first time" : "songs played for the first time") : ""}</div>
    ${best && r.days > 1 ? `<p class="fine">Your biggest day was ${best}, with ${many(r.bestDay.plays, "play")}.</p>` : ""}`}
  </div>${r.plays ? topShelves(r, "recap:" + p) : ""}`;
}

/* ------------------------------------------------------------------ editing your profile */
/** Square and shrink a picture so it's quick to load, and drop anything hidden in the file (like where it was taken). */
async function shrink(file) {
  const img = await createImageBitmap(file);
  const side = Math.min(img.width, img.height), size = 320, c = document.createElement("canvas");
  c.width = c.height = size;
  const g = c.getContext("2d");
  g.fillStyle = "#000"; g.fillRect(0, 0, size, size);
  g.imageSmoothingQuality = "high";
  g.drawImage(img, (img.width - side) / 2, (img.height - side) / 2, side, side, 0, 0, size, size);
  return c.toDataURL("image/jpeg", 0.86);
}

const sw = (k, on, title, text) => `<div class="row"><div class="lbl"><b>${title}</b><small>${text}</small></div><button type="button" class="switch ${on ? "on" : ""}" role="switch" aria-checked="${!!on}" aria-label="${title}" data-sw="${k}"></button></div>`;
/** Name, picture, bio and who sees what. `share` starts with the profile and likes switched on, for you to check and save. */
export async function editProfile({ share = false } = {}) {
  if (!account.signedIn()) return A.toast("Sign in to set up a profile");
  const p = await social.loadMine();
  if (!p) return A.toast("Can't reach the server. Check your connection");
  const st = { public: share || p.public, showLikes: share || p.showLikes, showActivity: p.showActivity };
  let picture; // undefined = unchanged, null = remove, "data:…" = new
  const m = A.modal(`<div class="modal-head"><h2>${share ? "Share your profile" : "Edit profile"}</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <div class="pic-row"><span class="pic-now">${face(p, "big")}</span><div><button type="button" class="pill-btn" data-p="pick">${icon("upload")} Choose picture</button> <button type="button" class="pill-btn ghost" data-p="none">Remove</button><small>A square picture works best.</small></div><input type="file" accept="image/*" hidden></div>
    <form class="acct-form"><label>Name<input class="field" name="name" maxlength="30" autocomplete="off" value="${e(p.name)}"></label>
      <label>Bio<textarea class="field bio" name="bio" maxlength="160" rows="2" placeholder="A line about you">${e(p.bio)}</textarea></label>
      <h3>What other people see</h3>
      ${sw("public", st.public, "Public profile", "Your name, picture, bio, follower counts and the playlists you make public")}
      <div class="sw-more">${sw("showLikes", st.showLikes, "Liked songs", "The songs in your Liked Songs, on your profile")}
      ${sw("showActivity", st.showActivity, "Listening activity", "Your top songs and artists, on your profile")}</div>
      <p class="fine">Songs and artists show how many plays and likes they have in total, never who they came from.</p>
      <p class="form-err" role="alert"></p><button class="btn accent wide" type="submit">Save</button></form>`, { wide: true });
  const el = m.el, $ = (s) => el.querySelector(s), err = $(".form-err"), input = $("input[type=file]"), form = $("form");
  const paint = () => {
    el.querySelectorAll("[data-sw]").forEach((b) => { const on = st[b.dataset.sw]; b.classList.toggle("on", on); b.setAttribute("aria-checked", on); });
    $(".sw-more").classList.toggle("off", !st.public);
    $(".pic-now").innerHTML = picture ? `<span class="face big"><img src="${picture}" alt=""></span>` : face(picture === null ? { ...p, picture: null } : p, "big");
    $('[data-p="none"]').hidden = !(picture || (picture === undefined && p.picture));
  };
  paint();
  el.querySelectorAll("input, textarea").forEach((i) => i.addEventListener("keydown", (ev) => ev.stopPropagation()));
  input.addEventListener("change", async () => {
    const f = input.files[0];
    input.value = "";
    if (!f) return;
    try { picture = await shrink(f); err.textContent = ""; paint(); } catch { err.textContent = "That file isn't a picture this browser can open"; }
  });
  el.addEventListener("click", (ev) => {
    const b = ev.target.closest("[data-p], [data-sw]");
    if (!b) return;
    if (b.dataset.p === "pick") input.click();
    else if (b.dataset.p === "none") { picture = null; paint(); }
    else { st[b.dataset.sw] = !st[b.dataset.sw]; paint(); }
  });
  form.addEventListener("submit", async (ev) => {
    ev.preventDefault();
    const btn = $("button[type=submit]");
    btn.disabled = true; err.textContent = "";
    try {
      if (picture !== undefined) await social.setPicture(picture);
      await social.saveProfile({ name: form.elements.name.value, bio: form.elements.bio.value, ...st });
      m.close();
      A.toast(st.public ? "Your profile is public" : "Profile saved. Only you can see it");
    } catch (ex) { err.textContent = ex.message; btn.disabled = false; }
  });
}

/* ------------------------------------------------------------------ buttons on these pages */
/** Handles a data-act button; false when it isn't one of these. */
export function act(name, a) {
  const run = (p, done) => p.then(() => done && A.toast(done), (ex) => A.toast(ex.message));
  switch (name) {
    case "profile-edit": editProfile(); return true;
    case "profile-share": editProfile({ share: true }); return true;
    case "likes-show": run(social.saveProfile({ public: true, showLikes: true }), "Your liked songs are on your profile"); return true;
    case "likes-hide": run(social.saveProfile({ showLikes: false }), "Your liked songs are private"); return true;
    case "stats-range": setRange(a.dataset.v); A.renderView(false); return true;
    case "page-retry": social.drop(); A.renderView(false); return true;
    case "follow-user": {
      if (!account.signedIn()) { A.toast("Sign in to follow people"); return true; }
      const on = !!a.dataset.on;
      a.disabled = true;
      run(social.follow(a.dataset.user, on), on ? `Following ${a.dataset.user}` : `Unfollowed ${a.dataset.user}`);
      return true;
    }
    case "profile-reset": A.confirmModal("Clear this profile?", `This removes the name, bio and picture <b>${e(a.dataset.user)}</b> chose.`, "Clear", () => run(social.resetProfile(a.dataset.user), "Profile cleared")); return true;
    case "copy-link": {
      const url = new URL(a.dataset.link, location.href).href;
      navigator.clipboard?.writeText(url).then(() => A.toast("Link copied"), () => A.toast(url));
      return true;
    }
    case "list-save": { const c = A.coll(a.dataset.ctx); if (c) { const p = A.createPlaylist(c.name, c.ids); A.refreshAll(); A.toast(`Added ${p.name} to your playlists`); } return true; }
  }
  return false;
}

/** Make one of your playlists public or private. */
export async function setListPublic(p, on, save) {
  if (on && !social.mine()?.public && !setListPublic.asked) {
    return A.confirmModal("Make this playlist public?", `This also turns on your public profile, so anyone can see your name, picture, bio and <b>${e(p.name)}</b>. Your likes and listening stay private unless you turn them on.`, "Make public",
      () => { setListPublic.asked = true; setListPublic(p, on, save).finally(() => { setListPublic.asked = false; }); });
  }
  try {
    if (on) {
      const me = social.mine() || await social.loadMine();
      if (!me) throw new Error("Can't reach the server. Check your connection");
      await save(); // the server copies it from your saved library
      if (!me.public) await social.saveProfile({ public: true });
    }
    await social.setPlaylistPublic(p.id, on);
    A.toast(on ? `${p.name} is on your public profile` : `${p.name} is private`);
  } catch (ex) { A.toast(ex.message); }
}
