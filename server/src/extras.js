'use strict';
// v2.1 eklentileri: profil/grup fotoğrafı, gizlilik, durumlar, topluluklar, 2/3 adımlı doğrulama.
// NOT: Durumlar ve profil/grup fotoğrafları uçtan uca şifreli DEĞİLDİR (sunucuda düz saklanır);
// erişim kuralları ve 24 saatlik silme ile korunur. Mesajlar ve sohbet dosyaları şifreli kalır.

const crypto = require('crypto');
const express = require('express');
const db = require('./db');
const sms = require('./sms');
const { sendCode } = require('./mail');

const STATUS_TTL_MS = 24 * 60 * 60 * 1000;
const MAX_AVATAR = 400 * 1024;
const MAX_STATUS_PHOTO = 3 * 1024 * 1024;
const VIS = new Set(['everyone', 'contacts', 'selected']);

function imageMime(b) {
  if (!Buffer.isBuffer(b) || b.length < 12) return null;
  if (b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff) return 'image/jpeg';
  if (b[0] === 0x89 && b[1] === 0x50 && b[2] === 0x4e && b[3] === 0x47) return 'image/png';
  if (b.toString('ascii', 0, 4) === 'RIFF' && b.toString('ascii', 8, 12) === 'WEBP') return 'image/webp';
  return null;
}
const sha = (s) => crypto.createHash('sha512').update(s).digest('hex');

