// Persistence: small state in localStorage, imported audio files in IndexedDB.

const KEY = "player.state.v1";

export const defaults = () => ({
  liked: [],              // [{id, at}]
  playlists: [],          // [{id, name, description, trackIds, created, pinned}]
  lyrics: {},             // trackId -> LRC/plain text
  plays: {},              // trackId -> count
  recents: [],            // [{type, id, at}] contexts
  downloads: [],          // trackIds saved for offline
  favArtists: [],         // artist names
  history: [],            // [{id, at}] songs played, newest first
  fxPresets: [],          // [{name, speed, pitch, reverb}]
  // this device only (not synced to the account), like the Android app's:
  signals: {},            // trackId -> {s: skipped early, c: heard through, r: played again, at: last skip}
  dismissed: [],          // song ids and Home shelf keys marked "Not interested"
  settings: {
    volume: 0.8,
    crossfade: 0,
    soundCheck: true,
    lossless: true,
    speed: 1,
    eqEnabled: false,
    eqPreset: "Flat",
    eqGains: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
    accent: "#fa2d48",
    rightPanel: true,
    sidebarCollapsed: false,
    libraryFilter: "all",
    librarySort: "recents",
    visualizer: true,
    backdrop: true,
    pitch: 0,             // semitones
    reverb: 0,            // 0–1
    lyricsDelay: 0,       // seconds; negative shows lines earlier
    glass: { material: "quality", refract: true, frost: true, colour: 70, blur: 4, tint: null, film: 29 },
  },
  session: null,          // {contextKey, order, pos, trackId, time, shuffle, repeat, userQueue}
});

export function load() {
  try {
    const raw = JSON.parse(localStorage.getItem(KEY));
    if (!raw) return defaults();
    const d = defaults();
    const settings = { ...d.settings, ...(raw.settings || {}) };
    settings.glass = { ...d.settings.glass, ...(raw.settings?.glass || {}) };
    return { ...d, ...raw, settings };
  } catch {
    return defaults();
  }
}

let timer;
export function save(state) {
  clearTimeout(timer);
  timer = setTimeout(() => {
    try { localStorage.setItem(KEY, JSON.stringify(state)); } catch { /* quota */ }
  }, 150);
}

// ---- IndexedDB for imported tracks ----
function db() {
  return new Promise((res, rej) => {
    const req = indexedDB.open("player-files", 1);
    req.onupgradeneeded = () => req.result.createObjectStore("tracks", { keyPath: "id" });
    req.onsuccess = () => res(req.result);
    req.onerror = () => rej(req.error);
  });
}

export async function putImported(rec) {
  const d = await db();
  return new Promise((res, rej) => {
    const tx = d.transaction("tracks", "readwrite");
    tx.objectStore("tracks").put(rec);
    tx.oncomplete = res;
    tx.onerror = () => rej(tx.error);
  });
}

export async function allImported() {
  try {
    const d = await db();
    return await new Promise((res, rej) => {
      const req = d.transaction("tracks").objectStore("tracks").getAll();
      req.onsuccess = () => res(req.result);
      req.onerror = () => rej(req.error);
    });
  } catch {
    return [];
  }
}

export async function deleteImported(id) {
  const d = await db();
  return new Promise((res) => {
    const tx = d.transaction("tracks", "readwrite");
    tx.objectStore("tracks").delete(id);
    tx.oncomplete = res;
  });
}

export async function getImported(id) {
  const d = await db();
  return new Promise((res, rej) => {
    const req = d.transaction("tracks").objectStore("tracks").get(id);
    req.onsuccess = () => res(req.result || null);
    req.onerror = () => rej(req.error);
  });
}
