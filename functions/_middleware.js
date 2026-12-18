// Cloudflare Pages (nocturne-music.pages.dev): the static site is served by Pages; accounts,
// app updates, the Discord relay and the music (which needs byte-range seeking) are answered by the Worker.
const WORKER = "https://nocturne.teshunellison9.workers.dev";

export async function onRequest({ request, next }) {
  const url = new URL(request.url);
  if (!/^\/(api|updates|Music)\//.test(url.pathname)) return next();
  return fetch(new Request(WORKER + url.pathname + url.search, request));
}
