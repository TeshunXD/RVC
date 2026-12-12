// Pitch shifter: two read heads sweep through a short delay line and cross-fade, so the pitch
// changes while the tempo stays put. At 0 semitones it passes the audio straight through.
class PitchShifter extends AudioWorkletProcessor {
  static get parameterDescriptors() {
    return [{ name: "ratio", defaultValue: 1, minValue: 0.25, maxValue: 4, automationRate: "k-rate" }];
  }

  constructor() {
    super();
    this.size = 16384;
    this.grain = Math.round(sampleRate * 0.075);
    this.buf = [new Float32Array(this.size), new Float32Array(this.size)];
    this.w = 0;
    this.phase = 0;
  }

  read(b, pos) {
    const m = this.size - 1;
    const i = Math.floor(pos), f = pos - i;
    return b[(i + this.size) & m] * (1 - f) + b[(i + 1 + this.size) & m] * f;
  }

  process(inputs, outputs, params) {
    const input = inputs[0], output = outputs[0];
    if (!input.length) return true;
    const ratio = params.ratio[0];
    const n = output[0].length;
    if (Math.abs(ratio - 1) < 1e-4) {
      for (let c = 0; c < output.length; c++) output[c].set(input[Math.min(c, input.length - 1)]);
      // keep the delay line filled so switching on is seamless
      for (let i = 0; i < n; i++) {
        for (let c = 0; c < 2; c++) this.buf[c][(this.w + i) & (this.size - 1)] = input[Math.min(c, input.length - 1)][i];
      }
      this.w = (this.w + n) & (this.size - 1);
      return true;
    }
    const L = this.grain, step = (1 - ratio) / L;
    for (let i = 0; i < n; i++) {
      const w = this.w;
      for (let c = 0; c < 2; c++) this.buf[c][w] = input[Math.min(c, input.length - 1)][i];
      let p = this.phase + step;
      p -= Math.floor(p);
      this.phase = p;
      const p2 = (p + 0.5) % 1;
      const g1 = Math.sin(Math.PI * p) ** 2, g2 = 1 - g1;
      const d1 = 3 + p * L, d2 = 3 + p2 * L;
      for (let c = 0; c < output.length; c++) {
        const b = this.buf[Math.min(c, 1)];
        output[c][i] = this.read(b, w - d1) * g1 + this.read(b, w - d2) * g2;
      }
      this.w = (w + 1) & (this.size - 1);
    }
    return true;
  }
}

registerProcessor("pitch-shifter", PitchShifter);
