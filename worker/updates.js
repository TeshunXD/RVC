// Android app updates, read-only, from the R2 bucket "nocturne-updates":
//   /updates/latest.json                 the newest release (versionName, versionCode, url, size, sha256, notes, minSdk, channel)
//   /updates/latest-<channel>.json       other channels (e.g. beta), when published
//   /updates/releases/nocturne-x.y.z.apk the APKs (immutable: a version is never re-uploaded)
// Uploads happen only from the release workflow (.github/workflows/android-release.yml) with an API token;
// nothing here can write to the bucket.
const NAME = /^\/updates\/(latest(?:-[a-z0-9]+)?\.json|releases\/nocturne-\d+\.\d+\.\d+(?:-[a-z0-9.]+)?\.apk)$/;

export async function handleUpdates(request, env) {
  if (request.method !== "GET" && request.method !== "HEAD") return new Response("Method not allowed", { status: 405, headers: { Allow: "GET, HEAD" } });
  const path = new URL(request.url).pathname;
  const m = NAME.exec(path);
  if (!m) return new Response("Not found", { status: 404 });
  if (!env.UPDATES) return new Response("Updates are not configured", { status: 503 });
  const key = m[1];
  const isApk = key.endsWith(".apk");

  const range = parseRange(request.headers.get("Range"));
  const obj = request.method === "HEAD" ? await env.UPDATES.head(key) : await env.UPDATES.get(key, range ? { range } : {});
  if (!obj) return new Response("Not found", { status: 404, headers: { "Cache-Control": "no-store" } });

  const headers = new Headers();
  obj.writeHttpMetadata(headers);
  headers.set("ETag", obj.httpEtag);
  headers.set("Accept-Ranges", "bytes");
  headers.set("Access-Control-Allow-Origin", "*");
  headers.set("X-Content-Type-Options", "nosniff");
  if (isApk) {
    headers.set("Content-Type", "application/vnd.android.package-archive");
    headers.set("Cache-Control", "public, max-age=31536000, immutable");
    headers.set("Content-Disposition", `attachment; filename="${key.split("/").pop()}"`);
  } else {
    headers.set("Content-Type", "application/json; charset=utf-8");
    headers.set("Cache-Control", "no-cache");
  }

  if (request.method === "HEAD") { headers.set("Content-Length", String(obj.size)); return new Response(null, { headers }); }
  if (range && obj.range) {
    const start = obj.range.offset ?? 0;
    const len = obj.range.length ?? obj.size - start;
    headers.set("Content-Range", `bytes ${start}-${start + len - 1}/${obj.size}`);
    headers.set("Content-Length", String(len));
    return new Response(obj.body, { status: 206, headers });
  }
  headers.set("Content-Length", String(obj.size));
  return new Response(obj.body, { headers });
}

// "bytes=100-" / "bytes=100-199" / "bytes=-500" -> R2 range
function parseRange(h) {
  const m = h && /^bytes=(\d*)-(\d*)$/.exec(h.trim());
  if (!m || (m[1] === "" && m[2] === "")) return null;
  if (m[1] === "") return { suffix: Number(m[2]) };
  const offset = Number(m[1]);
  return m[2] === "" ? { offset } : { offset, length: Number(m[2]) - offset + 1 };
}
