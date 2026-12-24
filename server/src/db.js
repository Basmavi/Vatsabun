'use strict';
// Veritabanı katmanı.
//  - DATABASE_URL varsa (PostgreSQL) gerçek PostgreSQL kullanılır.
//  - Yoksa yerel geliştirme/test için PGlite (WASM içinde gerçek Postgres) kullanılır.

const SCHEMA = `
CREATE TABLE IF NOT EXISTS users (
  id          TEXT PRIMARY KEY,
  email       TEXT UNIQUE NOT NULL,
  name        TEXT NOT NULL,
  phone       TEXT UNIQUE,
  about       TEXT NOT NULL DEFAULT '',
  pass_salt   TEXT NOT NULL,
  pass_hash   TEXT NOT NULL,
  pub_key     TEXT NOT NULL,
  enc_priv    TEXT NOT NULL,
  verified    BOOLEAN NOT NULL DEFAULT FALSE,
  created_at  DOUBLE PRECISION NOT NULL
);
CREATE TABLE IF NOT EXISTS email_codes (
  email       TEXT PRIMARY KEY,
  code_hash   TEXT NOT NULL,
  expires_at  DOUBLE PRECISION NOT NULL,
  attempts    INT NOT NULL DEFAULT 0,
  sent_at     DOUBLE PRECISION NOT NULL
);
CREATE TABLE IF NOT EXISTS chats (
  id          TEXT PRIMARY KEY,
  type        TEXT NOT NULL,
  name        TEXT,
  created_by  TEXT NOT NULL,
  direct_key  TEXT UNIQUE,
  created_at  DOUBLE PRECISION NOT NULL
);
CREATE TABLE IF NOT EXISTS chat_members (
  chat_id      TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  user_id      TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  role         TEXT NOT NULL DEFAULT 'member',
  wrapped_key  TEXT NOT NULL,
  wrapped_by   TEXT NOT NULL,
  last_read_id INT NOT NULL DEFAULT 0,
  joined_at    DOUBLE PRECISION NOT NULL,
  PRIMARY KEY (chat_id, user_id)
);
CREATE INDEX IF NOT EXISTS chat_members_user_idx ON chat_members(user_id);
CREATE TABLE IF NOT EXISTS messages (
  id          SERIAL PRIMARY KEY,
  chat_id     TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  sender_id   TEXT NOT NULL,
  client_id   TEXT,
  iv          TEXT NOT NULL,
  ct          TEXT NOT NULL,
  kind        TEXT NOT NULL DEFAULT 'text',
  created_at  DOUBLE PRECISION NOT NULL,
  UNIQUE (chat_id, sender_id, client_id)
);
CREATE INDEX IF NOT EXISTS messages_chat_idx ON messages(chat_id, id);
CREATE TABLE IF NOT EXISTS files (
  id          TEXT PRIMARY KEY,
  chat_id     TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  uploader    TEXT NOT NULL,
  sha512      TEXT NOT NULL,
  size        INT NOT NULL,
  data        BYTEA NOT NULL,
  created_at  DOUBLE PRECISION NOT NULL
);
CREATE INDEX IF NOT EXISTS files_chat_idx ON files(chat_id);
ALTER TABLE messages ADD COLUMN IF NOT EXISTS edited_at DOUBLE PRECISION;
ALTER TABLE messages ADD COLUMN IF NOT EXISTS deleted_at DOUBLE PRECISION;
ALTER TABLE chats ADD COLUMN IF NOT EXISTS pinned_message_id INT;
ALTER TABLE messages ADD COLUMN IF NOT EXISTS once_file TEXT;
ALTER TABLE messages ADD COLUMN IF NOT EXISTS opened_at DOUBLE PRECISION;
CREATE TABLE IF NOT EXISTS scheduled (
  id         SERIAL PRIMARY KEY,
  chat_id    TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  sender_id  TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  client_id  TEXT NOT NULL,
  iv         TEXT NOT NULL,
  ct         TEXT NOT NULL,
  send_at    DOUBLE PRECISION NOT NULL
);
ALTER TABLE users ADD COLUMN IF NOT EXISTS recovery_backup TEXT;
ALTER TABLE users ADD COLUMN IF NOT EXISTS banned BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE IF NOT EXISTS message_reactions (
  message_id INT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  emoji      TEXT NOT NULL,
  PRIMARY KEY (message_id, user_id)
);
CREATE TABLE IF NOT EXISTS broadcasts (
  id         TEXT PRIMARY KEY,
  sender_id  TEXT NOT NULL,
  text       TEXT NOT NULL,
  created_at DOUBLE PRECISION NOT NULL
);
CREATE TABLE IF NOT EXISTS ai_messages (
  id         SERIAL PRIMARY KEY,
  user_id    TEXT NOT NULL,
  role       TEXT NOT NULL,
  text       TEXT NOT NULL,
  created_at DOUBLE PRECISION NOT NULL
);
CREATE INDEX IF NOT EXISTS ai_messages_user ON ai_messages (user_id, id);
ALTER TABLE users ADD COLUMN IF NOT EXISTS two_factor BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN IF NOT EXISTS visibility TEXT NOT NULL DEFAULT 'everyone';
ALTER TABLE users ADD COLUMN IF NOT EXISTS avatar_v DOUBLE PRECISION NOT NULL DEFAULT 0;
ALTER TABLE chats ADD COLUMN IF NOT EXISTS avatar_v DOUBLE PRECISION NOT NULL DEFAULT 0;
CREATE TABLE IF NOT EXISTS avatars (
  kind     TEXT NOT NULL,
  owner_id TEXT NOT NULL,
  mime     TEXT NOT NULL,
  data     BYTEA NOT NULL,
  PRIMARY KEY (kind, owner_id)
);
CREATE TABLE IF NOT EXISTS visibility_allow (
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  allowed_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  PRIMARY KEY (user_id, allowed_id)
);
CREATE TABLE IF NOT EXISTS statuses (
  id         TEXT PRIMARY KEY,
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  kind       TEXT NOT NULL,
  text       TEXT NOT NULL DEFAULT '',
  bg         TEXT NOT NULL DEFAULT '',
  caption    TEXT NOT NULL DEFAULT '',
  mime       TEXT,
  data       BYTEA,
  created_at DOUBLE PRECISION NOT NULL,
  expires_at DOUBLE PRECISION NOT NULL
);
CREATE INDEX IF NOT EXISTS statuses_user_idx ON statuses(user_id, created_at);
CREATE TABLE IF NOT EXISTS status_views (
  status_id TEXT NOT NULL REFERENCES statuses(id) ON DELETE CASCADE,
  viewer_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  viewed_at DOUBLE PRECISION NOT NULL,
  PRIMARY KEY (status_id, viewer_id)
);
CREATE TABLE IF NOT EXISTS login_challenges (
  id         TEXT PRIMARY KEY,
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  email_hash TEXT NOT NULL,
  phone_hash TEXT,
  expires_at DOUBLE PRECISION NOT NULL,
  attempts   INT NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS communities (
  id          TEXT PRIMARY KEY,
  name        TEXT NOT NULL,
  description TEXT NOT NULL DEFAULT '',
  created_by  TEXT NOT NULL,
  announce_chat TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  created_at  DOUBLE PRECISION NOT NULL
);
CREATE TABLE IF NOT EXISTS community_groups (
  community_id TEXT NOT NULL REFERENCES communities(id) ON DELETE CASCADE,
  chat_id      TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  PRIMARY KEY (community_id, chat_id)
);
CREATE TABLE IF NOT EXISTS community_requests (
  community_id TEXT NOT NULL REFERENCES communities(id) ON DELETE CASCADE,
  chat_id      TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  user_id      TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at   DOUBLE PRECISION NOT NULL,
  PRIMARY KEY (community_id, chat_id, user_id)
);
ALTER TABLE chats ADD COLUMN IF NOT EXISTS ttl INT NOT NULL DEFAULT 0;
ALTER TABLE messages ADD COLUMN IF NOT EXISTS expires_at DOUBLE PRECISION;
CREATE INDEX IF NOT EXISTS messages_exp_idx ON messages(expires_at);
CREATE TABLE IF NOT EXISTS poll_votes (
  message_id INT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
  user_id    TEXT NOT NULL,
  option_idx INT NOT NULL,
  PRIMARY KEY (message_id, user_id, option_idx)
);
CREATE TABLE IF NOT EXISTS channels (
  id          TEXT PRIMARY KEY,
  owner_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name        TEXT NOT NULL,
  description TEXT NOT NULL DEFAULT '',
  created_at  DOUBLE PRECISION NOT NULL
);
CREATE TABLE IF NOT EXISTS channel_follows (
  channel_id TEXT NOT NULL REFERENCES channels(id) ON DELETE CASCADE,
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at DOUBLE PRECISION NOT NULL,
  PRIMARY KEY (channel_id, user_id)
);
CREATE TABLE IF NOT EXISTS channel_posts (
  id         SERIAL PRIMARY KEY,
  channel_id TEXT NOT NULL REFERENCES channels(id) ON DELETE CASCADE,
  text       TEXT NOT NULL,
  created_at DOUBLE PRECISION NOT NULL
);
CREATE INDEX IF NOT EXISTS channel_posts_idx ON channel_posts(channel_id, id);
`;

