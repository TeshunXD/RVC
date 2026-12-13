// Minimal ID3v2.3/2.4 reader: title, artist, album and embedded picture.
// Used for files you drag into the player. Anything else falls back to the filename.

function syncsafe(b, o) {
  return (b[o] << 21) | (b[o + 1] << 14) | (b[o + 2] << 7) | b[o + 3];
}

function decodeText(bytes) {
  const enc = bytes[0];
  const body = bytes.subarray(1);
  let label = "latin1";
  if (enc === 1) label = "utf-16";
  else if (enc === 2) label = "utf-16be";
  else if (enc === 3) label = "utf-8";
  return new TextDecoder(label).decode(body).replace(/\0+$/, "").replace(/\0/g, " / ").trim();
}

export async function readTags(file) {
  const head = new Uint8Array(await file.slice(0, 10).arrayBuffer());
  if (head[0] !== 0x49 || head[1] !== 0x44 || head[2] !== 0x33) return {};
  const ver = head[3];
  const size = syncsafe(head, 6);
  const b = new Uint8Array(await file.slice(10, 10 + size).arrayBuffer());
  const tags = {};
  let o = 0;
  while (o + 10 < b.length) {
    const id = String.fromCharCode(b[o], b[o + 1], b[o + 2], b[o + 3]);
    if (!/^[A-Z0-9]{4}$/.test(id)) break;
    const len = ver === 4 ? syncsafe(b, o + 4)
      : (b[o + 4] << 24) | (b[o + 5] << 16) | (b[o + 6] << 8) | b[o + 7];
    const data = b.subarray(o + 10, o + 10 + len);
    if (id === "TIT2") tags.title = decodeText(data);
    else if (id === "TPE1") tags.artist = decodeText(data);
    else if (id === "TALB") tags.album = decodeText(data);
    else if (id === "TPE2") tags.albumArtist = decodeText(data);
    else if (id === "TYER" || id === "TDRC") tags.year = decodeText(data);
    else if (id === "TRCK") tags.track = decodeText(data);
    else if (id === "TCON") tags.genre = decodeText(data).replace(/^\((\d+)\)$/, "");
    else if (id === "APIC" && !tags.picture) {
      const enc = data[0];
      let p = 1;
      while (data[p] !== 0) p++;
      const mime = new TextDecoder("latin1").decode(data.subarray(1, p)) || "image/jpeg";
      p += 2; // terminator + picture type
      if (enc === 1 || enc === 2) { while (!(data[p] === 0 && data[p + 1] === 0)) p += 2; p += 2; }
      else { while (data[p] !== 0) p++; p++; }
      tags.picture = new Blob([data.subarray(p)], { type: mime.includes("/") ? mime : "image/" + mime.toLowerCase() });
    }
    o += 10 + len;
  }
  return tags;
}
