// Verified artist accounts: asking for an artist page, the owner's stats and bio, and the admin's
// requests page. The server decides everything (worker/artists.js); this only shows what it answers.
import * as social from "./social.js";
import * as account from "./account.js";
import { icon } from "./icons.js";
import { n, many, e, enc, back, waiting, tile, bars, date, songList, signInFirst } from "./people.js";

let A; // app.js helpers
export function init(app) { A = app; }

const MINE = "artists/mine", ADMIN = "admin/artists";
const day = (ms) => new Date(ms).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
const url = (name, what) => `artists/${enc(name)}/${what}`;

/** Your artist pages and requests: {owned: [{artist, since}], claims: [{artist, status…}]}. Null when signed out or unknown. */
export const mine = () => (account.signedIn() ? social.load(MINE, 60000).data : null);
export const owned = (name) => !!mine()?.owned.some((o) => o.artist === name);
export const verified = (name) => !!social.artist(name)?.verified;
export const seal = (name) => (verified(name) ? `<span class="seal" title="Verified artist">${icon("seal")}<span class="sr">Verified artist</span></span>` : "");
export const bioOf = (name) => social.artist(name)?.bio || A.originalBio(name);

/** Loads what the account window shows. */
export function preload() {
  if (!account.signedIn()) return;
  social.load(MINE, 60000);
  if (account.isAdmin()) social.load(ADMIN, 60000);
}

/* ------------------------------------------------------------------ on the artist page */
export const statsButton = (name, cls = "pill-btn ghost") => (owned(name) ? `<a class="${cls}" href="#/artist-stats/${enc(name)}">${icon("equalizer")} Artist stats</a>` : "");
export const bioButton = (name) => (owned(name) ? `<button class="pill-btn ghost" data-act="artist-bio" data-v="${e(name)}">${icon("edit")} Edit bio</button>` : "");
/** Who runs the page (only accounts with a public profile), and asking for it. */
export function footer(name) {
  if (!account.hasServer() || !social.artist(name)) return "";
  const by = (social.artist(name).owners || []).map((p) => `<a href="#/u/${enc(p.username)}">${e(p.name)}</a>`).join(", ");
  const c = mine()?.claims.find((x) => x.artist === name);
  const claim = owned(name) ? "" : c?.status === "pending"
    ? `<div class="note-card">${icon("clock")}<div><b>You asked for this page</b><p>Sent ${day(c.created)}. The ${A.APP_NAME} admin checks every request by hand, so it can take a while.</p></div><button class="pill-btn ghost" data-act="claim-cancel" data-v="${e(name)}">Cancel request</button></div>`
    : c ? `<div class="note-card">${icon("info")}<div><b>${c.status === "declined" ? "Your request was declined" : "This page isn't linked to your account anymore"}</b><p>${again(c)}</p></div>${canAsk(c) ? `<button class="pill-btn ghost" data-act="claim" data-v="${e(name)}">Ask again</button>` : ""}</div>`
    : verified(name) ? ""
    : `<div class="note-card">${icon("seal")}<div><b>Are you ${e(name)}?</b><p>Ask for this page to get a verified mark, see its stats and write its bio.</p></div><button class="pill-btn ghost" data-act="claim" data-v="${e(name)}">Request this page</button></div>`;
  return `${by ? `<p class="fine">Page run by ${by}</p>` : ""}${claim}`;
}
const WEEK = 7 * 864e5;
const canAsk = (c) => Date.now() - c.decided >= WEEK;
const again = (c) => `Answered ${day(c.decided)}. ${canAsk(c) ? "You can ask again." : `You can ask again from ${day(c.decided + WEEK)}.`}`;

