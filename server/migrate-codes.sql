-- One-time migration of the live database from phone + password accounts to friend codes.
-- npx wrangler d1 execute dhikr-poke --remote --file=migrate-codes.sql
CREATE TABLE users_new (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  code       TEXT UNIQUE,
  name       TEXT NOT NULL,
  fcm        TEXT,
  created_at INTEGER NOT NULL,
  phone      TEXT,
  pw_hash    TEXT,
  pw_salt    TEXT
);
INSERT INTO users_new (id, code, name, fcm, created_at, phone, pw_hash, pw_salt)
  SELECT id, NULL, name, fcm, created_at, phone, pw_hash, pw_salt FROM users;
DROP TABLE users;
ALTER TABLE users_new RENAME TO users;
-- Existing accounts get a random 6-character code (no 0/O/1/I/L).
UPDATE users SET code =
  substr('23456789ABCDEFGHJKMNPQRSTUVWXYZ', 1 + (abs(random()) % 31), 1) ||
  substr('23456789ABCDEFGHJKMNPQRSTUVWXYZ', 1 + (abs(random()) % 31), 1) ||
  substr('23456789ABCDEFGHJKMNPQRSTUVWXYZ', 1 + (abs(random()) % 31), 1) ||
  substr('23456789ABCDEFGHJKMNPQRSTUVWXYZ', 1 + (abs(random()) % 31), 1) ||
  substr('23456789ABCDEFGHJKMNPQRSTUVWXYZ', 1 + (abs(random()) % 31), 1) ||
  substr('23456789ABCDEFGHJKMNPQRSTUVWXYZ', 1 + (abs(random()) % 31), 1)
WHERE code IS NULL;
