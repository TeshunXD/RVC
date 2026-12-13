// node --test player/tests/  (no dependencies). Same cases as the Android app's DiscoveryTest and SearchSortSignalsTest,
// so the website and the app suggest and search the same way.
import { test } from "node:test";
import assert from "node:assert/strict";
import { buildHome, searchSongs, score, distance, norm, skipsMuch, leaving, DAY } from "../js/discover.js";

const NOW = 1_800_000_000_000;
const iso = (daysAgo) => new Date(NOW - daysAgo * DAY).toISOString();
const artistsOf = (t) => [t.artist, ...(t.featuring ? t.featuring.split(/\s*(?:,|&| x )\s*/i).filter(Boolean) : [])];
const t = (id, artist, album, track, genre, featuring = null) => ({ id, title: featuring ? `${id} (feat. ${featuring})` : id, name: id, artist, featuring, album, track, genre, duration: 200 });

// Ava's album, Bo's album (Ava features on d1), Cy's rock album, Dee's single
const TRACKS = [
  t("n1", "Ava", "Night", 1, "R&B"), t("n2", "Ava", "Night", 2, "R&B"), t("n3", "Ava", "Night", 3, "R&B"), t("n4", "Ava", "Night", 4, "R&B"),
  t("d1", "Bo", "Day", 1, "R&B", "Ava"), t("d2", "Bo", "Day", 2, "R&B"), t("d3", "Bo", "Day", 3, "R&B"),
  t("r1", "Cy", "Rock", 1, "Rock"), t("r2", "Cy", "Rock", 2, "Rock"),
  t("s1", "Dee", "Lone", 1, "R&B"),
];
const byId = new Map(TRACKS.map((x) => [x.id, x]));

function home({ history = [], liked = [], signals = {}, dismissed = [], favArtists = [] } = {}) {
  const plays = {};
  for (const h of history) plays[h.id] = (plays[h.id] || 0) + 1;
  return buildHome({ tracks: TRACKS, byId, artistsOf, plays: (id) => plays[id] || 0, history, liked, favArtists, signals, dismissed: new Set(dismissed), now: NOW });
}
const played = (id, ...daysAgo) => daysAgo.map((d) => ({ id, at: iso(d) }));

test("with no listening, nothing is pretended", () => {
  const h = home();
  assert.equal(h.mix, null); assert.equal(h.heavy, null); assert.equal(h.forgotten, null); assert.equal(h.albums, null);
  assert.deepEqual(h.because, []); assert.deepEqual(h.continueListening, []);
  assert.equal(h.discover.reason, "Songs you haven't played yet");
  assert.equal(h.discover.ids.length, 10);
});

test("shelves follow what you played", () => {
  const history = [...played("n1", 1, 2, 3), ...played("n2", 1, 4), ...played("d1", 2, 5)].sort((a, b) => b.at.localeCompare(a.at));
  const h = home({ history });
  assert.deepEqual(h.heavy.ids, ["n1", "n2", "d1"]);
  const r = h.continueListening[0];
  assert.equal(h.continueListening.length, 1); assert.equal(r.album, "Night"); assert.equal(r.next.id, "n3"); assert.equal(r.heard, 2);
  const ava = h.because[0];
  assert.equal(ava.key, "because:Ava"); assert.equal(ava.title, "Because you listened to Ava");
  for (const id of ["d2", "d3"]) assert.ok(ava.ids.includes(id));
  assert.ok(ava.ids.every((id) => byId.get(id).artist !== "Ava" && id !== "d1" && byId.get(id).genre !== "Rock"));
  const suggested = [...h.because.flatMap((b) => b.ids), ...h.discover.ids];
  assert.equal(new Set(suggested).size, suggested.length, "no song suggested twice");
  assert.ok(h.mix);
  assert.equal(h.discover.reason, "Songs you haven't played yet, closest to what you like");
  const d = h.discover.ids;
  assert.ok(d.findIndex((id) => byId.get(id).genre === "Rock") > d.findLastIndex((id) => byId.get(id).genre === "R&B"), "R&B first");
  // Lone's only song is already on a song shelf above (Because you listened to Ava), so it isn't suggested again as an
  // album; with the song shelves hidden, it's the one album tied to what you play
  assert.ok(suggested.includes("s1"));
  assert.equal(h.albums, null, "no album that only repeats a song shelf");
  assert.deepEqual(home({ history, dismissed: ["discover", "because:Ava", "because:Bo"] }).albums.names, ["Lone"]);
});