function mount(c) {
  const { app, requireAuth, ah, rateLimit, cleanText, pushTo, getMember, memberIds, now, isHex128, checkPassword, session, sockets, bannedIds, officialId } = c;
  const raw = (limit) => express.raw({ type: () => true, limit });

  // ---------- görünürlük ----------
  async function peerIds(uid) {
    const r = await db.query(
      'SELECT DISTINCT user_id FROM chat_members WHERE user_id<>$1 AND chat_id IN (SELECT chat_id FROM chat_members WHERE user_id=$1)', [uid]);
    return new Set(r.rows.map((x) => x.user_id));
  }
  async function allowedBy(viewerId) {
    const r = await db.query('SELECT user_id FROM visibility_allow WHERE allowed_id=$1', [viewerId]);
    return new Set(r.rows.map((x) => x.user_id));
  }
  // owner: {id, visibility}; shares: ortak sohbet var mı; allowSet: viewer'ı listesine alan kullanıcılar
  const canView = (viewerId, owner, shares, allowSet) =>
    owner.id === viewerId || owner.visibility === 'everyone' ||
    (owner.visibility === 'contacts' && shares) ||
    (owner.visibility === 'selected' && allowSet.has(owner.id));
  async function canViewUser(viewerId, ownerId) {
    const o = (await db.query('SELECT id, visibility FROM users WHERE id=$1', [ownerId])).rows[0];
    if (!o) return false;
    if (o.id === viewerId) return true;
    const peers = await peerIds(viewerId);
    return canView(viewerId, o, peers.has(ownerId), await allowedBy(viewerId));
  }
  c.canView = canView; c.peerIds = peerIds; c.allowedBy = allowedBy;

  // ---------- profil fotoğrafı ----------
  app.put('/api/me/avatar', requireAuth, rateLimit('avatar', 30, 10 * 60 * 1000), raw(MAX_AVATAR), ah(async (req, res) => {
    const mime = imageMime(req.body);
    if (!mime) return res.status(400).json({ error: 'invalid_image' });
    const v = now();
    await db.query(
      `INSERT INTO avatars(kind,owner_id,mime,data) VALUES ('user',$1,$2,$3)
       ON CONFLICT (kind,owner_id) DO UPDATE SET mime=$2, data=$3`, [req.uid, mime, req.body]);
    await db.query('UPDATE users SET avatar_v=$2 WHERE id=$1', [req.uid, v]);
    pushTo([...(await peerIds(req.uid))], { type: 'profile_updated', userId: req.uid });
    res.json({ avatarV: v });
  }));
  app.delete('/api/me/avatar', requireAuth, ah(async (req, res) => {
    await db.query(`DELETE FROM avatars WHERE kind='user' AND owner_id=$1`, [req.uid]);
    await db.query('UPDATE users SET avatar_v=0 WHERE id=$1', [req.uid]);
    pushTo([...(await peerIds(req.uid))], { type: 'profile_updated', userId: req.uid });
    res.json({ ok: true });
  }));
  app.get('/api/avatars/user/:id', requireAuth, ah(async (req, res) => {
    if (!(await canViewUser(req.uid, req.params.id))) return res.status(404).json({ error: 'not_found' });
    const a = (await db.query(`SELECT mime,data FROM avatars WHERE kind='user' AND owner_id=$1`, [req.params.id])).rows[0];
    if (!a) return res.status(404).json({ error: 'not_found' });
    res.setHeader('Content-Type', a.mime);
    res.setHeader('Cache-Control', 'private, max-age=86400');
    res.send(Buffer.from(a.data));
  }));

  // ---------- grup fotoğrafı ----------
  app.put('/api/chats/:id/avatar', requireAuth, rateLimit('gavatar', 30, 10 * 60 * 1000), raw(MAX_AVATAR), ah(async (req, res) => {
    const mem = await getMember(req.params.id, req.uid);
    const ch = (await db.query('SELECT type FROM chats WHERE id=$1', [req.params.id])).rows[0];
    if (!mem || !ch || ch.type !== 'group' || mem.role !== 'admin') return res.status(403).json({ error: 'forbidden' });
    const mime = imageMime(req.body);
    if (!mime) return res.status(400).json({ error: 'invalid_image' });
    const v = now();
    await db.query(
      `INSERT INTO avatars(kind,owner_id,mime,data) VALUES ('chat',$1,$2,$3)
       ON CONFLICT (kind,owner_id) DO UPDATE SET mime=$2, data=$3`, [req.params.id, mime, req.body]);
    await db.query('UPDATE chats SET avatar_v=$2 WHERE id=$1', [req.params.id, v]);
    pushTo(await memberIds(req.params.id), { type: 'chat_updated', chatId: req.params.id });
    res.json({ avatarV: v });
  }));
  app.delete('/api/chats/:id/avatar', requireAuth, ah(async (req, res) => {
    const mem = await getMember(req.params.id, req.uid);
    if (!mem || mem.role !== 'admin') return res.status(403).json({ error: 'forbidden' });
    await db.query(`DELETE FROM avatars WHERE kind='chat' AND owner_id=$1`, [req.params.id]);
    await db.query('UPDATE chats SET avatar_v=0 WHERE id=$1', [req.params.id]);
    pushTo(await memberIds(req.params.id), { type: 'chat_updated', chatId: req.params.id });
    res.json({ ok: true });
  }));
  app.get('/api/avatars/chat/:id', requireAuth, ah(async (req, res) => {
    // üyeler ve (varsa) topluluk üyeleri görebilir
    let ok = !!(await getMember(req.params.id, req.uid));
    if (!ok) {
      ok = (await db.query(
        `SELECT 1 FROM community_groups g JOIN chat_members m ON m.chat_id=(SELECT announce_chat FROM communities WHERE id=g.community_id)
          WHERE g.chat_id=$1 AND m.user_id=$2 LIMIT 1`, [req.params.id, req.uid])).rows.length > 0;
    }
    if (!ok) return res.status(404).json({ error: 'not_found' });
    const a = (await db.query(`SELECT mime,data FROM avatars WHERE kind='chat' AND owner_id=$1`, [req.params.id])).rows[0];
    if (!a) return res.status(404).json({ error: 'not_found' });
    res.setHeader('Content-Type', a.mime);
    res.setHeader('Cache-Control', 'private, max-age=86400');
    res.send(Buffer.from(a.data));
  }));

  // ---------- gizlilik ----------
  app.get('/api/me/privacy', requireAuth, ah(async (req, res) => {
    const u = (await db.query('SELECT visibility FROM users WHERE id=$1', [req.uid])).rows[0];
    const allow = (await db.query(
      'SELECT v.allowed_id AS id, u.name FROM visibility_allow v JOIN users u ON u.id=v.allowed_id WHERE v.user_id=$1', [req.uid])).rows;
    res.json({ visibility: u.visibility, allow });
  }));
  app.put('/api/me/privacy', requireAuth, ah(async (req, res) => {
    const b = req.body || {};
    if (!VIS.has(b.visibility)) return res.status(400).json({ error: 'invalid_visibility' });
    const allow = Array.isArray(b.allow) ? [...new Set(b.allow.filter((x) => typeof x === 'string'))].slice(0, 500) : [];
    await db.tx(async (q) => {
      await q('UPDATE users SET visibility=$2 WHERE id=$1', [req.uid, b.visibility]);
      await q('DELETE FROM visibility_allow WHERE user_id=$1', [req.uid]);
      for (const id of allow) {
        if (id === req.uid) continue;
        await q('INSERT INTO visibility_allow(user_id, allowed_id) SELECT $1, id FROM users WHERE id=$2 ON CONFLICT DO NOTHING', [req.uid, id]);
      }
    });
    pushTo([...(await peerIds(req.uid))], { type: 'profile_updated', userId: req.uid });
    res.json({ ok: true });
  }));

  // ---------- durumlar ----------
  async function purgeStatuses() { await db.query('DELETE FROM statuses WHERE expires_at < $1', [now()]); }
  setInterval(() => { purgeStatuses().catch(() => {}); }, 10 * 60 * 1000).unref();

  const statusOut = (s) => ({
    id: s.id, userId: s.user_id, kind: s.kind, text: s.text, bg: s.bg, caption: s.caption,
    createdAt: s.created_at, expiresAt: s.expires_at,
  });

  async function canSeeStatus(viewerId, s) {
    if (s.user_id === viewerId) return true;
    if (!(await peerIds(viewerId)).has(s.user_id)) return false; // yalnız ortak sohbeti olanlar
    return canViewUser(viewerId, s.user_id);
  }
  async function notifyStatus(uid) {
    pushTo([...(await peerIds(uid))], { type: 'status_updated', userId: uid });
  }

  app.post('/api/statuses', requireAuth, rateLimit('status', 60, 60 * 60 * 1000), ah(async (req, res) => {
    const b = req.body || {};
    const text = cleanText(b.text, 700);
    if (!text) return res.status(400).json({ error: 'invalid_text' });
    const bg = /^#[0-9a-fA-F]{6}$/.test(b.bg || '') ? b.bg : '#18B764';
    const id = crypto.randomUUID();
    const t = now();
    await db.query(`INSERT INTO statuses(id,user_id,kind,text,bg,created_at,expires_at) VALUES ($1,$2,'text',$3,$4,$5,$6)`,
      [id, req.uid, text, bg, t, t + STATUS_TTL_MS]);
    await notifyStatus(req.uid);
    res.status(201).json({ id });
  }));
  app.post('/api/statuses/photo', requireAuth, rateLimit('status', 60, 60 * 60 * 1000), raw(MAX_STATUS_PHOTO), ah(async (req, res) => {
    const mime = imageMime(req.body);
    if (!mime) return res.status(400).json({ error: 'invalid_image' });
    let caption = '';
    try { caption = cleanText(decodeURIComponent(String(req.headers['x-caption'] || '')), 300); } catch (_) { /* boş */ }
    const id = crypto.randomUUID();
    const t = now();
    await db.query(`INSERT INTO statuses(id,user_id,kind,caption,mime,data,created_at,expires_at) VALUES ($1,$2,'image',$3,$4,$5,$6,$7)`,
      [id, req.uid, caption, mime, req.body, t, t + STATUS_TTL_MS]);
    await notifyStatus(req.uid);
    res.status(201).json({ id });
  }));
  app.get('/api/statuses', requireAuth, ah(async (req, res) => {
    await purgeStatuses();
    const peers = await peerIds(req.uid);
    const allow = await allowedBy(req.uid);
    const ids = [req.uid, ...peers];
    const rows = (await db.query(
      `SELECT s.id,s.user_id,s.kind,s.text,s.bg,s.caption,s.created_at,s.expires_at,u.name,u.visibility,
              EXISTS(SELECT 1 FROM status_views v WHERE v.status_id=s.id AND v.viewer_id=$1) AS viewed,
              (SELECT COUNT(*)::int FROM status_views v WHERE v.status_id=s.id) AS views
         FROM statuses s JOIN users u ON u.id=s.user_id WHERE s.user_id = ANY($2) AND s.expires_at > $3
        ORDER BY s.created_at`, [req.uid, ids, now()])).rows;
    const groups = new Map();
    for (const r of rows) {
      if (!canView(req.uid, { id: r.user_id, visibility: r.visibility }, peers.has(r.user_id), allow)) continue;
      let g = groups.get(r.user_id);
      if (!g) { g = { userId: r.user_id, name: r.name, items: [] }; groups.set(r.user_id, g); }
      g.items.push({ ...statusOut(r), viewed: r.user_id === req.uid ? true : r.viewed, views: r.user_id === req.uid ? r.views : undefined });
    }
    const list = [...groups.values()];
    const mine = list.find((g) => g.userId === req.uid) || null;
    const others = list.filter((g) => g.userId !== req.uid);
    // görülmemişler önce, sonra en yenisi önce
    others.sort((a, b) => {
      const ua = a.items.some((x) => !x.viewed) ? 1 : 0; const ub = b.items.some((x) => !x.viewed) ? 1 : 0;
      if (ua !== ub) return ub - ua;
      return b.items[b.items.length - 1].createdAt - a.items[a.items.length - 1].createdAt;
    });
    res.json({ mine, others });
  }));
  app.get('/api/statuses/:id/media', requireAuth, ah(async (req, res) => {
    const s = (await db.query('SELECT user_id,mime,data,expires_at FROM statuses WHERE id=$1', [req.params.id])).rows[0];
    if (!s || s.expires_at < now() || !s.data || !(await canSeeStatus(req.uid, s))) return res.status(404).json({ error: 'not_found' });
    res.setHeader('Content-Type', s.mime);
    res.setHeader('Cache-Control', 'private, max-age=3600');
    res.send(Buffer.from(s.data));
  }));
  app.post('/api/statuses/:id/view', requireAuth, ah(async (req, res) => {
    const s = (await db.query('SELECT user_id,expires_at FROM statuses WHERE id=$1', [req.params.id])).rows[0];
    if (!s || s.expires_at < now() || !(await canSeeStatus(req.uid, s))) return res.status(404).json({ error: 'not_found' });
    if (s.user_id !== req.uid) {
      await db.query('INSERT INTO status_views(status_id,viewer_id,viewed_at) VALUES ($1,$2,$3) ON CONFLICT DO NOTHING', [req.params.id, req.uid, now()]);
    }
    res.json({ ok: true });
  }));
  app.get('/api/statuses/:id/views', requireAuth, ah(async (req, res) => {
    const s = (await db.query('SELECT user_id FROM statuses WHERE id=$1', [req.params.id])).rows[0];
    if (!s || s.user_id !== req.uid) return res.status(404).json({ error: 'not_found' });
    const v = (await db.query(
      'SELECT u.id, u.name, v.viewed_at FROM status_views v JOIN users u ON u.id=v.viewer_id WHERE v.status_id=$1 ORDER BY v.viewed_at DESC', [req.params.id])).rows;
    res.json({ views: v.map((x) => ({ id: x.id, name: x.name, at: x.viewed_at })) });
  }));
  app.delete('/api/statuses/:id', requireAuth, ah(async (req, res) => {
    await db.query('DELETE FROM statuses WHERE id=$1 AND user_id=$2', [req.params.id, req.uid]);
    await notifyStatus(req.uid);
    res.json({ ok: true });
  }));

  // ---------- 2/3 adımlı doğrulama ----------
  app.put('/api/me/security', requireAuth, rateLimit('security', 20, 15 * 60 * 1000), ah(async (req, res) => {
    const b = req.body || {};
    const u = (await db.query('SELECT * FROM users WHERE id=$1', [req.uid])).rows[0];
    if (!u || !isHex128(b.password) || !(await checkPassword(b.password, u.pass_salt, u.pass_hash))) {
      return res.status(401).json({ error: 'wrong_credentials' });
    }
    await db.query('UPDATE users SET two_factor=$2 WHERE id=$1', [req.uid, !!b.twoFactor]);
    res.json({ twoFactor: !!b.twoFactor, smsAvailable: sms.configured(), hasPhone: !!u.phone });
  }));

  // Girişte parola doğrulandıktan sonra çağrılır; kodları yollar, sınama kimliğini döner.
  c.startChallenge = async (u) => {
    const id = crypto.randomUUID();
    const emailCode = String(crypto.randomInt(0, 1000000)).padStart(6, '0');
    let phoneCode = null;
    let phoneSkipped = false;
    if (u.phone) {
      if (sms.configured()) phoneCode = String(crypto.randomInt(0, 1000000)).padStart(6, '0');
      else phoneSkipped = true;
    }
    await db.query('DELETE FROM login_challenges WHERE user_id=$1', [u.id]);
    await db.query('INSERT INTO login_challenges(id,user_id,email_hash,phone_hash,expires_at) VALUES ($1,$2,$3,$4,$5)',
      [id, u.id, sha(`${id}|e|${emailCode}`), phoneCode ? sha(`${id}|p|${phoneCode}`) : null, now() + 10 * 60 * 1000]);
    await sendCode(u.email, emailCode);
    if (phoneCode) {
      try { await sms.sendSms(u.phone, `Vatsabun giris kodun: ${phoneCode}`); } catch (e) {
        console.error('[sms]', e.message);
        // SMS gönderilemediyse bu adım atlanır (kullanıcı kilitli kalmasın)
        await db.query('UPDATE login_challenges SET phone_hash=NULL WHERE id=$1', [id]);
        phoneCode = null; phoneSkipped = true;
      }
    }
    return { twoFactor: true, challengeId: id, needsPhone: !!phoneCode, phoneSkipped };
  };

  app.post('/api/auth/login/2fa', rateLimit('login2fa', 30, 15 * 60 * 1000), ah(async (req, res) => {
    const b = req.body || {};
    const ch = typeof b.challengeId === 'string' ? (await db.query('SELECT * FROM login_challenges WHERE id=$1', [b.challengeId])).rows[0] : null;
    if (!ch) return res.status(400).json({ error: 'invalid_code' });
    if (ch.expires_at < now()) return res.status(400).json({ error: 'code_expired' });
    if (ch.attempts >= 5) return res.status(429).json({ error: 'too_many_attempts' });
    const eq = (a, bHex) => { const x = Buffer.from(a, 'hex'); const y = Buffer.from(bHex, 'hex'); return x.length === y.length && crypto.timingSafeEqual(x, y); };
    const emailOk = eq(sha(`${ch.id}|e|${cleanText(b.emailCode, 12)}`), ch.email_hash);
    const phoneOk = !ch.phone_hash || eq(sha(`${ch.id}|p|${cleanText(b.phoneCode, 12)}`), ch.phone_hash);
    if (!emailOk || !phoneOk) {
      await db.query('UPDATE login_challenges SET attempts=attempts+1 WHERE id=$1', [ch.id]);
      return res.status(400).json({ error: 'invalid_code' });
    }
    await db.query('DELETE FROM login_challenges WHERE id=$1', [ch.id]);
    const u = (await db.query('SELECT * FROM users WHERE id=$1', [ch.user_id])).rows[0];
    res.json(await session(u));
  }));

  // ---------- resmi hesap: ban ve toplu duyuru ----------
  // Not: mesajlar uçtan uca şifreli olduğundan duyuru, sunucu üzerinden herkese giden sistem duyurusudur (şifreli sohbet değildir).
  const requireOfficial = ah(async (req, res, next) => {
    if (!(await officialId(req.uid))) return res.status(403).json({ error: 'forbidden' });
    next();
  });
  app.post('/api/admin/ban', requireAuth, requireOfficial, ah(async (req, res) => {
    const b = req.body || {};
    if (typeof b.userId !== 'string' || b.userId === req.uid) return res.status(400).json({ error: 'invalid_value' });
    const u = (await db.query('SELECT id FROM users WHERE id=$1', [b.userId])).rows[0];
    if (!u) return res.status(404).json({ error: 'not_found' });
    if (await officialId(b.userId)) return res.status(403).json({ error: 'protected' });
    const ban = b.banned !== false;
    await db.query('UPDATE users SET banned=$2 WHERE id=$1', [b.userId, ban]);
    if (ban) {
      bannedIds.add(b.userId);
      const set = sockets.get(b.userId);
      if (set) for (const w of [...set]) { try { w.send('{"type":"banned"}'); w.close(4004, 'banned'); } catch (_) { /* yoksay */ } }
    } else bannedIds.delete(b.userId);
    res.json({ ok: true, banned: ban });
  }));
  app.get('/api/admin/banned', requireAuth, requireOfficial, ah(async (req, res) => {
    const r = (await db.query('SELECT id, name, email FROM users WHERE banned ORDER BY name')).rows;
    res.json({ users: r });
  }));
  app.post('/api/admin/broadcast', requireAuth, requireOfficial, rateLimit('broadcast', 20, 60 * 60 * 1000), ah(async (req, res) => {
    const text = cleanText((req.body || {}).text, 1000);
    if (!text) return res.status(400).json({ error: 'invalid_text' });
    const id = crypto.randomUUID();
    const t = now();
    await db.query('INSERT INTO broadcasts(id,sender_id,text,created_at) VALUES ($1,$2,$3,$4)', [id, req.uid, text, t]);
    pushTo([...sockets.keys()], { type: 'broadcast', id, text, createdAt: t });
    const n = (await db.query('SELECT COUNT(*)::int AS n FROM users WHERE verified AND NOT banned')).rows[0].n;
    res.status(201).json({ id, recipients: n });
  }));
  app.get('/api/broadcasts', requireAuth, ah(async (req, res) => {
    const r = (await db.query('SELECT id, text, created_at FROM broadcasts ORDER BY created_at DESC LIMIT 30')).rows;
    res.json({ broadcasts: r.map((x) => ({ id: x.id, text: x.text, createdAt: x.created_at })) });
  }));

  // ---------- topluluklar ----------
  async function commRole(cid, uid) {
    const cm = (await db.query('SELECT announce_chat FROM communities WHERE id=$1', [cid])).rows[0];
    if (!cm) return null;
    const m = await getMember(cm.announce_chat, uid);
    return m ? m.role : null; // 'admin' | 'member' | null
  }
  async function commOut(cm, uid) {
    const groups = (await db.query(
      `SELECT g.chat_id, ch.name, ch.avatar_v, EXISTS(SELECT 1 FROM chat_members m WHERE m.chat_id=g.chat_id AND m.user_id=$2) AS joined,
              EXISTS(SELECT 1 FROM community_requests r WHERE r.community_id=g.community_id AND r.chat_id=g.chat_id AND r.user_id=$2) AS requested,
              (SELECT COUNT(*)::int FROM chat_members m WHERE m.chat_id=g.chat_id) AS members
         FROM community_groups g JOIN chats ch ON ch.id=g.chat_id WHERE g.community_id=$1 ORDER BY ch.name`, [cm.id, uid])).rows;
    const role = await commRole(cm.id, uid);
    const n = (await db.query('SELECT COUNT(*)::int AS n FROM chat_members WHERE chat_id=$1', [cm.announce_chat])).rows[0].n;
    return {
      id: cm.id, name: cm.name, description: cm.description, announceChatId: cm.announce_chat, createdBy: cm.created_by,
      role, members: n,
      groups: groups.map((g) => ({ chatId: g.chat_id, name: g.name, avatarV: g.avatar_v, joined: g.joined, requested: g.requested, members: g.members })),
    };
  }

  // İstemci önce "Duyurular" grubunu (uçtan uca şifreli) kurar, sonra topluluğu ona bağlar.
  app.post('/api/communities', requireAuth, rateLimit('mkcomm', 20, 60 * 60 * 1000), ah(async (req, res) => {
    const b = req.body || {};
    const name = cleanText(b.name, 60);
    if (!name) return res.status(400).json({ error: 'invalid_name' });
    const mem = typeof b.announceChatId === 'string' ? await getMember(b.announceChatId, req.uid) : null;
    const ch = mem ? (await db.query('SELECT type FROM chats WHERE id=$1', [b.announceChatId])).rows[0] : null;
    if (!mem || mem.role !== 'admin' || !ch || ch.type !== 'group') return res.status(400).json({ error: 'invalid_chat' });
    const taken = (await db.query('SELECT 1 FROM communities WHERE announce_chat=$1', [b.announceChatId])).rows.length;
    if (taken) return res.status(409).json({ error: 'already_community' });
    const id = crypto.randomUUID();
    await db.query('INSERT INTO communities(id,name,description,created_by,announce_chat,created_at) VALUES ($1,$2,$3,$4,$5,$6)',
      [id, name, cleanText(b.description, 300), req.uid, b.announceChatId, now()]);
    pushTo(await memberIds(b.announceChatId), { type: 'community_updated', communityId: id });
    res.status(201).json({ id });
  }));
  app.get('/api/communities', requireAuth, ah(async (req, res) => {
    const rows = (await db.query(
      `SELECT DISTINCT cm.* FROM communities cm
        WHERE EXISTS (SELECT 1 FROM chat_members m WHERE m.chat_id=cm.announce_chat AND m.user_id=$1)`, [req.uid])).rows;
    const out = [];
    for (const cm of rows) out.push(await commOut(cm, req.uid));
    out.sort((a, b) => a.name.localeCompare(b.name));
    res.json({ communities: out });
  }));
  app.put('/api/communities/:id', requireAuth, ah(async (req, res) => {
    if ((await commRole(req.params.id, req.uid)) !== 'admin') return res.status(403).json({ error: 'forbidden' });
    const b = req.body || {};
    const cur = (await db.query('SELECT * FROM communities WHERE id=$1', [req.params.id])).rows[0];
    const name = b.name !== undefined ? cleanText(b.name, 60) : cur.name;
    if (!name) return res.status(400).json({ error: 'invalid_name' });
    const description = b.description !== undefined ? cleanText(b.description, 300) : cur.description;
    await db.query('UPDATE communities SET name=$2, description=$3 WHERE id=$1', [req.params.id, name, description]);
    pushTo(await memberIds(cur.announce_chat), { type: 'community_updated', communityId: req.params.id });
    res.json({ ok: true });
  }));
  app.delete('/api/communities/:id', requireAuth, ah(async (req, res) => {
    const cur = (await db.query('SELECT * FROM communities WHERE id=$1', [req.params.id])).rows[0];
    if (!cur || (await commRole(req.params.id, req.uid)) !== 'admin') return res.status(403).json({ error: 'forbidden' });
    const ids = await memberIds(cur.announce_chat);
    await db.query('DELETE FROM communities WHERE id=$1', [req.params.id]); // gruplar silinmez, yalnız bağ kalkar
    pushTo(ids, { type: 'community_updated', communityId: req.params.id });
    res.json({ ok: true });
  }));
  app.post('/api/communities/:id/groups', requireAuth, ah(async (req, res) => {
    if ((await commRole(req.params.id, req.uid)) !== 'admin') return res.status(403).json({ error: 'forbidden' });
    const chatId = (req.body || {}).chatId;
    const mem = typeof chatId === 'string' ? await getMember(chatId, req.uid) : null;
    const ch = mem ? (await db.query('SELECT type FROM chats WHERE id=$1', [chatId])).rows[0] : null;
    if (!mem || mem.role !== 'admin' || !ch || ch.type !== 'group') return res.status(400).json({ error: 'invalid_chat' });
    const cur = (await db.query('SELECT announce_chat FROM communities WHERE id=$1', [req.params.id])).rows[0];
    if (chatId === cur.announce_chat) return res.status(400).json({ error: 'invalid_chat' });
    await db.query('INSERT INTO community_groups(community_id,chat_id) VALUES ($1,$2) ON CONFLICT DO NOTHING', [req.params.id, chatId]);
    pushTo(await memberIds(cur.announce_chat), { type: 'community_updated', communityId: req.params.id });
    res.json({ ok: true });
  }));
  app.delete('/api/communities/:id/groups/:chatId', requireAuth, ah(async (req, res) => {
    if ((await commRole(req.params.id, req.uid)) !== 'admin') return res.status(403).json({ error: 'forbidden' });
    const cur = (await db.query('SELECT announce_chat FROM communities WHERE id=$1', [req.params.id])).rows[0];
    await db.query('DELETE FROM community_groups WHERE community_id=$1 AND chat_id=$2', [req.params.id, req.params.chatId]);
    await db.query('DELETE FROM community_requests WHERE community_id=$1 AND chat_id=$2', [req.params.id, req.params.chatId]);
    pushTo(await memberIds(cur.announce_chat), { type: 'community_updated', communityId: req.params.id });
    res.json({ ok: true });
  }));
  // Katılma isteği: şifreli grup anahtarını yalnız grubun bir yöneticisi sarıp verebilir; bu yüzden yönetici onaylar.
  app.post('/api/communities/:id/groups/:chatId/request', requireAuth, rateLimit('commreq', 60, 60 * 60 * 1000), ah(async (req, res) => {
    if (!(await commRole(req.params.id, req.uid))) return res.status(403).json({ error: 'forbidden' });
    const link = (await db.query('SELECT 1 FROM community_groups WHERE community_id=$1 AND chat_id=$2', [req.params.id, req.params.chatId])).rows.length;
    if (!link) return res.status(404).json({ error: 'not_found' });
    if (await getMember(req.params.chatId, req.uid)) return res.json({ ok: true, joined: true });
    await db.query('INSERT INTO community_requests(community_id,chat_id,user_id,created_at) VALUES ($1,$2,$3,$4) ON CONFLICT DO NOTHING',
      [req.params.id, req.params.chatId, req.uid, now()]);
    const admins = (await db.query(`SELECT user_id FROM chat_members WHERE chat_id=$1 AND role='admin'`, [req.params.chatId])).rows.map((x) => x.user_id);
    pushTo(admins, { type: 'community_request', communityId: req.params.id, chatId: req.params.chatId });
    res.json({ ok: true });
  }));
  // Yöneticinin bekleyen istekleri (kullanıcı bilgisiyle; onay için açık anahtar gerekir)
  app.get('/api/communities/requests', requireAuth, ah(async (req, res) => {
    const rows = (await db.query(
      `SELECT r.community_id, r.chat_id, r.user_id, u.name, u.pub_key, ch.name AS chat_name
         FROM community_requests r
         JOIN chat_members m ON m.chat_id=r.chat_id AND m.user_id=$1 AND m.role='admin'
         JOIN users u ON u.id=r.user_id JOIN chats ch ON ch.id=r.chat_id
        WHERE NOT EXISTS (SELECT 1 FROM chat_members x WHERE x.chat_id=r.chat_id AND x.user_id=r.user_id)
        ORDER BY r.created_at`, [req.uid])).rows;
    res.json({ requests: rows.map((r) => ({ communityId: r.community_id, chatId: r.chat_id, chatName: r.chat_name, userId: r.user_id, name: r.name, publicKey: r.pub_key })) });
  }));
  app.delete('/api/communities/:id/groups/:chatId/request/:userId', requireAuth, ah(async (req, res) => {
    const mem = await getMember(req.params.chatId, req.uid);
    const own = req.params.userId === req.uid;
    if (!own && (!mem || mem.role !== 'admin')) return res.status(403).json({ error: 'forbidden' });
    await db.query('DELETE FROM community_requests WHERE community_id=$1 AND chat_id=$2 AND user_id=$3', [req.params.id, req.params.chatId, req.params.userId]);
    res.json({ ok: true });
  }));
  return c;
}

module.exports = { mount };
