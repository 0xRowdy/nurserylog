import type { DatabaseSync } from 'node:sqlite'

export function initSchema(db: DatabaseSync) {
  db.exec(`
    PRAGMA busy_timeout = 5000;
    PRAGMA journal_mode = WAL;
    PRAGMA foreign_keys = ON;
    PRAGMA secure_delete = ON;
    CREATE TABLE IF NOT EXISTS household (
      id INTEGER PRIMARY KEY CHECK (id = 1), baby TEXT NOT NULL, revision INTEGER NOT NULL DEFAULT 0
    ) STRICT;
    CREATE TABLE IF NOT EXISTS members (
      id TEXT PRIMARY KEY, name TEXT NOT NULL, owner INTEGER NOT NULL,
      revoked INTEGER NOT NULL DEFAULT 0, shortcut TEXT UNIQUE
    ) STRICT;
    CREATE TABLE IF NOT EXISTS sessions (
      hash TEXT PRIMARY KEY, member TEXT NOT NULL REFERENCES members, expires INTEGER NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS invites (
      hash TEXT PRIMARY KEY, member TEXT REFERENCES members, expires INTEGER NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS home_assistant (
      id INTEGER PRIMARY KEY CHECK (id = 1), hash TEXT NOT NULL, lastContact INTEGER
    ) STRICT;
    CREATE TABLE IF NOT EXISTS newborn_mode (
      id INTEGER PRIMARY KEY CHECK (id = 1), settings TEXT NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS entries (
      id TEXT PRIMARY KEY, body TEXT, author TEXT NOT NULL REFERENCES members,
      updatedBy TEXT NOT NULL REFERENCES members, version INTEGER NOT NULL, photo BLOB, initialHash TEXT NOT NULL
    ) STRICT;
    CREATE UNIQUE INDEX IF NOT EXISTS active_timer ON entries(json_extract(body,'$.kind'))
      WHERE json_extract(body,'$.running') = 1;
    CREATE INDEX IF NOT EXISTS recent_activity ON entries(json_extract(body,'$.kind'),json_extract(body,'$.start') DESC);
    CREATE TABLE IF NOT EXISTS push_keys (
      id INTEGER PRIMARY KEY CHECK(id=1), privateKey TEXT NOT NULL, publicKey TEXT NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS push_devices (
      session TEXT PRIMARY KEY REFERENCES sessions(hash) ON DELETE CASCADE,
      endpoint TEXT NOT NULL UNIQUE, p256dh TEXT NOT NULL, auth TEXT NOT NULL,
      updates INTEGER NOT NULL, feed INTEGER NOT NULL, diaper INTEGER NOT NULL,
      sentFeed INTEGER NOT NULL, sentDiaper INTEGER NOT NULL
    ) STRICT;
  `)
}

export function pruneExpiredSessions(db: DatabaseSync, now = Date.now()) {
  db.prepare('DELETE FROM sessions WHERE expires <= ?').run(now)
}

export function stripCredentials(db: DatabaseSync) {
  db.exec(`PRAGMA journal_mode=DELETE; PRAGMA secure_delete=ON;
    DROP TABLE IF EXISTS home_assistant;
    DROP TABLE IF EXISTS push_devices;
    DROP TABLE IF EXISTS push_keys;
    DELETE FROM sessions; DELETE FROM invites; UPDATE members SET shortcut=NULL;`)
}
