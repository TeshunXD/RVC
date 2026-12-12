// Procedural cover art. Every album/playlist gets a stable, seeded artwork
// and a dominant colour used for the page gradient.

const cache = new Map();

function hash(str) {
  let h = 2166136261;
  for (let i = 0; i < str.length; i++) {
    h ^= str.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return h >>> 0;
}

function rng(seed) {
  let s = seed || 1;
  return () => {
    s ^= s << 13; s ^= s >>> 17; s ^= s << 5;
    return ((s >>> 0) % 100000) / 100000;
  };
}

const hsl = (h, s, l, a = 1) => `hsla(${h % 360},${s}%,${l}%,${a})`;

function hslToRgb(h, s, l) {
  s /= 100; l /= 100;
  const k = (n) => (n + h / 30) % 12;
  const a = s * Math.min(l, 1 - l);
  const f = (n) => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1)));
  return [Math.round(f(0) * 255), Math.round(f(8) * 255), Math.round(f(4) * 255)];
}

function grain(ctx, size, r, amount = 18) {
  const img = ctx.getImageData(0, 0, size, size);
  const d = img.data;
  for (let i = 0; i < d.length; i += 4) {
    const n = (r() - 0.5) * amount;
    d[i] += n; d[i + 1] += n; d[i + 2] += n;
  }
  ctx.putImageData(img, 0, 0);
}

function wrap(ctx, text, maxW) {
  const words = text.split(" ");
  const lines = [];
  let line = "";
  for (const w of words) {
    const t = line ? line + " " + w : w;
    if (ctx.measureText(t).width > maxW && line) { lines.push(line); line = w; }
    else line = t;
  }
  if (line) lines.push(line);
  return lines;
}

/**
 * @param {string} key   stable seed (album name, playlist id…)
 * @param {object} opt   {title, subtitle, hue, kind:'album'|'liked'|'playlist'}
 * @returns {{url:string,color:string,rgb:number[]}}
 */
