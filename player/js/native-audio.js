// The engine used inside the Android app: same interface as Engine in audio.js, but the music
// plays in Android's own media player (see NativeAudio.java). The page still decides what plays;
// the phone does the playing, handles the end of each song itself (gapless, or a crossfade into
// the next song we tell it about), and sends back what it's doing.

const SETTINGS = ["volume", "muted", "speed", "soundCheck", "lossless", "eqEnabled", "eqGains", "crossfadeSeconds", "pitch", "reverb"];

/** A short, stable file name for a song URL, for the app's song store. */
export function storeKey(url) {
  let h1 = 0xdeadbeef, h2 = 0x41c6ce57;
  for (let i = 0; i < url.length; i++) {
    const c = url.charCodeAt(i);
    h1 = Math.imul(h1 ^ c, 2654435761);
    h2 = Math.imul(h2 ^ c, 1597334677);
  }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909);
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909);
  const ext = (url.split(/[?#]/)[0].match(/\.(mp3|flac|m4a|aac|ogg|opus|wav)$/i)?.[1] || "audio").toLowerCase();
  return "s-" + (h2 >>> 0).toString(36) + (h1 >>> 0).toString(36) + "." + ext;
}

export class NativeEngine extends EventTarget {
  constructor(bridge) {
    super();
    this.native = true;
    this.b = bridge;
    let caps = {};
    try { caps = JSON.parse(bridge.audioCaps()); } catch { /* old app */ }
    this.caps = caps;
    this.storeBase = new URL(caps.store || "/store/x/", location.href).href;
    this.pitchUnavailable = false;
    this.offline = new Map(); // remote URL → true when saved in the app's song store
    this.track = null;
    this._up = null;     // the song the phone will play next
    this._upKey = "";
    this._st = { playing: false, buffering: false, pos: 0, dur: 0, buf: 0, at: performance.now(), speed: 1 };
    this.noFlac = new Set(); // songs whose FLAC failed here: they play the MP3, the setting stays on
    this._v = { volume: 0.8, muted: false, speed: 1, soundCheck: true, lossless: true, eqEnabled: false, eqGains: new Array(10).fill(0), crossfadeSeconds: 0, pitch: 0, reverb: 0 };
    for (const k of SETTINGS) {
      Object.defineProperty(this, k, {
        get: () => this._v[k],
        set: (v) => { this._v[k] = v; this._config(); },
      });
    }
    this.artFor = null;  // set by the app: track → absolute cover URL, for the notification
    this._chain = Promise.resolve();
    // pick up a song the phone is already playing (the page was reloaded, or the app reopened)
    try {
      const s = JSON.parse(bridge.audioState() || "{}");
      if (s.id) { this.liveId = s.id; this._state(s, true); }
    } catch { /* nothing playing */ }
    window.nocturneAudio = (e) => this._on(e);
    this._tick = this._tick.bind(this);
    this._timer = null;
    document.addEventListener("visibilitychange", () => { this._stopTick(); if (!this.paused) this._startTick(); });
    if (!this.paused) this._startTick();
  }

  // ------------------------------------------------------------------ state

  get paused() { return !this._st.playing; }
  get currentTime() {
    const s = this._st;
    let t = s.pos;
    if (s.playing && !s.buffering) t += ((performance.now() - s.at) / 1000) * s.speed;
    const d = this.duration;
    return d ? Math.min(t, d) : t;
  }
  get duration() { return this._st.dur || this.track?.duration || 0; }
  bufferedEnd() { return this._st.buf; }
  frequencies() { return null; }

  _emit(type, detail) { this.dispatchEvent(new CustomEvent(type, { detail })); }

  // the UI only needs ~10 updates a second while you can see it, and one a second for the
  // bookkeeping (play counts, sleep timer) while the screen is off
  _startTick() { if (!this._timer) this._timer = setInterval(this._tick, document.hidden ? 1000 : 100); }
  _stopTick() { clearInterval(this._timer); this._timer = null; }
  _tick() { if (this.paused) { this._stopTick(); return; } this._emit("time"); }

  _state(s, quiet = false) {
    const was = this._st.playing, wasBuf = this._st.buffering;
    this._st = { playing: !!s.playing, buffering: !!s.buffering, pos: +s.pos || 0, dur: +s.dur || 0, buf: +s.buf || 0, speed: +s.speed || 1, at: performance.now() };
    if (quiet) return;
    if (this._st.playing && !was) { this._startTick(); this._emit("play"); }
    if (!this._st.playing && was) this._emit("pause");
    if (this._st.buffering !== wasBuf) this._emit("buffering", this._st.buffering);
    this._emit("time");
  }

  _on(e) {
    if (!e || !e.type) return;
    if (e.type === "state") {
      // ignore stale reports about a song we've since moved away from
      if (this.track && e.id && e.id !== this.track.id) return;
      this._state(e);
    } else if (e.type === "advanced") {
      const t = this._up && this._up.id === e.id ? this._up : null;
      this._up = null;
      this._upKey = "";
      if (!t) return;
      this.track = t;
      this._emit("advance", t);
      this._emit("trackchange", t);
    } else if (e.type === "ended") {
      if (this._st.playing) { this._st = { ...this._st, playing: false }; this._emit("pause"); }
      this._emit("ended");
    } else if (e.type === "error") {
      this._emit("error", e);
    }
  }

  _send(o) { this._q(() => o); }
  /** Commands reach the phone strictly in order, even ones that first have to work out a URL. */
  _q(make) {
    this._chain = this._chain.then(make).then((o) => {
      if (o) try { this.b.audio(JSON.stringify(o)); } catch { /* bridge gone */ }
    }).catch((e) => this._emit("error", e));
  }

  _config() {
    if (this._cfgQueued) return;
    this._cfgQueued = true;
    queueMicrotask(() => {
      this._cfgQueued = false;
      const v = this._v;
      this._send({
        op: "config",
        volume: v.muted ? 0 : v.volume * v.volume, // perceptual curve, like the web player
        speed: v.speed, pitch: v.pitch, reverb: v.reverb, soundCheck: v.soundCheck,
        eq: v.eqEnabled ? v.eqGains : null, crossfade: v.crossfadeSeconds,
      });
    });
  }

  // ------------------------------------------------------------------ sources

  isLossless(track) { return !!(track && this.lossless && track.lossless && !this.noFlac.has(track.id) && this.caps.flac); }

  _remoteUrl(track) {
    return new URL(this.isLossless(track) ? track.lossless : track.src, location.href).href;
  }

  /** The URL the phone should play: a saved copy if there is one, else the original. */
  async _urlFor(track) {
    const src = track.src || "";
    if (src.startsWith("blob:") || src.startsWith("data:")) {
      // imported into the page: copy it into the app once so the phone can read it
      const key = "imp-" + String(track.id).replace(/[^A-Za-z0-9_-]/g, "_").slice(0, 60) + "." + (/flac/i.test(track.comment || "") ? "flac" : "audio");
      if (!this.storeHas(key)) await this.store(key, await (await fetch(src)).blob());
      return this.storeBase + key;
    }
    const url = this._remoteUrl(track);
    for (const u of [url, new URL(track.src, location.href).href]) {
      if (this.offline.has(u)) return this.storeBase + storeKey(u);
    }
    return url;
  }

  async _payload(track) {
    let art = "";
    try { art = this.artFor ? this.artFor(track) || "" : ""; } catch { /* no art */ }
    return {
      id: track.id, url: await this._urlFor(track), title: track.title || "", artist: track.artist || "",
      album: track.album || "", art, lufs: track.lufs ?? null, duration: track.duration || 0,
    };
  }

  // ------------------------------------------------------------------ the song store

  storeHas(key) { try { return !!this.b.storeHas(key); } catch { return false; } }
  storeRemove(key) { try { this.b.storeRemove(key); } catch { /* gone */ } }
  async store(key, blob) {
    const res = await fetch(this.storeBase + key, { method: "PUT", body: blob });
    if (!res.ok) throw new Error("store " + res.status);
  }
  /** Save a downloaded song where the phone's player can read it. */
  async saveDownload(url, blob) {
    await this.store(storeKey(url), blob);
    this.offline.set(url, true);
  }
  hasDownload(url) { return this.storeHas(storeKey(url)); }
  removeDownload(url) { this.storeRemove(storeKey(url)); this.offline.delete(url); }

  // ------------------------------------------------------------------ controls

  load(track, { autoplay = true, startAt = 0 } = {}) {
    if (!track) return;
    this.track = track;
    this._up = null;
    this._upKey = "";
    if (this.liveId) {
      // the phone is already playing this song (the page reloaded): carry on, don't restart it
      const live = this.liveId;
      this.liveId = null;
      if (live === track.id) {
        this._emit("trackchange", track);
        this._send({ op: "sync" });
        return;
      }
    }
    this._st = { ...this._st, playing: autoplay, buffering: autoplay, pos: startAt, dur: track.duration || 0, buf: 0, at: performance.now() };
    // queue the load before telling the app, which then queues what plays after it
    this._q(async () => ({ op: "load", track: await this._payload(track), autoplay, startAt }));
    this._emit("trackchange", track);
    if (autoplay) { this._startTick(); this._emit("play"); } else this._emit("time");
  }

  /** Tell the phone what plays after this song (null: nothing, stop at the end). */
  setUpcoming(track) {
    const key = track ? track.id + "|" + this._remoteUrl(track) + "|" + this.offline.size : "";
    if (key === this._upKey) return;
    this._upKey = key;
    this._up = track;
    if (!track) return this._send({ op: "upcoming", track: null });
    this._q(async () => this._up === track ? { op: "upcoming", track: await this._payload(track) } : null);
  }

  crossfadeTo(track, seconds) {
    this.track = track;
    this._up = null;
    this._upKey = "";
    this._st = { ...this._st, playing: true, pos: 0, dur: track.duration || 0, at: performance.now() };
    this._q(async () => ({ op: "crossfade", track: await this._payload(track), seconds }));
    this._emit("trackchange", track);
    this._emit("play");
  }

  play() {
    if (!this.track) return;
    if (this._st.playing) return;
    this._st = { ...this._st, pos: this.currentTime, playing: true, at: performance.now() };
    this._send({ op: "play" });
    this._startTick();
    this._emit("play");
  }

  pause() {
    if (!this._st.playing) return;
    this._st = { ...this._st, pos: this.currentTime, playing: false, at: performance.now() };
    this._send({ op: "pause" });
    this._emit("pause");
  }

  toggle() { this.paused ? this.play() : this.pause(); }

  seek(t) {
    const d = this.duration;
    t = Math.max(0, d ? Math.min(t, d - 0.05) : t);
    this._st = { ...this._st, pos: t, at: performance.now() };
    this._send({ op: "seek", t });
    this._emit("time");
  }

  setVolume(v) { this._v.volume = Math.max(0, Math.min(1, v)); this._v.muted = false; this._config(); this._emit("volume"); }
  setMuted(m) { this.muted = m; this._emit("volume"); }
  setSpeed(s) { this.speed = s; }
  setSoundCheck(on) { this.soundCheck = on; }
  setPitch(st) { this.pitch = st; }
  setReverb(r) { this.reverb = Math.max(0, Math.min(1, r)); }
  setEQ(gains, enabled) {
    if (gains) this._v.eqGains = gains.slice();
    if (enabled != null) this._v.eqEnabled = enabled;
    this._config();
  }
  setLossless(on) {
    const t = this.track, before = t && this._remoteUrl(t);
    this._v.lossless = on;
    if (t && this._remoteUrl(t) !== before) this.load(t, { autoplay: !this.paused, startAt: this.currentTime });
    else if (t) this._emit("trackchange", t);
  }
}
