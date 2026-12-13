// Audio engine: two decks (for crossfades) → effects (pitch, reverb) → 10-band EQ → analyser → volume.
// The engine plays what it is told; the queue logic lives in app.js.

export const EQ_BANDS = [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];

export const EQ_PRESETS = {
  Flat:            [0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
  "Bass Booster":  [6, 5, 4, 2.5, 1, 0, 0, 0, 0, 0],
  "Bass Reducer":  [-6, -5, -4, -2.5, -1, 0, 0, 0, 0, 0],
  Acoustic:        [4.5, 4.5, 3.5, 1, 1.5, 1.5, 3, 3.5, 3, 1.5],
  Electronic:      [4, 3.5, 1, 0, -2, 2, 1, 1, 4, 4.5],
  "Hip-Hop":       [5, 4, 1.5, 3, -1, -1, 1.5, -0.5, 2, 3],
  Loudness:        [6, 4, 0, 0, -2, 0, -1, -5, 5, 1],
  "Late Night":    [4.5, 3, 2, 0, -1, 0, 2, 3, 3.5, 2],
  "Small Speakers":[5.5, 4, 3.5, 2.5, 1, 0, -1, -2, -3, -3.5],
  "Vocal Booster": [-1.5, -3, -3, 1.5, 3.5, 3.5, 3, 1.5, 0, -1.5],
  "Treble Booster":[0, 0, 0, 0, 0, 1, 2.5, 4, 4.5, 5.5],
};

const SOUND_CHECK_TARGET = -12; // LUFS
const dbToGain = (db) => Math.pow(10, db / 20);

class Deck {
  constructor() {
    this.el = new Audio();
    this.el.preload = "auto";
    this.el.crossOrigin = "anonymous";
    this.el.preservesPitch = true;
    this.track = null;
    this.source = null;
    this.level = null; // sound check
    this.fade = null;  // crossfade
  }
}

export class Engine extends EventTarget {
  constructor() {
    super();
    this.decks = [new Deck(), new Deck()];
    this.cur = 0;
    this.ctx = null;
    this.volume = 0.8;
    this.muted = false;
    this.speed = 1;
    this.soundCheck = true;
    this.lossless = true;
    this.noFlac = new Set(); // songs whose FLAC failed here: they play the MP3, the setting stays on
    this.eqEnabled = false;
    this.eqGains = EQ_PRESETS.Flat.slice();
    this.crossfading = false;
    this._nearEndFired = false;
    this.crossfadeSeconds = 0;
    this.pitch = 0;   // semitones, tempo unchanged
    this.reverb = 0;  // 0–1 wet mix
    this.offline = new Map(); // remote URL → local blob URL for downloaded songs
    for (const d of this.decks) {
      d.el.addEventListener("ended", () => d === this.deck && !this.crossfading && this._emit("ended"));
      d.el.addEventListener("play", () => { if (d === this.deck) { this._startTick(); this._emit("play"); } });
      d.el.addEventListener("pause", () => d === this.deck && !this.crossfading && this._emit("pause"));
      d.el.addEventListener("loadedmetadata", () => d === this.deck && this._emit("time"));
      d.el.addEventListener("waiting", () => d === this.deck && this._emit("buffering", true));
      d.el.addEventListener("playing", () => d === this.deck && this._emit("buffering", false));
      d.el.addEventListener("error", () => d === this.deck && this._emit("error", d.el.error));
    }
    this._tick = this._tick.bind(this);
    this._timer = null;
  }

  // Progress only needs ~10 updates a second (the UI eases between them on the GPU), and
  // nothing at all while paused, so the page can sleep instead of waking every frame.
  _startTick() { if (!this._timer) this._timer = setInterval(this._tick, 100); }
  _stopTick() { clearInterval(this._timer); this._timer = null; }

  get deck() { return this.decks[this.cur]; }
  get other() { return this.decks[1 - this.cur]; }
  get track() { return this.deck.track; }
  get paused() { return this.deck.el.paused; }
  get currentTime() { return this.deck.el.currentTime || 0; }
  get duration() {
    const d = this.deck.el.duration;
    return isFinite(d) ? d : (this.track?.duration || 0);
  }

  _emit(type, detail) { this.dispatchEvent(new CustomEvent(type, { detail })); }

  /** Build the Web Audio graph on the first user gesture. */
  _ensureGraph() {
    if (this.ctx) {
      if (this.ctx.state === "suspended") this.ctx.resume();
      return;
    }
    const AC = window.AudioContext || window.webkitAudioContext;
    if (!AC) return;
    const ctx = (this.ctx = new AC());
    this.filters = EQ_BANDS.map((f, i) => {
      const b = ctx.createBiquadFilter();
      b.type = i === 0 ? "lowshelf" : i === EQ_BANDS.length - 1 ? "highshelf" : "peaking";
      b.frequency.value = f;
      b.Q.value = 1.1;
      return b;
    });
    this.preamp = ctx.createGain();
    this.analyser = ctx.createAnalyser();
    this.analyser.fftSize = 2048;
    this.analyser.smoothingTimeConstant = 0.8;
    this.analyser.minDecibels = -95;
    this.analyser.maxDecibels = -20;
    this.master = ctx.createGain();
    let node = this.preamp;
    for (const f of this.filters) { node.connect(f); node = f; }
    node.connect(this.analyser);
    this.analyser.connect(this.master);
    this.master.connect(ctx.destination);
    // effects: fxIn → [pitch] → post → dry + reverb → EQ
    this.fxIn = ctx.createGain();
    this.post = ctx.createGain();
    this.dry = ctx.createGain();
    this.wet = ctx.createGain();
    this.convolver = ctx.createConvolver();
    this.convolver.buffer = this._impulse(ctx, 3.2, 2.6);
    this.fxIn.connect(this.post);
    this.post.connect(this.dry).connect(this.preamp);
    this.post.connect(this.convolver).connect(this.wet).connect(this.preamp);
    this._applyReverb();
    if (ctx.audioWorklet) {
      ctx.audioWorklet.addModule(new URL("./pitch-worklet.js", import.meta.url)).then(() => {
        this.shifter = new AudioWorkletNode(ctx, "pitch-shifter", { outputChannelCount: [2] });
        this.fxIn.disconnect();
        this.fxIn.connect(this.shifter).connect(this.post);
        this._applyPitch();
      }).catch(() => { this.pitchUnavailable = true; });
    } else this.pitchUnavailable = true;
    for (const d of this.decks) {
      d.source = ctx.createMediaElementSource(d.el);
      d.level = ctx.createGain();
      d.fade = ctx.createGain();
      d.source.connect(d.level).connect(d.fade).connect(this.fxIn);
    }
    this.deck.fade.gain.value = 1;
    this.other.fade.gain.value = 0;
    this._applyEQ();
    this._applyVolume();
    for (const d of this.decks) this._applyLevel(d);
  }

  srcFor(track) {
    const canFlac = !!this.deck.el.canPlayType("audio/flac");
    const url = this.lossless && track.lossless && canFlac && !this.noFlac.has(track.id) ? track.lossless : track.src;
    return this.offline.get(url) || this.offline.get(track.src) || url;
  }

  /** A synthetic hall: decaying stereo noise. */
  _impulse(ctx, seconds, decay) {
    const n = Math.round(ctx.sampleRate * seconds);
    const buf = ctx.createBuffer(2, n, ctx.sampleRate);
    const pre = Math.round(ctx.sampleRate * 0.02);
    for (let c = 0; c < 2; c++) {
      const d = buf.getChannelData(c);
      let lp = 0;
      for (let i = pre; i < n; i++) {
        const t = (i - pre) / (n - pre);
        lp = lp * 0.55 + (Math.random() * 2 - 1) * 0.45; // darker tail
        d[i] = lp * Math.pow(1 - t, decay);
      }
    }
    return buf;
  }

  _applyReverb() {
    if (!this.wet) return;
    const r = this.reverb, now = this.ctx.currentTime;
    this.wet.gain.setTargetAtTime(r * 0.9, now, 0.05);
    this.dry.gain.setTargetAtTime(1 - r * 0.45, now, 0.05);
  }

  _applyPitch() {
    if (!this.shifter) return;
    this.shifter.parameters.get("ratio").setValueAtTime(Math.pow(2, this.pitch / 12), this.ctx.currentTime);
  }

  setPitch(st) { this.pitch = st; this._applyPitch(); }
  setReverb(r) { this.reverb = Math.max(0, Math.min(1, r)); this._applyReverb(); }

  isLossless(track) {
    return !!(track && this.lossless && track.lossless && !this.noFlac.has(track.id) && this.deck.el.canPlayType("audio/flac"));
  }

  _applyLevel(d) {
    if (!d.level) return;
    const t = d.track;
    let db = 0;
    if (this.soundCheck && t && t.lufs != null) db = Math.max(-12, Math.min(3, SOUND_CHECK_TARGET - t.lufs));
    d.level.gain.setTargetAtTime(dbToGain(db), this.ctx.currentTime, 0.05);
  }

  _applyEQ() {
    if (!this.filters) return;
    const gains = this.eqEnabled ? this.eqGains : EQ_PRESETS.Flat;
    const top = Math.max(0, ...gains);
    this.filters.forEach((f, i) => f.gain.setTargetAtTime(gains[i], this.ctx.currentTime, 0.03));
    // headroom so boosting doesn't clip
    this.preamp.gain.setTargetAtTime(dbToGain(-top * 0.6), this.ctx.currentTime, 0.03);
  }

  _applyVolume() {
    const v = this.muted ? 0 : this.volume * this.volume; // perceptual curve
    if (this.master) this.master.gain.setTargetAtTime(v, this.ctx.currentTime, 0.02);
    else for (const d of this.decks) d.el.volume = v;
  }

  load(track, { autoplay = true, startAt = 0 } = {}) {
    this._cancelCrossfade();
    const d = this.deck;
    d.track = track;
    d.el.src = this.srcFor(track);
    d.el.playbackRate = this.speed;
    d.el.currentTime = startAt;
    this._nearEndFired = false;
    if (this.ctx) {
      d.fade.gain.cancelScheduledValues(this.ctx.currentTime);
      d.fade.gain.value = 1;
      this._applyLevel(d);
    }
    this._emit("trackchange", track);
    if (autoplay) this.play();
    else this._emit("time");
  }

  /** Swap FLAC/MP3 source mid-song without losing the position. */
  reloadSource() {
    const d = this.deck;
    if (!d.track) return;
    const want = new URL(this.srcFor(d.track), location.href).href;
    if (d.el.src === want) return;
    const t = d.el.currentTime, wasPlaying = !d.el.paused;
    d.el.src = want;
    d.el.currentTime = t;
    d.el.playbackRate = this.speed;
    if (wasPlaying) d.el.play().catch(() => {});
  }

  play() {
    if (!this.deck.track) return;
    this._ensureGraph();
    const p = this.deck.el.play();
    if (p) p.catch((e) => e.name !== "AbortError" && this._emit("error", e));
  }

  pause() {
    this._cancelCrossfade(true);
    this.deck.el.pause();
  }

  toggle() { this.paused ? this.play() : this.pause(); }

  seek(t) {
    const d = this.deck.el;
    d.currentTime = Math.max(0, Math.min(t, this.duration - 0.05));
    this._nearEndFired = false;
    this._emit("time");
  }

  setVolume(v) { this.volume = Math.max(0, Math.min(1, v)); this.muted = false; this._applyVolume(); this._emit("volume"); }
  setMuted(m) { this.muted = m; this._applyVolume(); this._emit("volume"); }
  setSpeed(s) { this.speed = s; for (const d of this.decks) d.el.playbackRate = s; }
  setSoundCheck(on) { this.soundCheck = on; if (this.ctx) for (const d of this.decks) this._applyLevel(d); }
  setLossless(on) { this.lossless = on; this.reloadSource(); this._emit("trackchange", this.track); }
  setEQ(gains, enabled) {
    if (gains) this.eqGains = gains.slice();
    if (enabled != null) this.eqEnabled = enabled;
    this._applyEQ();
  }

  /** Fade the current deck out while the next track fades in on the other deck. */
  crossfadeTo(track, seconds) {
    if (!this.ctx || seconds <= 0) { this.load(track); return; }
    const out = this.deck, inn = this.other;
    inn.track = track;
    inn.el.src = this.srcFor(track);
    inn.el.playbackRate = this.speed;
    inn.el.currentTime = 0;
    this._applyLevel(inn);
    const now = this.ctx.currentTime;
    inn.fade.gain.cancelScheduledValues(now);
    inn.fade.gain.setValueAtTime(0.0001, now);
    inn.fade.gain.linearRampToValueAtTime(1, now + seconds);
    out.fade.gain.cancelScheduledValues(now);
    out.fade.gain.setValueAtTime(out.fade.gain.value, now);
    out.fade.gain.linearRampToValueAtTime(0.0001, now + seconds);
    inn.el.play().catch(() => {});
    this.crossfading = true;
    this.cur = 1 - this.cur;
    this._nearEndFired = false;
    this._emit("trackchange", track);
    this._emit("play");
    clearTimeout(this._xfTimer);
    this._xfTimer = setTimeout(() => {
      out.el.pause();
      this.crossfading = false;
    }, seconds * 1000 + 100);
  }

  _cancelCrossfade(pauseOld = true) {
    if (!this.crossfading) return;
    clearTimeout(this._xfTimer);
    const out = this.other;
    if (pauseOld) out.el.pause();
    if (this.ctx) {
      const now = this.ctx.currentTime;
      out.fade.gain.cancelScheduledValues(now);
      out.fade.gain.value = 0;
      this.deck.fade.gain.cancelScheduledValues(now);
      this.deck.fade.gain.value = 1;
    }
    this.crossfading = false;
  }

  _tick() {
    if (!this.deck.track || this.deck.el.paused) { if (!this.crossfading) this._stopTick(); return; }
    this._emit("time");
    const left = (this.duration - this.currentTime) / this.speed;
    if (this.crossfadeSeconds > 0 && !this.crossfading && !this._nearEndFired && this.duration > 0 &&
        left <= this.crossfadeSeconds && this.duration > this.crossfadeSeconds * 2) {
      this._nearEndFired = true;
      this._emit("nearend");
    }
  }

  /** How far the current song has loaded, in seconds. */
  bufferedEnd() {
    const b = this.deck.el.buffered;
    return b.length ? b.end(b.length - 1) : 0;
  }

  /** Frequency data for the visualizer (0–255 per bin), or null before playback starts. */
  frequencies(arr) {
    if (!this.analyser) return null;
    this.analyser.getByteFrequencyData(arr);
    return arr;
  }
}