test("forgotten favorites need proof", () => {
  const liked = [{ id: "r1", at: iso(60) }, { id: "s1", at: iso(60) }, { id: "n4", at: iso(60) }, { id: "d2", at: iso(2) }];
  assert.equal(home({ liked, history: played("n1", 1) }).forgotten, null, "history only reaches back a day");
  const h = home({ liked, history: [...played("n1", 1), ...played("r2", 45)] });
  assert.deepEqual(new Set(h.forgotten.ids), new Set(["r1", "s1", "n4"]));
  assert.ok(h.discover.ids.every((id) => !["r1", "s1", "n4", "d2"].includes(id)), "favorites aren't new");
  assert.ok((h.albums?.names || []).every((n) => n !== "Lone"));
});

test("skips and Not interested are respected", () => {
  const signals = { r2: { s: 4, c: 0 }, r1: { s: 0, c: 1 } };
  const plays = () => 0;
  assert.ok(skipsMuch(signals, plays, "r2")); assert.ok(!skipsMuch(signals, plays, "r1"));
  const h = home({ signals, dismissed: ["n1", "albums"] });
  assert.ok(!h.discover.ids.includes("r2")); assert.ok(!h.discover.ids.includes("n1"));
  assert.equal(home({ dismissed: ["discover"] }).discover, null);
});

test("leaving a song: skip, heard through, or nothing", () => {
  assert.equal(leaving({ counted: false, heardSec: 8, durationSec: 200 }), "skip");
  assert.equal(leaving({ counted: true, heardSec: 40, durationSec: 200 }), null);
  assert.equal(leaving({ counted: false, heardSec: 25, durationSec: 40 }), null, "short song: half of it");
  assert.equal(leaving({ auto: true, heardSec: 199, durationSec: 200 }), "complete");
  assert.equal(leaving({ crossfade: true, heardSec: 190, durationSec: 200 }), "complete");
});

// ------------------------------------------------------------------ search
const LIB = [
  { id: "hk", title: "Hurricane Katrina", name: "Hurricane Katrina", artist: "Choz1n", album: "Halftone", genre: "Hip-Hop" },
  { id: "dv", title: "Déjà Vu", name: "Déjà Vu", artist: "Choz1n", album: "Halftone", genre: "Hip-Hop" },
  { id: "br", title: "Breathe", name: "Breathe", artist: "teshun", album: "Breathe", genre: "R&B", lyrics: "and I can finally breathe again" },
  { id: "br-imp", title: "Breathe", name: "Breathe", artist: "Teshun", album: "Breathe", imported: true },
  { id: "hz", title: "Hertz (feat. Gage)", name: "Hertz", artist: "Choz1n", featuring: "Gage", album: "Halftone", genre: "Hip-Hop" },
];
const search = (q, plays = {}) => searchSongs(LIB, q, { plays: (id) => plays[id] || 0, isLiked: () => false, lyricsFor: (x) => x.lyrics || "" });

test("typos, accents and word starts still find", () => {
  assert.equal(search("huricane")[0].t.id, "hk");
  assert.equal(search("hurr kat")[0].t.id, "hk");
  assert.equal(search("deja vu")[0].t.id, "dv");
  assert.equal(search("DÉJÀ")[0].t.id, "dv");
  assert.deepEqual(search("zzzz"), []);
  assert.deepEqual(search("hx"), [], "short words must match exactly");
  assert.ok(search("finally breathe").some((x) => x.t.name === "Breathe"), "lyrics");
  assert.equal(search("choz1n", { hz: 30 })[0].t.id, "hz", "the one you play more first");
});

test("one result per recording, from this device first", () => {
  const b = search("breathe").filter((x) => x.t.name === "Breathe");
  assert.equal(b.length, 1);
  assert.equal(b[0].t.id, "br-imp");
  assert.deepEqual(b[0].also.map((x) => x.id), ["br"]);
});

test("matching basics", () => {
  assert.equal(distance("teh", "the", 2), 1);
  assert.equal(distance("huricane", "hurricane", 2), 1);
  assert.ok(distance("abc", "xyz", 1) > 1);
  assert.equal(norm("  Déjà-Vu!! "), "deja vu");
  assert.ok(score("hip hop", "Hip-Hop") > 0);
  assert.equal(score("x", ""), 0);
});