let impl = null;

async function init() {
  if (impl) return impl;
  if (process.env.DATABASE_URL) {
    const { Pool } = require('pg');
    const url = process.env.DATABASE_URL;
    const local = /@(localhost|127\.0\.0\.1)[:/]/.test(url);
    const ssl = process.env.PGSSL === 'disable' || local ? false : { rejectUnauthorized: false };
    const pool = new Pool({ connectionString: url, ssl, max: 10 });
    await pool.query(SCHEMA);
    impl = {
      kind: 'postgres',
      query: (t, p) => pool.query(t, p),
      tx: async (fn) => {
        const c = await pool.connect();
        try {
          await c.query('BEGIN');
          const r = await fn((t, p) => c.query(t, p));
          await c.query('COMMIT');
          return r;
        } catch (e) {
          try { await c.query('ROLLBACK'); } catch (_) { /* yoksay */ }
          throw e;
        } finally {
          c.release();
        }
      },
      close: () => pool.end(),
    };
  } else {
    let PGlite;
    try {
      ({ PGlite } = require('@electric-sql/pglite'));
    } catch (e) {
      throw new Error('DATABASE_URL tanımlı değil ve yerel PGlite yüklü değil (npm install yap).');
    }
    const pg = new PGlite(process.env.PGLITE_DIR || undefined);
    await pg.waitReady;
    await pg.exec(SCHEMA);
    impl = {
      kind: 'pglite',
      query: (t, p) => pg.query(t, p),
      tx: (fn) => pg.transaction((tx) => fn((t, p) => tx.query(t, p))),
      close: () => pg.close(),
    };
  }
  return impl;
}

module.exports = {
  init,
  query: (t, p) => impl.query(t, p),
  tx: (fn) => impl.tx(fn),
  close: async () => { if (impl) { await impl.close(); impl = null; } },
  get kind() { return impl && impl.kind; },
};
