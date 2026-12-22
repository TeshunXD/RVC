// Starts the real Worker (`wrangler dev`) with a throwaway D1 database for the API tests.
// Nothing here touches the live site or its database.
import { spawn } from "node:child_process";
import { mkdtempSync, writeFileSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { DatabaseSync } from "node:sqlite";

export const ROOT = resolve(import.meta.dirname, "../..");
export const DAY = 86400000;
export const lib = JSON.parse(readFileSync(join(ROOT, "player/library.json"), "utf8"));
const PORT = 8600 + Math.floor(Math.random() * 300);
export const BASE = `http://127.0.0.1:${PORT}`;
const dir = mkdtempSync(join(tmpdir(), "nocturne-api-"));
let proc, db;

export async function api(path, { method = "GET", body, token, raw } = {}) {
  const r = await fetch(BASE + "/api/" + path, { method, headers: { ...(token ? { Authorization: "Bearer " + token } : {}), "Content-Type": "application/json" }, body: body === undefined ? undefined : JSON.stringify(body) });
  if (raw) return r;
  return { status: r.status, ...(await r.json()) };
}
export const signup = async (username) => (await api("signup", { method: "POST", body: { username, password: "password-" + username } })).token;
export const sql = (name) => readFileSync(join(ROOT, "worker", name), "utf8");

/** Runs the Worker and returns its database, with only the accounts tables in it. */
export async function start() {
  writeFileSync(join(dir, "wrangler.json"), JSON.stringify({
    name: "nocturne-test", compatibility_date: "2026-12-01", main: join(ROOT, "worker/index.js"),
    assets: { directory: join(ROOT, "site"), binding: "ASSETS", run_worker_first: ["/api/*"] },
    d1_databases: [{ binding: "DB", database_name: "t", database_id: "t" }],
  }));
  proc = spawn("wrangler", ["dev", "-c", join(dir, "wrangler.json"), "--port", String(PORT), "--inspector-port", String(PORT + 1000), "--persist-to", join(dir, "state")], { stdio: ["ignore", "pipe", "pipe"], detached: true });
  let log = "";
  await new Promise((ok, no) => {
    const on = (d) => { log += d; if (/Ready on/.test(log)) ok(); };
    proc.stdout.on("data", on); proc.stderr.on("data", on);
    proc.on("exit", () => no(new Error("wrangler stopped:\n" + log)));
    setTimeout(() => no(new Error("wrangler didn't start:\n" + log)), 60000).unref();
  });
  await fetch(BASE + "/api/catalog"); // creates the database file
  const d1 = join(dir, "state/v3/d1/miniflare-D1DatabaseObject");
  db = new DatabaseSync(join(d1, readdirSync(d1).find((f) => f.endsWith(".sqlite") && !f.startsWith("metadata"))));
  db.exec("PRAGMA busy_timeout = 3000");
  db.exec(sql("schema.sql"));
  return db;
}
export function stop() {
  db?.close();
  try { process.kill(-proc.pid); } catch { /* gone */ }
  rmSync(dir, { recursive: true, force: true });
}
