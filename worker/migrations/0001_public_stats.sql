-- Profiles, public play counts, likes and follows (worker/social.js). Only adds tables: accounts,
-- sessions and synced libraries are not touched, and running it twice changes nothing.
--   npx wrangler d1 execute nocturne-accounts --remote --file worker/migrations/0001_public_stats.sql

-- one row per counted play; the same play (account, moment, song) can only be stored once.
-- imported = 1: dated plays that were already in the account's history when it was first imported
CREATE TABLE IF NOT EXISTS plays (user_id INTEGER NOT NULL, at INTEGER NOT NULL, track_id TEXT NOT NULL, ms INTEGER NOT NULL DEFAULT 0, imported INTEGER NOT NULL DEFAULT 0, rid TEXT, PRIMARY KEY (user_id, at, track_id)) WITHOUT ROWID;
-- rollup per account and song. plays = everything (imported included); last_at only moves with new plays
CREATE TABLE IF NOT EXISTS user_tracks (user_id INTEGER NOT NULL, track_id TEXT NOT NULL, plays INTEGER NOT NULL DEFAULT 0, imported INTEGER NOT NULL DEFAULT 0, first_at INTEGER, last_at INTEGER, PRIMARY KEY (user_id, track_id)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS user_tracks_recent ON user_tracks(last_at, track_id, user_id);
-- rollups for everyone: totals per song, and per song and day (for the chart)
CREATE TABLE IF NOT EXISTS track_stats (track_id TEXT PRIMARY KEY, plays INTEGER NOT NULL DEFAULT 0, likes INTEGER NOT NULL DEFAULT 0) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS track_days (day INTEGER NOT NULL, track_id TEXT NOT NULL, plays INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (day, track_id)) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS likes (user_id INTEGER NOT NULL, track_id TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (user_id, track_id)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS likes_track ON likes(track_id);
CREATE TABLE IF NOT EXISTS artist_follows (user_id INTEGER NOT NULL, artist TEXT NOT NULL, PRIMARY KEY (user_id, artist)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS artist_follows_artist ON artist_follows(artist);
CREATE TABLE IF NOT EXISTS user_follows (follower INTEGER NOT NULL, followee INTEGER NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (follower, followee)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS user_follows_followee ON user_follows(followee);
-- nothing personal is public until its owner turns it on (all three switches start at 0)
CREATE TABLE IF NOT EXISTS profiles (user_id INTEGER PRIMARY KEY, name TEXT, bio TEXT, picture TEXT, public INTEGER NOT NULL DEFAULT 0, show_activity INTEGER NOT NULL DEFAULT 0, show_likes INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS profiles_public ON profiles(public);
CREATE TABLE IF NOT EXISTS pictures (id TEXT PRIMARY KEY, user_id INTEGER NOT NULL, type TEXT NOT NULL, data BLOB NOT NULL, created INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS pictures_user ON pictures(user_id);
CREATE TABLE IF NOT EXISTS public_playlists (user_id INTEGER NOT NULL, playlist_id TEXT NOT NULL, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', track_ids TEXT NOT NULL DEFAULT '[]', picture TEXT, updated INTEGER NOT NULL, PRIMARY KEY (user_id, playlist_id));
-- bookkeeping per account: when its old counts were imported, what "clear history" cut off, the daily play cap
CREATE TABLE IF NOT EXISTS stats_state (user_id INTEGER PRIMARY KEY, imported_at INTEGER NOT NULL, cutoff INTEGER NOT NULL DEFAULT 0, hist_sig TEXT, quota_day INTEGER NOT NULL DEFAULT 0, quota INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS stats_cache (key TEXT PRIMARY KEY, body TEXT NOT NULL, at INTEGER NOT NULL);
