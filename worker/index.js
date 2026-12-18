// Serves the site's static files, adding byte-range support for the music.
// Cloudflare's static asset hosting answers every Range request with the whole file (200),
// which makes browsers jump back to 0:00 when you seek. This slices the file instead (206).
import { handleApi } from "./api.js";
import { handleUpdates } from "./updates.js";

export default {
  async fetch(request, env) {
    const url = new URL(request.url), path = url.pathname;
    // the site moved to Pages; people opening the old address are sent there
    if (url.hostname.endsWith(".workers.dev") && /^\/(player\/(index\.html)?)?$/.test(path) && !url.searchParams.has("code"))
      return Response.redirect("https://nocturnemusic.pages.dev" + (path === "/" ? "/player/" : path) + url.search, 301);
    if (path.startsWith("/api/")) return handleApi(request, env);
    if (path.startsWith("/updates/")) return handleUpdates(request, env);
    const range = request.headers.get("Range");
    const plain = new Request(request.url, { method: request.method, headers: stripRange(request.headers) });
    const res = await env.ASSETS.fetch(plain);
    if (!res.ok || !/^\/Music\//.test(new URL(request.url).pathname)) return res;

    const body = await res.arrayBuffer();
    const size = body.byteLength;
    const headers = new Headers(res.headers);
    headers.set("Accept-Ranges", "bytes");
    headers.delete("Content-Encoding");

    const m = range && /^bytes=(\d*)-(\d*)$/.exec(range.trim());
    if (!m || (m[1] === "" && m[2] === "")) {
      headers.set("Content-Length", String(size));
      return new Response(request.method === "HEAD" ? null : body, { status: 200, headers });
    }
    let start, end;
    if (m[1] === "") { start = Math.max(0, size - Number(m[2])); end = size - 1; } // last N bytes
    else { start = Number(m[1]); end = m[2] === "" ? size - 1 : Math.min(Number(m[2]), size - 1); }
    if (start >= size || start > end) {
      headers.set("Content-Range", `bytes */${size}`);
      return new Response(null, { status: 416, headers });
    }
    headers.set("Content-Range", `bytes ${start}-${end}/${size}`);
    headers.set("Content-Length", String(end - start + 1));
    return new Response(request.method === "HEAD" ? null : body.slice(start, end + 1), { status: 206, headers });
  },
};

function stripRange(h) {
  const out = new Headers(h);
  out.delete("Range");
  out.delete("If-Range");
  return out;
}
