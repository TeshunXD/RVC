// Read the title, artist, album, year, track number, genre and cover from an audio file you import.
// MP3 (ID3), FLAC (Vorbis comments + PICTURE), OGG Vorbis/Opus, M4A/AAC/ALAC (iTunes atoms) and
// WAV (RIFF INFO). Whatever is missing falls back to the file name in the caller.
import { readTags as readId3 } from "./id3.js";

const td = (bytes, label = "utf-8") => {
  let s;
  try { s = new TextDecoder(label, { fatal: label === "utf-8" }).decode(bytes); } catch { s = new TextDecoder("latin1").decode(bytes); }
  return s.replace(/\0+$/, "").trim();
};
const slice = async (f, a, b) => new Uint8Array(await f.slice(a, b).arrayBuffer());
const u32be = (b, o) => ((b[o] << 24) >>> 0) + (b[o + 1] << 16) + (b[o + 2] << 8) + b[o + 3];
const u32le = (b, o) => (b[o] | (b[o + 1] << 8) | (b[o + 2] << 16)) + ((b[o + 3] << 24) >>> 0);
const str = (b, o, n) => String.fromCharCode(...b.subarray(o, o + n));

export async function readTags(file) {
  const head = await slice(file, 0, 12);
  try {
    if (str(head, 0, 3) === "ID3") return tidy(await readId3(file));
    if (str(head, 0, 4) === "fLaC") return tidy(await flac(file));
    if (str(head, 0, 4) === "OggS") return tidy(await ogg(file));
    if (str(head, 4, 4) === "ftyp") return tidy(await mp4(file));
    if (str(head, 0, 4) === "RIFF" && str(head, 8, 4) === "WAVE") return tidy(await wav(file));
  } catch { /* unreadable tags: use the file name */ }
  return {};
}

function tidy(t) {
  const out = {};
  for (const k of ["title", "artist", "album", "albumArtist", "genre"]) if (t[k] && String(t[k]).trim()) out[k] = String(t[k]).trim();
  const y = /\d{4}/.exec(t.year || "");
  if (y) out.year = y[0];
  const n = parseInt(t.track, 10);
  if (n > 0) out.track = n;
  if (t.picture && t.picture.size > 100) out.picture = t.picture;
  return out;
}

// ---- Vorbis comments (FLAC, OGG)
function vorbis(b, o, out) {
  const vlen = u32le(b, o); o += 4 + vlen;
  const n = u32le(b, o); o += 4;
  for (let i = 0; i < n && o < b.length; i++) {
    const len = u32le(b, o); o += 4;
    const s = td(b.subarray(o, o + len)); o += len;
    const eq = s.indexOf("=");
    if (eq < 0) continue;
    const k = s.slice(0, eq).toUpperCase(), v = s.slice(eq + 1);
    if (k === "TITLE") out.title ??= v;
    else if (k === "ARTIST") out.artist ??= v;
    else if (k === "ALBUM") out.album ??= v;
    else if (k === "ALBUMARTIST") out.albumArtist ??= v;
    else if (k === "DATE" || k === "YEAR") out.year ??= v;
    else if (k === "TRACKNUMBER") out.track ??= v;
    else if (k === "GENRE") out.genre ??= v;
    else if (k === "METADATA_BLOCK_PICTURE" && !out.picture) {
      try { out.picture = flacPicture(Uint8Array.from(atob(v), (c) => c.charCodeAt(0)), 0); } catch { /* bad base64 */ }
    }
  }
  return out;
}

function flacPicture(b, o) {
  const type = u32be(b, o); o += 4;
  const ml = u32be(b, o); o += 4; const mime = td(b.subarray(o, o + ml), "latin1"); o += ml;
  const dl = u32be(b, o); o += 4 + dl + 16;
  const len = u32be(b, o); o += 4;
  return Object.assign(new Blob([b.slice(o, o + len)], { type: mime || "image/jpeg" }), { kind: type });
}

async function flac(file) {
  const out = {};
  let o = 4, last = false;
  while (!last && o < file.size) {
    const h = await slice(file, o, o + 4);
    last = !!(h[0] & 0x80);
    const type = h[0] & 0x7f, len = (h[1] << 16) | (h[2] << 8) | h[3];
    o += 4;
    if (type === 4 || type === 6) {
      const b = await slice(file, o, o + len);
      if (type === 4) vorbis(b, 0, out);
      else { const p = flacPicture(b, 0); if (!out.picture || p.kind === 3) out.picture = p; }
    }
    o += len;
  }
  return out;
}

