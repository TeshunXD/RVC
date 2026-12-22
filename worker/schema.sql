-- Accounts database (D1 "nocturne-accounts", binding DB). Apply with:
--   npx wrangler d1 execute nocturne-accounts --remote --file worker/schema.sql
CREATE TABLE IF NOT EXISTS users (id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL UNIQUE COLLATE NOCASE, pass TEXT NOT NULL, created TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS sessions (token TEXT PRIMARY KEY, user_id INTEGER NOT NULL, created TEXT NOT NULL, expires INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS sessions_user ON sessions(user_id);
CREATE TABLE IF NOT EXISTS userdata (user_id INTEGER PRIMARY KEY, data TEXT NOT NULL, updated INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS lyrics (track_id TEXT PRIMARY KEY, text TEXT NOT NULL, updated INTEGER NOT NULL, by TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS hidden (track_id TEXT PRIMARY KEY, at INTEGER NOT NULL, by TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS attempts (key TEXT PRIMARY KEY, count INTEGER NOT NULL, first INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
-- Profiles, public play counts, likes and follows: worker/migrations/0001_public_stats.sql, and
-- verified artist accounts: worker/migrations/0002_artist_accounts.sql (apply them after this file, in order).