/** Extra lines for the artist's "…" menu. */
export function menuItems(name) {
  if (!account.hasServer() || !social.artist(name)) return [];
  const own = owned(name), admin = account.isAdmin(), c = mine()?.claims.find((x) => x.artist === name);
  return [
    ...(own || admin ? [{ label: "Artist stats", icon: "equalizer", run: () => { location.hash = "#/artist-stats/" + enc(name); } }, { label: "Edit bio", icon: "edit", run: () => editBio(name) }] : []),
    ...(admin ? [{ label: "Artist requests", icon: "seal", run: () => { location.hash = "#/artist-requests"; } }] : []),
    ...(!own && !admin && (!c || (c.status !== "pending" && canAsk(c))) ? [{ label: "Request this page", icon: "seal", run: () => ask(name) }] : []),
  ];
}

function ask(name) {
  if (!account.signedIn()) { A.toast("Sign in first, then ask for the page"); return A.signIn(); }
  const m = A.modal(`<div class="modal-head"><h2>Request this page</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <p class="hint">Ask for the page of <b>${e(name)}</b>. The ${A.APP_NAME} admin decides, and only says yes when they know it's you.</p>
    <form class="acct-form"><label>Note (optional)<textarea class="field bio" name="note" maxlength="300" rows="3" placeholder="How can we tell it's you? A link to your page somewhere else helps"></textarea></label>
      <p class="fine">The admin sees your username, this note and when your account was made.</p>
      <p class="form-err" role="alert"></p><button class="btn accent wide" type="submit">Send request</button></form>`);
  form(m, async (f) => {
    await social.send(url(name, "claim"), { method: "PUT", body: { note: f.elements.note.value } }, [MINE]);
    A.toast("Request sent");
  });
}

/** A window's form: errors stay in it, success closes it. */
function form(m, save) {
  const f = m.el.querySelector("form"), err = m.el.querySelector(".form-err"), btn = f.querySelector("[type=submit]");
  f.querySelectorAll("input, textarea").forEach((i) => i.addEventListener("keydown", (ev) => { if (ev.key !== "Escape") ev.stopPropagation(); }));
  f.addEventListener("submit", async (ev) => {
    ev.preventDefault();
    btn.disabled = true; err.textContent = "";
    try { await save(f); m.close(); } catch (ex) { err.textContent = ex.message; btn.disabled = false; }
  });
  f.querySelector("textarea")?.focus();
}

async function editBio(name) {
  await social.refreshStats();
  const own = social.artist(name)?.bio, original = A.originalBio(name);
  const m = A.modal(`<div class="modal-head"><h2>Artist bio</h2><button class="icon-btn" data-close>${icon("close")}</button></div>
    <p class="hint">Everyone sees this on the page of <b>${e(name)}</b>.</p>
    <form class="acct-form"><label>Bio<textarea class="field bio tall" name="bio" maxlength="600" rows="6">${e(own || original)}</textarea></label>
      <p class="form-err" role="alert"></p><button class="btn accent wide" type="submit">Save</button>
      ${own ? `<button class="btn plain wide" type="button" data-reset>${original ? "Go back to the original bio" : "Remove this bio"}</button>` : ""}</form>`);
  const save = async (bio) => {
    await social.send(url(name, "bio"), bio === null ? { method: "DELETE" } : { method: "PUT", body: { bio } }, [ADMIN]);
    A.toast(bio ? "Bio saved" : "Bio reset");
  };
  form(m, (f) => save(f.elements.bio.value.trim() === original ? null : f.elements.bio.value));
  m.el.querySelector("[data-reset]")?.addEventListener("click", () => save(null).then(m.close, (ex) => { m.el.querySelector(".form-err").textContent = ex.message; }));
}