async function ogg(file) {
  // join the packets of the first pages until the comment header is complete
  const b = await slice(file, 0, Math.min(file.size, 4 << 20));
  const packets = [];
  let cur = [], o = 0;
  while (o + 27 < b.length && packets.length < 2 && str(b, o, 4) === "OggS") {
    const nseg = b[o + 26], segs = b.subarray(o + 27, o + 27 + nseg);
    let p = o + 27 + nseg;
    for (const s of segs) {
      cur.push(b.subarray(p, p + s)); p += s;
      if (s < 255) { packets.push(concat(cur)); cur = []; }
    }
    o = p;
  }
  const c = packets[1];
  if (!c) return {};
  if (str(c, 1, 6) === "vorbis") return vorbis(c, 7, {});
  if (str(c, 0, 8) === "OpusTags") return vorbis(c, 8, {});
  return {};
}

const concat = (parts) => {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
};

// ---- MP4 / M4A
async function mp4(file) {
  // walk the top level for "moov" (it can sit at the end of the file)
  let o = 0, moov = null;
  while (o + 8 <= file.size) {
    const h = await slice(file, o, o + 16);
    let size = u32be(h, 0);
    const type = str(h, 4, 4);
    if (size === 1) size = u32be(h, 8) * 2 ** 32 + u32be(h, 12);
    else if (size === 0) size = file.size - o;
    if (size < 8) break;
    if (type === "moov") { moov = await slice(file, o, o + size); break; }
    o += size;
  }
  if (!moov) return {};
  const find = (b, start, end, path) => {
    let p = start;
    while (p + 8 <= end) {
      const size = u32be(b, p), type = str(b, p + 4, 4);
      if (size < 8) return null;
      if (type === path[0]) {
        if (path.length === 1) return [p, p + size];
        const inner = type === "meta" ? p + 12 : p + 8;
        return find(b, inner, p + size, path.slice(1));
      }
      p += size;
    }
    return null;
  };
  const ilst = find(moov, 8, moov.length, ["udta", "meta", "ilst"]);
  if (!ilst) return {};
  const out = {};
  let p = ilst[0] + 8;
  while (p + 8 <= ilst[1]) {
    const size = u32be(moov, p), key = str(moov, p + 4, 4);
    if (size < 8) break;
    const d = find(moov, p + 8, p + size, ["data"]);
    if (d) {
      const kind = u32be(moov, d[0] + 8) & 0xffffff, val = moov.subarray(d[0] + 16, d[1]);
      const text = () => td(val);
      if (key === "©nam") out.title = text();
      else if (key === "©ART") out.artist = text();
      else if (key === "©alb") out.album = text();
      else if (key === "aART") out.albumArtist = text();
      else if (key === "©day") out.year = text();
      else if (key === "©gen") out.genre = text();
      else if (key === "trkn" && val.length >= 4) out.track = String((val[2] << 8) | val[3]);
      else if (key === "covr" && !out.picture) out.picture = new Blob([val.slice()], { type: kind === 14 ? "image/png" : "image/jpeg" });
    }
    p += size;
  }
  return out;
}

// ---- WAV
async function wav(file) {
  const out = {};
  let o = 12;
  while (o + 8 <= file.size) {
    const h = await slice(file, o, o + 12);
    const id = str(h, 0, 4), len = u32le(h, 4);
    if (id === "LIST" && str(h, 8, 4) === "INFO") {
      const b = await slice(file, o + 12, o + 8 + len);
      let p = 0;
      while (p + 8 <= b.length) {
        const k = str(b, p, 4), l = u32le(b, p + 4), v = td(b.subarray(p + 8, p + 8 + l));
        if (k === "INAM") out.title = v;
        else if (k === "IART") out.artist = v;
        else if (k === "IPRD") out.album = v;
        else if (k === "ICRD") out.year = v;
        else if (k === "IGNR") out.genre = v;
        else if (k === "ITRK") out.track = v;
        p += 8 + l + (l & 1);
      }
    } else if (id === "id3 " || id === "ID3 ") {
      const sub = file.slice(o + 8, o + 8 + len);
      Object.assign(out, await readId3(sub).catch(() => ({})));
    }
    o += 8 + len + (len & 1);
  }
  return out;
}
