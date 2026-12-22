'use strict';
// Kanallar: tek yönlü yayın (yalnızca sahibi paylaşır, takipçiler okur). Uçtan uca şifreli DEĞİLDİR (sunucuda düz metin).
const crypto = require('crypto');
const db = require('./db');

function mount({ app, requireAuth, ah, rateLimit, cleanText, pushTo, now, sockets }) {
  const view = (r, uid) => ({
    id: r.id, name: r.name, description: r.description, ownerId: r.owner_id, ownerName: r.owner_name,
    followers: Number(r.followers) || 0, following: !!r.following, owner: r.owner_id === uid,
    lastPost: r.last_text || null, lastAt: r.last_at ? Number(r.last_at) : null, createdAt: Number(r.created_at),
  });
  const BASE = `SELECT c.*, u.name AS owner_name,
      (SELECT COUNT(*) FROM channel_follows f WHERE f.channel_id=c.id) AS followers,
      EXISTS(SELECT 1 FROM channel_follows f WHERE f.channel_id=c.id AND f.user_id=$1) AS following,
      (SELECT text FROM channel_posts p WHERE p.channel_id=c.id ORDER BY id DESC LIMIT 1) AS last_text,
      (SELECT created_at FROM channel_posts p WHERE p.channel_id=c.id ORDER BY id DESC LIMIT 1) AS last_at
    FROM channels c JOIN users u ON u.id=c.owner_id`;
  const one = async (id, uid) => (await db.query(`${BASE} WHERE c.id=$2`, [uid, id])).rows[0];
  const followerIds = async (id) => (await db.query('SELECT user_id FROM channel_follows WHERE channel_id=$1', [id])).rows.map((x) => x.user_id);

  app.post('/api/channels', requireAuth, rateLimit('mkchan', 10, 60 * 60 * 1000), ah(async (req, res) => {
    const name = cleanText((req.body || {}).name, 60);
    const description = cleanText((req.body || {}).description, 300);
    if (!name) return res.status(400).json({ error: 'invalid_value' });
    const id = crypto.randomUUID();
    await db.query('INSERT INTO channels(id,owner_id,name,description,created_at) VALUES ($1,$2,$3,$4,$5)', [id, req.uid, name, description, now()]);
    await db.query('INSERT INTO channel_follows(channel_id,user_id,created_at) VALUES ($1,$2,$3)', [id, req.uid, now()]);
    res.status(201).json({ channel: view(await one(id, req.uid), req.uid) });
  }));

  // Takip ettiklerim ve sahibi olduklarım
  app.get('/api/channels', requireAuth, ah(async (req, res) => {
    const rows = (await db.query(
      `${BASE} WHERE c.owner_id=$1 OR EXISTS(SELECT 1 FROM channel_follows f WHERE f.channel_id=c.id AND f.user_id=$1)
       ORDER BY COALESCE((SELECT MAX(created_at) FROM channel_posts p WHERE p.channel_id=c.id), c.created_at) DESC`, [req.uid])).rows;
    res.json({ channels: rows.map((r) => view(r, req.uid)) });
  }));

  // Keşfet: takip etmediğim kanallar (ada göre arama)
  app.get('/api/channels/discover', requireAuth, rateLimit('chdisc', 60, 10 * 60 * 1000), ah(async (req, res) => {
    const q = cleanText(req.query.q, 60).replace(/[%_]/g, '');
    const rows = (await db.query(
      `${BASE} WHERE NOT EXISTS(SELECT 1 FROM channel_follows f WHERE f.channel_id=c.id AND f.user_id=$1)
         AND ($2 = '' OR LOWER(c.name) LIKE '%' || LOWER($2) || '%')
       ORDER BY followers DESC, c.created_at DESC LIMIT 30`, [req.uid, q])).rows;
    res.json({ channels: rows.map((r) => view(r, req.uid)) });
  }));

  app.post('/api/channels/:id/follow', requireAuth, ah(async (req, res) => {
    const c = await one(req.params.id, req.uid);
    if (!c) return res.status(404).json({ error: 'not_found' });
    await db.query('INSERT INTO channel_follows(channel_id,user_id,created_at) VALUES ($1,$2,$3) ON CONFLICT DO NOTHING', [c.id, req.uid, now()]);
    res.json({ channel: view(await one(c.id, req.uid), req.uid) });
  }));

  app.delete('/api/channels/:id/follow', requireAuth, ah(async (req, res) => {
    const c = await one(req.params.id, req.uid);
    if (!c) return res.status(404).json({ error: 'not_found' });
    if (c.owner_id === req.uid) return res.status(400).json({ error: 'owner_cannot_leave' });
    await db.query('DELETE FROM channel_follows WHERE channel_id=$1 AND user_id=$2', [c.id, req.uid]);
    res.json({ ok: true });
  }));

  app.delete('/api/channels/:id', requireAuth, ah(async (req, res) => {
    const c = await one(req.params.id, req.uid);
    if (!c) return res.status(404).json({ error: 'not_found' });
    if (c.owner_id !== req.uid) return res.status(403).json({ error: 'forbidden' });
    const ids = await followerIds(c.id);
    await db.query('DELETE FROM channels WHERE id=$1', [c.id]);
    pushTo(ids, { type: 'channel_deleted', channelId: c.id });
    res.json({ ok: true });
  }));

  // Gönderiler: yalnızca takipçiler (ve sahibi) okur
  app.get('/api/channels/:id/posts', requireAuth, ah(async (req, res) => {
    const c = await one(req.params.id, req.uid);
    if (!c) return res.status(404).json({ error: 'not_found' });
    const before = parseInt(req.query.before, 10);
    const rows = (await db.query(
      `SELECT * FROM (SELECT * FROM channel_posts WHERE channel_id=$1 ${before > 0 ? 'AND id < $3' : ''} ORDER BY id DESC LIMIT $2) t ORDER BY id ASC`,
      before > 0 ? [c.id, 50, before] : [c.id, 50])).rows;
    res.json({ posts: rows.map((r) => ({ id: r.id, text: r.text, createdAt: Number(r.created_at) })), hasMore: rows.length === 50 });
  }));

  app.post('/api/channels/:id/posts', requireAuth, rateLimit('chpost', 60, 10 * 60 * 1000), ah(async (req, res) => {
    const c = await one(req.params.id, req.uid);
    if (!c) return res.status(404).json({ error: 'not_found' });
    if (c.owner_id !== req.uid) return res.status(403).json({ error: 'forbidden' });
    const text = cleanText((req.body || {}).text, 2000);
    if (!text) return res.status(400).json({ error: 'invalid_value' });
    const r = (await db.query('INSERT INTO channel_posts(channel_id,text,created_at) VALUES ($1,$2,$3) RETURNING id, text, created_at', [c.id, text, now()])).rows[0];
    const post = { id: r.id, text: r.text, createdAt: Number(r.created_at) };
    pushTo(await followerIds(c.id), { type: 'channel_post', channelId: c.id, channelName: c.name, post });
    res.status(201).json({ post });
  }));

  app.delete('/api/channels/:id/posts/:pid', requireAuth, ah(async (req, res) => {
    const c = await one(req.params.id, req.uid);
    if (!c) return res.status(404).json({ error: 'not_found' });
    if (c.owner_id !== req.uid) return res.status(403).json({ error: 'forbidden' });
    const pid = parseInt(req.params.pid, 10);
    await db.query('DELETE FROM channel_posts WHERE id=$1 AND channel_id=$2', [pid, c.id]);
    pushTo(await followerIds(c.id), { type: 'channel_post_deleted', channelId: c.id, postId: pid });
    res.json({ ok: true });
  }));
}
module.exports = { mount };
