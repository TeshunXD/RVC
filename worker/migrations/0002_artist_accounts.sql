-- Verified artist accounts (worker/artists.js). Only adds tables: nothing that exists is touched, and
-- running it twice changes nothing. Apply it after 0001_public_stats.sql.
--   npx wrangler d1 execute nocturne-accounts --remote --file worker/migrations/0002_artist_accounts.sql

-- requests for an artist page. status: pending, approved, declined, cancelled (by its account) or revoked.
-- Decided requests are kept, so that the account can see the answer and the daily limit can be counted
CREATE TABLE IF NOT EXISTS artist_claims (id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL, artist TEXT NOT NULL, note TEXT NOT NULL DEFAULT '', status TEXT NOT NULL DEFAULT 'pending', created INTEGER NOT NULL, decided INTEGER);
CREATE UNIQUE INDEX IF NOT EXISTS artist_claims_one_pending ON artist_claims(user_id, artist) WHERE status = 'pending';
CREATE INDEX IF NOT EXISTS artist_claims_user ON artist_claims(user_id, created);
CREATE INDEX IF NOT EXISTS artist_claims_status ON artist_claims(status, created);
-- which accounts own an artist page. Rows only ever come from the admin
CREATE TABLE IF NOT EXISTS artist_owners (artist TEXT NOT NULL, user_id INTEGER NOT NULL, since INTEGER NOT NULL, PRIMARY KEY (artist, user_id)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS artist_owners_user ON artist_owners(user_id);
-- a bio written by an owner, shown in place of the one in player/artists/bios.json. user_id: who wrote it
CREATE TABLE IF NOT EXISTS artist_bios (artist TEXT PRIMARY KEY, bio TEXT NOT NULL, user_id INTEGER NOT NULL, updated INTEGER NOT NULL) WITHOUT ROWID;
