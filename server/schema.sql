-- Database for the poke server (Cloudflare D1, which is SQLite).
-- Apply with:  npx wrangler d1 execute dhikr-poke --remote --file=schema.sql

CREATE TABLE IF NOT EXISTS users (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  code       TEXT UNIQUE,               -- friend code, e.g. K7P2QX
  name       TEXT NOT NULL,
  fcm        TEXT,                      -- Firebase Cloud Messaging token of the phone
  created_at INTEGER NOT NULL,
  phone      TEXT,                      -- unused (phone + password sign-in, before friend codes)
  pw_hash    TEXT,
  pw_salt    TEXT
);

-- Tokens the phones keep. Only a SHA-256 of the token is stored.
CREATE TABLE IF NOT EXISTS sessions (
  token_hash TEXT PRIMARY KEY,
  user_id    INTEGER NOT NULL,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id);

-- People someone added to their Poke screen. blocked = 1: their pokes are dropped.
CREATE TABLE IF NOT EXISTS contacts (
  owner_id   INTEGER NOT NULL,
  contact_id INTEGER NOT NULL,
  blocked    INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (owner_id, contact_id)
);

CREATE TABLE IF NOT EXISTS pokes (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  from_id    INTEGER NOT NULL,
  to_id      INTEGER NOT NULL,
  text       TEXT NOT NULL,
  count      INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  acked_at   INTEGER,                   -- the receiver's phone showed it
  done_at    INTEGER                    -- the receiver finished it
);
CREATE INDEX IF NOT EXISTS idx_pokes_to ON pokes(to_id, acked_at);
CREATE INDEX IF NOT EXISTS idx_pokes_from ON pokes(from_id, created_at);

-- Failed sign-ins and look-ups, for rate limiting.
CREATE TABLE IF NOT EXISTS attempts (
  kind TEXT NOT NULL,
  key  TEXT NOT NULL,
  ts   INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_attempts ON attempts(kind, key, ts);