/* ------------------------------------------------------------------ artist stats */
let songsOf = "recent";
export function viewStats(name) {
  if (!account.signedIn()) return signInFirst("Artist stats", "Only the account linked to an artist page can see its stats.");
  const c = social.load(url(name, "stats"), 60000), s = c.data, art = A.coll("artist:" + name);
  if (!s) return `${back()}<div class="view-pad">${A.pageHead("Artist stats")}${c.error?.status === 403 ? A.emptyState("This isn't your page", "Only the account linked to an artist page can see its stats.", art ? `<a class="pill-btn" href="#/artist/${enc(name)}">Go to ${e(name)}</a>` : "") : waiting(c, "Can't load these stats")}</div>`;
  const pages = mine()?.owned.map((o) => o.artist) || [], t = s.totals, p = s.period, was = s.previous;
  const top = back(art?.art.color);
  const change = (k) => (was ? `<small class="chg">${p[k] === was[k] ? "Same as before" : `${p[k] > was[k] ? "+" : "\u2212"}${n(Math.abs(p[k] - was[k]))} from ${n(was[k])}`}</small>` : "");
  const list = s.songs[songsOf];
  return `${top}<div class="view-pad">
    <div class="page-head row-head"><div><h1>${e(name)} ${seal(name)}</h1><p>Artist stats. Only accounts linked to this page and the ${A.APP_NAME} admin can see them.</p></div><div class="row-btns"><a class="pill-btn ghost" href="#/artist/${enc(name)}">Artist page</a><button class="pill-btn ghost" data-act="artist-bio" data-v="${e(name)}">${icon("edit")} Edit bio</button></div></div>
    ${pages.length > 1 ? `<div class="chips page-chips">${pages.map((x) => `<a class="chip ${x === name ? "on" : ""}" href="#/artist-stats/${enc(x)}">${e(x)}</a>`).join("")}</div>` : ""}
    <div class="shelf-head"><h2>All time</h2></div>
    <div class="tiles">${tile(n(t.plays), t.plays === 1 ? "play" : "plays")}${tile(n(t.followers), t.followers === 1 ? "follower" : "followers")}${tile(n(t.likes), t.likes === 1 ? "like" : "likes")}</div>
    <p class="fine">${t.undated ? `${n(t.undated)} of these plays ${t.undated === 1 ? "is" : "are"} from before ${A.APP_NAME} kept dates, so ${t.undated === 1 ? "it only counts" : "they only count"} in this total. ` : ""}Followers have no dates, so there's no change to show for them.</p>
    <div class="shelf-head"><h2>Last ${s.days} days</h2></div>
    <div class="tiles">${tile(n(p.plays), (p.plays === 1 ? "play" : "plays") + change("plays"))}${tile(n(p.listeners), (p.listeners === 1 ? "monthly listener" : "monthly listeners") + change("listeners"))}${tile(n(p.likes), (p.likes === 1 ? "new like" : "new likes") + change("likes"))}</div>
    <p class="fine">${was ? `Compared with the ${s.days} days before.` : s.previousFew ? `No comparison: fewer than ${s.minListeners} people listened in the ${s.days} days before, and it could show what one person did.` : s.compareFrom ? `Compared with the ${s.days} days before from ${date(s.compareFrom)}. Dates have been kept since ${date(s.since)}.` : "Plays with a date show up here once people listen."}</p>
    ${s.daily ? (p.plays ? `<section class="shelf"><div class="shelf-head"><h2>Plays per day</h2></div>${bars(s.daily, (i) => new Date(s.from + i * 864e5).toLocaleDateString(undefined, { weekday: "short", month: "short", day: "numeric", timeZone: "UTC" }))}</section>` : "")
      : `<div class="note-card">${icon("info")}<div><b>Plays per day are hidden for now</b><p>They show up once at least ${s.minListeners} different people listened in the last ${s.days} days. With fewer, they would tell when one person listened.</p></div></div>`}
  </div>
  ${s.songs.all.length ? `<div class="view-pad p-sec"><div class="shelf-head"><h2>Top songs</h2></div><div class="chips page-chips">${[["recent", `Last ${s.days} days`], ["all", "All time"]].map(([v, l]) => `<button class="chip ${songsOf === v ? "on" : ""}" data-act="artist-songs" data-v="${v}">${l}</button>`).join("")}</div>${list.length ? "" : `<p class="fine">No plays in the last ${s.days} days.</p>`}</div>${songList("artist:" + name, list, "play")}`
    : `<div class="view-pad p-sec">${A.emptyState("No plays yet", "Songs show up here once people signed in to an account have played them.")}</div>`}`;
}