export function cover(key, opt = {}) {
  const ck = key + "|" + (opt.title || "") + "|" + (opt.kind || "");
  if (cache.has(ck)) return cache.get(ck);
  const size = 480;
  const c = document.createElement("canvas");
  c.width = c.height = size;
  const ctx = c.getContext("2d");
  const r = rng(hash(key));
  let baseHue = opt.hue ?? Math.floor(r() * 360);
  // "winter" anything leans cold
  if (/winter|snow|ice|cold/i.test(key) && opt.hue == null) baseHue = 200 + r() * 40;
  const style = Math.floor(r() * 3);
  let rgb;

  if (opt.kind === "liked") {
    const g = ctx.createLinearGradient(0, 0, size, size);
    g.addColorStop(0, hsl(baseHue, 85, 58));
    g.addColorStop(1, hsl(baseHue + 50, 70, 30));
    ctx.fillStyle = g;
    ctx.fillRect(0, 0, size, size);
    ctx.fillStyle = "#fff";
    ctx.translate(size / 2, size / 2 + 8);
    ctx.scale(7.2, 7.2);
    ctx.translate(-12, -12);
    ctx.fill(new Path2D("M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1-1.1a5.5 5.5 0 0 0-7.8 7.8l1 1.1L12 21l7.8-7.5 1-1.1a5.5 5.5 0 0 0 0-7.8z"));
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    rgb = hslToRgb(baseHue + 20, 70, 40);
  } else {
    // base
    ctx.fillStyle = hsl(baseHue, 45, 14);
    ctx.fillRect(0, 0, size, size);
    // soft colour fields
    ctx.filter = "blur(50px)";
    for (let i = 0; i < 5; i++) {
      const hue = baseHue + (r() - 0.5) * 90;
      ctx.fillStyle = hsl(hue, 60 + r() * 30, 35 + r() * 30, 0.9);
      ctx.beginPath();
      ctx.arc(r() * size, r() * size, 90 + r() * 160, 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.filter = "none";
    // a geometric accent
    ctx.strokeStyle = "rgba(255,255,255,0.75)";
    ctx.fillStyle = "rgba(255,255,255,0.9)";
    if (style === 0) {
      ctx.lineWidth = 3;
      const cx = size * (0.55 + r() * 0.2), cy = size * (0.3 + r() * 0.15);
      for (let i = 0; i < 6; i++) {
        ctx.globalAlpha = 0.85 - i * 0.13;
        ctx.beginPath();
        ctx.arc(cx, cy, 40 + i * 26, 0, Math.PI * 2);
        ctx.stroke();
      }
    } else if (style === 1) {
      ctx.lineWidth = 2;
      const n = 28;
      for (let i = 0; i < n; i++) {
        ctx.globalAlpha = 0.25 + 0.6 * (i / n);
        const y = size * 0.12 + i * 8;
        ctx.beginPath();
        for (let x = 0; x <= size; x += 8) {
          const yy = y + Math.sin(x / 40 + i / 3) * 14 * Math.sin(i / 5);
          x ? ctx.lineTo(x, yy) : ctx.moveTo(x, yy);
        }
        ctx.stroke();
      }
    } else {
      for (let i = 0; i < 60; i++) {
        ctx.globalAlpha = r();
        ctx.beginPath();
        ctx.arc(r() * size, r() * size * 0.6, r() * 3 + 0.6, 0, Math.PI * 2);
        ctx.fill();
      }
    }
    ctx.globalAlpha = 1;
    grain(ctx, size, r);
    // vignette for the type
    const v = ctx.createLinearGradient(0, size * 0.5, 0, size);
    v.addColorStop(0, "rgba(0,0,0,0)");
    v.addColorStop(1, "rgba(0,0,0,0.55)");
    ctx.fillStyle = v;
    ctx.fillRect(0, 0, size, size);

    if (opt.title) {
      ctx.fillStyle = "#fff";
      ctx.font = `800 ${opt.title.length > 16 ? 50 : 62}px system-ui, -apple-system, "Segoe UI", sans-serif`;
      ctx.textBaseline = "alphabetic";
      const lines = wrap(ctx, opt.title, size - 64).slice(0, 3);
      const lh = opt.title.length > 16 ? 54 : 64;
      lines.forEach((l, i) => ctx.fillText(l, 32, size - 36 - (lines.length - 1 - i) * lh));
    }
    if (opt.subtitle) {
      ctx.font = `600 22px system-ui, -apple-system, sans-serif`;
      ctx.fillStyle = "rgba(255,255,255,0.85)";
      ctx.fillText(opt.subtitle.toUpperCase(), 32, 52);
    }
    rgb = hslToRgb(baseHue, 50, 38);
  }
  const out = { url: c.toDataURL("image/jpeg", 0.88), color: `rgb(${rgb.join(",")})`, rgb };
  cache.set(ck, out);
  return out;
}

/** A 2×2 mosaic from four cover URLs (playlist art). */
export function mosaic(key, urls) {
  const ck = "mosaic|" + key + "|" + urls.join("|");
  if (cache.has(ck)) return Promise.resolve(cache.get(ck));
  return Promise.all(urls.map((u) => new Promise((res) => {
    const im = new Image();
    im.onload = () => res(im);
    im.onerror = () => res(null);
    im.src = u;
  }))).then((imgs) => {
    const size = 480, h = size / 2;
    const c = document.createElement("canvas");
    c.width = c.height = size;
    const ctx = c.getContext("2d");
    imgs.forEach((im, i) => im && ctx.drawImage(im, (i % 2) * h, Math.floor(i / 2) * h, h, h));
    const out = c.toDataURL("image/jpeg", 0.88);
    cache.set(ck, out);
    return out;
  });
}

/** Average colour of an image URL (for imported artwork). */
export function averageColor(url) {
  return new Promise((res) => {
    const im = new Image();
    im.onload = () => {
      const c = document.createElement("canvas");
      c.width = c.height = 16;
      const ctx = c.getContext("2d");
      ctx.drawImage(im, 0, 0, 16, 16);
      const d = ctx.getImageData(0, 0, 16, 16).data;
      let r = 0, g = 0, b = 0;
      for (let i = 0; i < d.length; i += 4) { r += d[i]; g += d[i + 1]; b += d[i + 2]; }
      const n = d.length / 4;
      const rgb = [r / n, g / n, b / n].map((v) => Math.round(v * 0.8));
      res({ color: `rgb(${rgb.join(",")})`, rgb });
    };
    im.onerror = () => res({ color: "rgb(60,60,60)", rgb: [60, 60, 60] });
    im.src = url;
  });
}