/* ------------------------------------------------------------------ the account window */
export function accountRows() {
  const m = mine(), pages = m?.owned || [], asked = m?.claims || [];
  const word = { pending: "Waiting for an answer", declined: "Declined", revoked: "Not linked anymore" };
  const row = (name, sub, btn) => `<div class="row"><div class="lbl"><b>${e(name)}</b><small>${sub}</small></div>${btn}</div>`;
  const open = (href, label) => `<button class="pill-btn ghost" data-go="${href}">${label} ${icon("chevRight")}</button>`;
  return pages.map((o) => row(o.artist, "Your artist page", open("#/artist-stats/" + enc(o.artist), "Stats"))).join("")
    + asked.map((c) => row(c.artist, `Artist page request: ${word[c.status].toLowerCase()}`, open("#/artist/" + enc(c.artist), "View"))).join("")
    + (m && !pages.length && !asked.length ? row("Artist pages", "Make music that's on here? Open your artist page and request it", open("#/artists", "Artists")) : "");
}
export function adminRow() {
  const a = social.peek(ADMIN);
  const sub = !a ? "Approve requests and link accounts to artist pages" : [a.claims.length ? `${n(a.claims.length)} waiting` : "None waiting", a.owners.length ? many(a.owners.length, "linked account") : ""].filter(Boolean).join(" · ");
  return `<div class="row"><div class="lbl"><b>Artist requests</b><small>${sub}</small></div><button class="pill-btn ${a?.claims.length ? "" : "ghost"}" data-go="#/artist-requests">Open ${icon("chevRight")}</button></div>`;
}

/* ------------------------------------------------------------------ the admin's page */
export function viewRequests() {
  if (!account.isAdmin()) return `${back()}<div class="view-pad">${A.pageHead("Artist requests")}${A.emptyState("Only for the admin", `Sign in with the ${A.APP_NAME} admin account to answer requests.`, account.signedIn() ? "" : `<button class="pill-btn" data-act="account">Sign in</button>`)}</div>`;
  const c = social.load(ADMIN, 15000), s = c.data;
  if (!s) return `${back()}<div class="view-pad">${A.pageHead("Artist requests")}${waiting(c, "Can't load the requests")}</div>`;
  const ownersOf = (artist) => s.owners.filter((o) => o.artist === artist).map((o) => "@" + e(o.username)).join(", ");
  return `${back()}<div class="view-pad narrow">
    <div class="page-head"><h1>Artist requests</h1><p>An approved account gets the verified mark, the artist's stats and the bio. Approve only when you know it's really them: a matching username proves nothing.</p></div>
    <div class="shelf-head"><h2>Waiting</h2></div>
    ${s.claims.map((r) => `<div class="note-card">${icon("user")}<div><b>@${e(r.username)} asks for ${e(r.artist)}</b>${r.note ? `<p class="said">“${e(r.note)}”</p>` : ""}<p>Asked ${day(r.created)}. Account made ${day(r.joined + "T12:00:00Z")}.${ownersOf(r.artist) ? ` Already linked: ${ownersOf(r.artist)}.` : ""}</p></div>
      <span class="row-btns"><button class="pill-btn ghost" data-act="claim-no" data-id="${r.id}">Decline</button><button class="pill-btn" data-act="claim-yes" data-id="${r.id}" data-user="${e(r.username)}" data-v="${e(r.artist)}">Approve</button></span></div>`).join("") || `<p class="fine">Nobody is waiting for an answer.</p>`}
    <div class="shelf-head"><h2>Link an account yourself</h2></div>
    <form class="link-form" data-form="artist-link"><label>Artist<select class="field" name="artist">${A.artistNames().map((x) => `<option>${e(x)}</option>`).join("")}</select></label>
      <label>Username<input class="field" name="username" autocomplete="off" autocapitalize="none" spellcheck="false" required minlength="3" maxlength="20"></label>
      <button class="btn accent" type="submit">Link</button></form>
    <div class="shelf-head"><h2>Linked accounts</h2></div>
    <p class="fine">An artist can have more than one account, and an account more than one artist. Unlinking works right away and removes a bio that account wrote.</p>
    ${s.owners.map((o) => `<div class="row"><div class="lbl"><b><a href="#/artist/${enc(o.artist)}">${e(o.artist)}</a></b><small>@${e(o.username)}, since ${day(o.since)}</small></div><span class="row-btns"><a class="pill-btn ghost" href="#/artist-stats/${enc(o.artist)}">Stats</a><button class="pill-btn ghost danger" data-act="unlink" data-user="${e(o.username)}" data-v="${e(o.artist)}">Unlink</button></span></div>`).join("") || `<p class="fine">No accounts are linked yet.</p>`}
    ${s.bios.length ? `<div class="shelf-head"><h2>Changed bios</h2></div>${s.bios.map((x) => `<div class="row"><div class="lbl"><b>${e(x)}</b><small>${e((social.artist(x)?.bio || "").slice(0, 90))}</small></div><button class="pill-btn ghost danger" data-act="bio-reset" data-v="${e(x)}">Reset bio</button></div>`).join("")}` : ""}
  </div>`;
}

/* ------------------------------------------------------------------ buttons on these pages */
const adminDo = (path, opts, done) => social.send(path, opts, ["artists/", ADMIN, "u/"]).then(() => A.toast(done), (ex) => { social.drop(ADMIN); A.toast(ex.message); A.renderView(false); });
const ownerPath = (a) => `${ADMIN}/${enc(a.artist)}/owners/${enc(a.username)}`;
export function act(name, a) {
  const v = a.dataset.v, user = a.dataset.user;
  switch (name) {
    case "claim": ask(v); return true;
    case "claim-cancel": a.disabled = true; social.send(url(v, "claim"), { method: "DELETE" }, [MINE]).then(() => A.toast("Request cancelled"), (ex) => { a.disabled = false; A.toast(ex.message); }); return true;
    case "artist-bio": editBio(v); return true;
    case "artist-songs": songsOf = v; A.renderView(false); return true;
    case "claim-yes": A.confirmModal("Approve this account?", `<b>@${e(user)}</b> will own the page of <b>${e(v)}</b>: verified mark, stats and bio.`, "Approve", () => adminDo(`${ADMIN}/claims/${a.dataset.id}`, { method: "PUT", body: { approve: true } }, `${user} is now verified as ${v}`)); return true;
    case "claim-no": a.disabled = true; adminDo(`${ADMIN}/claims/${a.dataset.id}`, { method: "PUT", body: { approve: false } }, "Request declined"); return true;
    case "unlink": A.confirmModal("Unlink this account?", `<b>@${e(user)}</b> loses the page of <b>${e(v)}</b> right away, with its stats and any bio it wrote.`, "Unlink", () => adminDo(ownerPath({ artist: v, username: user }), { method: "DELETE" }, `${user} is unlinked from ${v}`)); return true;
    case "bio-reset": A.confirmModal("Reset this bio?", `The page of <b>${e(v)}</b> goes back to its original bio.`, "Reset", () => adminDo(url(v, "bio"), { method: "DELETE" }, "Bio reset")); return true;
  }
  return false;
}
document.addEventListener("submit", (ev) => {
  if (ev.target.dataset?.form !== "artist-link") return;
  ev.preventDefault();
  const artist = ev.target.elements.artist.value, username = ev.target.elements.username.value.trim().replace(/^@/, "");
  if (username) A.confirmModal("Link this account?", `<b>@${e(username)}</b> will own the page of <b>${e(artist)}</b>: verified mark, stats and bio.`, "Link", () => adminDo(ownerPath({ artist, username }), { method: "PUT" }, `${username} is now verified as ${artist}`));
});
