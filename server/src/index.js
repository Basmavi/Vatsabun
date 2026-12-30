'use strict';
// VatsaBun sunucusu.
// Sunucu yalnızca ŞİFRELİ veri görür: mesajlar ve dosyalar istemcide AES-256-GCM ile şifrelenir,
// sohbet anahtarı her üyeye ECDH (P-384) + HKDF-SHA512 ile sarılarak verilir. Sunucu anahtarları çözemez.

const http = require('http');
const crypto = require('crypto');
const express = require('express');
const { WebSocketServer } = require('ws');
const db = require('./db');
const { sign, verify, hashPassword, checkPassword } = require('./auth');
const { sendCode } = require('./mail');
const sms = require('./sms');
const extras = {}; // extras.mount() ile doldurulur

const MAX_FILE = (parseInt(process.env.MAX_FILE_MB, 10) || 25) * 1024 * 1024;
const CODE_TTL_MS = 10 * 60 * 1000;
const CODE_COOLDOWN_MS = 45 * 1000;
const MAX_CODE_ATTEMPTS = 5;

const now = () => Date.now();
const sha512hex = (...parts) => {
  const h = crypto.createHash('sha512');
  for (const p of parts) h.update(p);
  return h.digest('hex');
};

// ---------- doğrulama yardımcıları ----------
const EMAIL_RE = /^[^\s@]{1,64}@[^\s@]{1,255}\.[^\s@]{2,}$/;
const normEmail = (e) => (typeof e === 'string' ? e.trim().toLowerCase() : '');
// null = yok (isteğe bağlı), undefined = geçersiz
const normPhone = (p) => {
  if (p === undefined || p === null) return null;
  if (typeof p !== 'string') return undefined;
  const s = p.replace(/[\s\-().]/g, '');
  if (s === '') return null;
  return /^\+?[0-9]{7,15}$/.test(s) ? s : undefined;
};
const isB64 = (s, max) => typeof s === 'string' && s.length > 0 && s.length <= max && /^[A-Za-z0-9+/]+={0,2}$/.test(s);
const isHex128 = (s) => typeof s === 'string' && /^[0-9a-f]{128}$/.test(s);
const cleanText = (s, max) => (typeof s === 'string' ? s.trim().slice(0, max) : '');

// ---------- basit hız sınırı ----------
const buckets = new Map();
function rateLimit(name, max0, windowMs) {
  return (req, res, next) => {
    if (process.env.RATE_LIMIT_DISABLED === '1') return next();
    // Girişli kullanıcıda kullanıcıya göre say; girişsizde IP ortak olabilir (mobil operatör), limit 5 kat gevşek.
    const key = req.uid ? `${name}:u:${req.uid}` : `${name}:${req.ip || '?'}`;
    const max = req.uid ? max0 : max0 * 5;
    const t = now();
    let b = buckets.get(key);
    if (!b || b.reset < t) { b = { n: 0, reset: t + windowMs }; buckets.set(key, b); }
    if (++b.n > max) return res.status(429).json({ error: 'too_many_requests' });
    next();
  };
}
setInterval(() => { const t = now(); for (const [k, b] of buckets) if (b.reset < t) buckets.delete(k); }, 60000).unref();

// ---------- gerçek zamanlı bağlantılar ----------
const sockets = new Map(); // userId -> Set<WebSocket>
function pushTo(uids, obj) {
  const s = JSON.stringify(obj);
  for (const u of uids) {
    const set = sockets.get(u);
    if (set) for (const w of set) if (w.readyState === 1) w.send(s);
  }
}

// ---------- veri yardımcıları ----------
// Resmi hesaplar (rozetli, her grupta korumalı yönetici). Virgülle ayrılmış e-postalar; OFFICIAL_EMAILS ile değiştirilebilir.
const OFFICIAL = new Set((process.env.OFFICIAL_EMAILS || 'vatsabun.org@gmail.com').split(',').map((x) => x.trim().toLowerCase()).filter(Boolean));
const isOfficial = (email) => OFFICIAL.has(String(email || '').toLowerCase());
async function officialId(uid) {
  const r = (await db.query('SELECT email, verified FROM users WHERE id=$1', [uid])).rows[0];
  return !!(r && r.verified && isOfficial(r.email));
}
const publicUser = (u) => ({ id: u.id, name: u.name, about: u.about, publicKey: u.pub_key, avatarV: u.avatar_v || 0, official: !!(u.verified && isOfficial(u.email)) });
const selfUser = (u) => ({
  ...publicUser(u), email: u.email, phone: u.phone || null, hasRecovery: !!u.recovery_backup,
  twoFactor: !!u.two_factor, visibility: u.visibility || 'everyone', smsAvailable: sms.configured(),
});
// Başkasının profilini (hakkında + fotoğraf) görünürlük ayarına göre süzer.
const hidden = (u) => ({ ...u, about: '', avatar_v: 0 });
const msgOut = (m) => ({
  id: m.id, chatId: m.chat_id, senderId: m.sender_id, clientId: m.client_id,
  iv: m.iv, ct: m.ct, kind: m.kind, createdAt: m.created_at,
  editedAt: m.edited_at || null, deletedAt: m.deleted_at || null, expiresAt: m.expires_at || null,
  once: !!m.once_file, openedAt: m.opened_at || null,
});

async function getMember(chatId, uid) {
  const r = await db.query('SELECT role, last_read_id FROM chat_members WHERE chat_id=$1 AND user_id=$2', [chatId, uid]);
  return r.rows[0] || null;
}
async function memberIds(chatId) {
  const r = await db.query('SELECT user_id FROM chat_members WHERE chat_id=$1', [chatId]);
  return r.rows.map((x) => x.user_id);
}
async function session(u) {
  return { token: sign({ uid: u.id, typ: 'access' }), user: selfUser(u), encPrivateKey: u.enc_priv };
}
async function issueCode(email, phone) {
  const code = String(crypto.randomInt(0, 1000000)).padStart(6, '0');
  const t = now();
  await db.query(
    `INSERT INTO email_codes(email, code_hash, expires_at, attempts, sent_at) VALUES ($1,$2,$3,0,$4)
     ON CONFLICT (email) DO UPDATE SET code_hash=$2, expires_at=$3, attempts=0, sent_at=$4`,
    [email, sha512hex(`${email}|${code}`), t + CODE_TTL_MS, t],
  );
  await sendCode(email, code);
  if (phone && sms.configured()) {
    try { await sms.sendSms(phone, `VatsaBun dogrulama kodun: ${code}`); } catch (e) { console.error('[sms]', e.message); }
  }
}

const ah = (fn) => (req, res, next) => Promise.resolve(fn(req, res, next)).catch(next);

const bannedIds = new Set(); // resmi hesap tarafından banlananlar (başlangıçta veritabanından yüklenir)
function requireAuth(req, res, next) {
  const h = req.headers.authorization || '';
  const p = verify(h.startsWith('Bearer ') ? h.slice(7) : '');
  if (!p || p.typ !== 'access') return res.status(401).json({ error: 'unauthorized' });
  if (bannedIds.has(p.uid)) return res.status(403).json({ error: 'banned' });
  req.uid = p.uid;
  next();
}

// ---------- uygulama ----------
const app = express();
app.set('trust proxy', 1);
app.disable('x-powered-by');
app.use((req, res, next) => { res.setHeader('X-Content-Type-Options', 'nosniff'); res.setHeader('Cache-Control', 'no-store'); next(); });
app.use(express.json({ limit: '256kb' }));

app.get('/', (req, res) => res.json({ app: 'VatsaBun', status: 'ok' }));
// Arama için ICE sunucuları. Ücretsiz STUN varsayılır; operatör ağlarında bağlanmak için TURN (TURN_URLS, TURN_USER, TURN_PASS) önerilir.
app.get('/api/calls/ice', requireAuth, (req, res) => {
  const servers = [{ urls: ['stun:stun.l.google.com:19302', 'stun:stun1.l.google.com:19302'] }];
  const turn = (process.env.TURN_URLS || '').split(',').map((x) => x.trim()).filter(Boolean);
  if (turn.length && process.env.TURN_USER && process.env.TURN_PASS) {
    servers.push({ urls: turn, username: process.env.TURN_USER, credential: process.env.TURN_PASS });
  }
  res.json({ iceServers: servers, turn: turn.length > 0 });
});

app.get('/healthz', (req, res) => res.json({ ok: true }));

// ----- kimlik doğrulama -----
app.post('/api/auth/register', rateLimit('register', 20, 15 * 60 * 1000), ah(async (req, res) => {
  const b = req.body || {};
  const email = normEmail(b.email);
  const name = cleanText(b.name, 40);
  const phone = normPhone(b.phone);
  if (!EMAIL_RE.test(email)) return res.status(400).json({ error: 'invalid_email' });
  if (!name) return res.status(400).json({ error: 'invalid_name' });
  if (phone === undefined) return res.status(400).json({ error: 'invalid_phone' });
  if (!isHex128(b.password)) return res.status(400).json({ error: 'invalid_password' });
  if (!isB64(b.publicKey, 400) || typeof b.encPrivateKey !== 'string' || b.encPrivateKey.length > 4000 || b.encPrivateKey.length < 10) {
    return res.status(400).json({ error: 'invalid_keys' });
  }

  const ex = (await db.query('SELECT id, verified FROM users WHERE email=$1', [email])).rows[0];
  if (ex && ex.verified) return res.status(409).json({ error: 'email_taken' });
  if (phone) {
    const pu = (await db.query('SELECT id FROM users WHERE phone=$1 AND email<>$2', [phone, email])).rows[0];
    if (pu) return res.status(409).json({ error: 'phone_taken' });
  }
  const { salt, hash } = await hashPassword(b.password);
  if (ex) {
    await db.query(
      'UPDATE users SET name=$2, phone=$3, pass_salt=$4, pass_hash=$5, pub_key=$6, enc_priv=$7 WHERE id=$1',
      [ex.id, name, phone, salt, hash, b.publicKey, b.encPrivateKey],
    );
  } else {
    await db.query(
      `INSERT INTO users(id,email,name,phone,pass_salt,pass_hash,pub_key,enc_priv,verified,created_at)
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,FALSE,$9)`,
      [crypto.randomUUID(), email, name, phone, salt, hash, b.publicKey, b.encPrivateKey, now()],
    );
  }
  try { await issueCode(email); } catch (e) {
    console.error('[mail]', e.message);
    return res.status(502).json({ error: 'mail_failed' });
  }
  res.json({ ok: true, needsVerification: true });
}));

app.post('/api/auth/resend', rateLimit('resend', 10, 15 * 60 * 1000), ah(async (req, res) => {
  const email = normEmail((req.body || {}).email);
  const u = (await db.query('SELECT verified FROM users WHERE email=$1', [email])).rows[0];
  if (u && !u.verified) {
    const c = (await db.query('SELECT sent_at FROM email_codes WHERE email=$1', [email])).rows[0];
    if (c && now() - c.sent_at < CODE_COOLDOWN_MS) return res.status(429).json({ error: 'too_soon' });
    try { await issueCode(email); } catch (e) { console.error('[mail]', e.message); return res.status(502).json({ error: 'mail_failed' }); }
  }
  res.json({ ok: true }); // hesap var mı yok mu belli etme
}));

app.post('/api/auth/verify', rateLimit('verify', 30, 15 * 60 * 1000), ah(async (req, res) => {
  const email = normEmail((req.body || {}).email);
  const code = cleanText((req.body || {}).code, 12);
  const u = (await db.query('SELECT * FROM users WHERE email=$1', [email])).rows[0];
  const c = (await db.query('SELECT * FROM email_codes WHERE email=$1', [email])).rows[0];
  if (!u || !c) return res.status(400).json({ error: 'invalid_code' });
  if (c.expires_at < now()) return res.status(400).json({ error: 'code_expired' });
  if (c.attempts >= MAX_CODE_ATTEMPTS) return res.status(429).json({ error: 'too_many_attempts' });
  const given = Buffer.from(sha512hex(`${email}|${code}`), 'hex');
  const want = Buffer.from(c.code_hash, 'hex');
  if (!crypto.timingSafeEqual(given, want)) {
    await db.query('UPDATE email_codes SET attempts = attempts + 1 WHERE email=$1', [email]);
    return res.status(400).json({ error: 'invalid_code' });
  }
  await db.query('UPDATE users SET verified=TRUE WHERE id=$1', [u.id]);
  await db.query('DELETE FROM email_codes WHERE email=$1', [email]);
  u.verified = true;
  res.json(await session(u));
}));

app.post('/api/auth/login', rateLimit('login', 40, 15 * 60 * 1000), ah(async (req, res) => {
  const email = normEmail((req.body || {}).email);
  const secret = (req.body || {}).password;
  const u = (await db.query('SELECT * FROM users WHERE email=$1', [email])).rows[0];
  if (!u || !isHex128(secret) || !(await checkPassword(secret, u.pass_salt, u.pass_hash))) {
    return res.status(401).json({ error: 'wrong_credentials' });
  }
  if (!u.verified) {
    const c = (await db.query('SELECT sent_at FROM email_codes WHERE email=$1', [email])).rows[0];
    if (!c || now() - c.sent_at >= CODE_COOLDOWN_MS) {
      try { await issueCode(email); } catch (e) { console.error('[mail]', e.message); }
    }
    return res.status(403).json({ error: 'not_verified' });
  }
  if (u.banned) return res.status(403).json({ error: 'banned' });
  if (u.two_factor) {
    try { return res.status(202).json(await extras.startChallenge(u)); } catch (e) {
      console.error('[mail]', e.message);
      return res.status(502).json({ error: 'mail_failed' });
    }
  }
  res.json(await session(u));
}));

// Telefon numarasıyla girişte istemci, parola türetmek için hesabın e-postasına ihtiyaç duyar.
// (Not: numarayı bilen biri hesabın e-postasını öğrenebilir; sıkı hız sınırı uygulanır.)
app.post('/api/auth/lookup', rateLimit('lookup', 10, 15 * 60 * 1000), ah(async (req, res) => {
  const phone = normPhone((req.body || {}).phone);
  if (!phone) return res.status(401).json({ error: 'wrong_credentials' });
  const u = (await db.query('SELECT email FROM users WHERE phone=$1 AND verified=TRUE', [phone])).rows[0];
  if (!u) return res.status(401).json({ error: 'wrong_credentials' });
  res.json({ email: u.email });
}));

// ----- hesap kurtarma -----
app.post('/api/auth/recover/request', rateLimit('recreq', 10, 15 * 60 * 1000), ah(async (req, res) => {
  const email = normEmail((req.body || {}).email);
  const u = (await db.query('SELECT verified, phone FROM users WHERE email=$1', [email])).rows[0];
  if (u && u.verified) {
    const c = (await db.query('SELECT sent_at FROM email_codes WHERE email=$1', [email])).rows[0];
    if (c && now() - c.sent_at < CODE_COOLDOWN_MS) return res.status(429).json({ error: 'too_soon' });
    try { await issueCode(email, u.phone); } catch (e) { console.error('[mail]', e.message); return res.status(502).json({ error: 'mail_failed' }); }
  }
  res.json({ ok: true }); // hesap var mı yok mu belli etme
}));

// Kodu doğrular; kısa ömürlü kurtarma jetonu ve (varsa) kurtarma yedeğini verir.
app.post('/api/auth/recover/check', rateLimit('reccheck', 30, 15 * 60 * 1000), ah(async (req, res) => {
  const email = normEmail((req.body || {}).email);
  const code = cleanText((req.body || {}).code, 12);
  const u = (await db.query('SELECT * FROM users WHERE email=$1 AND verified=TRUE', [email])).rows[0];
  const c = (await db.query('SELECT * FROM email_codes WHERE email=$1', [email])).rows[0];
  if (!u || !c) return res.status(400).json({ error: 'invalid_code' });
  if (c.expires_at < now()) return res.status(400).json({ error: 'code_expired' });
  if (c.attempts >= MAX_CODE_ATTEMPTS) return res.status(429).json({ error: 'too_many_attempts' });
  const given = Buffer.from(sha512hex(`${email}|${code}`), 'hex');
  if (!crypto.timingSafeEqual(given, Buffer.from(c.code_hash, 'hex'))) {
    await db.query('UPDATE email_codes SET attempts = attempts + 1 WHERE email=$1', [email]);
    return res.status(400).json({ error: 'invalid_code' });
  }
  await db.query('DELETE FROM email_codes WHERE email=$1', [email]);
  res.json({ token: sign({ uid: u.id, typ: 'recover', ph: u.pass_hash.slice(0, 16) }, 15 * 60), recoveryBackup: u.recovery_backup || null });
}));

// Yeni parolayı kaydeder. publicKey verilirse kimlik SIFIRLANIR: eski mesajlar okunamaz, kullanıcı sohbetlerden çıkarılır.
app.post('/api/auth/recover/finish', rateLimit('recfin', 10, 15 * 60 * 1000), ah(async (req, res) => {
  const b = req.body || {};
  const p = verify(b.token);
  if (!p || p.typ !== 'recover') return res.status(401).json({ error: 'unauthorized' });
  const u = (await db.query('SELECT * FROM users WHERE id=$1', [p.uid])).rows[0];
  if (!u || u.pass_hash.slice(0, 16) !== p.ph) return res.status(401).json({ error: 'unauthorized' }); // jeton tek kullanımlık
  if (!isHex128(b.password)) return res.status(400).json({ error: 'invalid_password' });
  if (typeof b.encPrivateKey !== 'string' || b.encPrivateKey.length < 10 || b.encPrivateKey.length > 4000) {
    return res.status(400).json({ error: 'invalid_keys' });
  }
  const { salt, hash } = await hashPassword(b.password);
  if (b.publicKey !== undefined) {
    if (!isB64(b.publicKey, 400)) return res.status(400).json({ error: 'invalid_keys' });
    await db.query('UPDATE users SET pass_salt=$2, pass_hash=$3, pub_key=$4, enc_priv=$5, recovery_backup=NULL WHERE id=$1',
      [u.id, salt, hash, b.publicKey, b.encPrivateKey]);
    const chats = (await db.query('SELECT chat_id FROM chat_members WHERE user_id=$1', [u.id])).rows.map((x) => x.chat_id);
    await db.query('DELETE FROM chat_members WHERE user_id=$1', [u.id]);
    for (const cid of chats) {
      const left = await memberIds(cid);
      if (left.length === 0) await db.query('DELETE FROM chats WHERE id=$1', [cid]);
      else pushTo(left, { type: 'chat_updated', chatId: cid });
    }
    const set = sockets.get(u.id);
    if (set) for (const w of set) w.close(4003, 'reset');
  } else {
    await db.query('UPDATE users SET pass_salt=$2, pass_hash=$3, enc_priv=$4 WHERE id=$1', [u.id, salt, hash, b.encPrivateKey]);
  }
  const nu = (await db.query('SELECT * FROM users WHERE id=$1', [u.id])).rows[0];
  res.json(await session(nu));
}));

// ----- profil -----
app.get('/api/me', requireAuth, ah(async (req, res) => {
  const u = (await db.query('SELECT * FROM users WHERE id=$1', [req.uid])).rows[0];
  if (!u) return res.status(401).json({ error: 'unauthorized' });
  res.json(selfUser(u));
}));

// Kurtarma anahtarıyla şifrelenmiş özel anahtar yedeği (sunucu içeriği çözemez).
app.put('/api/me/recovery', requireAuth, ah(async (req, res) => {
  const rb = (req.body || {}).recoveryBackup;
  if (typeof rb !== 'string' || rb.length < 10 || rb.length > 4000) return res.status(400).json({ error: 'invalid_keys' });
  await db.query('UPDATE users SET recovery_backup=$2 WHERE id=$1', [req.uid, rb]);
  res.json({ ok: true });
}));

app.put('/api/me', requireAuth, ah(async (req, res) => {
  const b = req.body || {};
  const u = (await db.query('SELECT * FROM users WHERE id=$1', [req.uid])).rows[0];
  if (!u) return res.status(401).json({ error: 'unauthorized' });
  const name = b.name !== undefined ? cleanText(b.name, 40) : u.name;
  const about = b.about !== undefined ? cleanText(b.about, 140) : u.about;
  let phone = u.phone;
  if (b.phone !== undefined) {
    const p = normPhone(b.phone);
    if (p === undefined) return res.status(400).json({ error: 'invalid_phone' });
    if (p) {
      const other = (await db.query('SELECT id FROM users WHERE phone=$1 AND id<>$2', [p, req.uid])).rows[0];
      if (other) return res.status(409).json({ error: 'phone_taken' });
    }
    phone = p;
  }
  if (!name) return res.status(400).json({ error: 'invalid_name' });
  await db.query('UPDATE users SET name=$2, about=$3, phone=$4 WHERE id=$1', [req.uid, name, about, phone]);
  const nu = (await db.query('SELECT * FROM users WHERE id=$1', [req.uid])).rows[0];
  const peers = (await db.query(
    'SELECT DISTINCT user_id FROM chat_members WHERE chat_id IN (SELECT chat_id FROM chat_members WHERE user_id=$1)', [req.uid])).rows.map((x) => x.user_id);
  pushTo(peers, { type: 'profile_updated', userId: req.uid });
  res.json(selfUser(nu));
}));

app.delete('/api/me', requireAuth, rateLimit('delme', 5, 15 * 60 * 1000), ah(async (req, res) => {
  const u = (await db.query('SELECT * FROM users WHERE id=$1', [req.uid])).rows[0];
  const secret = (req.body || {}).password;
  if (!u || !isHex128(secret) || !(await checkPassword(secret, u.pass_salt, u.pass_hash))) {
    return res.status(401).json({ error: 'wrong_credentials' });
  }
  const chats = (await db.query('SELECT chat_id FROM chat_members WHERE user_id=$1', [req.uid])).rows.map((x) => x.chat_id);
  await db.query('DELETE FROM users WHERE id=$1', [req.uid]);
  for (const cid of chats) {
    const left = await memberIds(cid);
    if (left.length === 0) await db.query('DELETE FROM chats WHERE id=$1', [cid]);
    else pushTo(left, { type: 'chat_updated', chatId: cid });
  }
  const set = sockets.get(req.uid);
  if (set) for (const w of set) w.close(4003, 'deleted');
  res.json({ ok: true });
}));

app.get('/api/users/search', requireAuth, rateLimit('search', 60, 10 * 60 * 1000), ah(async (req, res) => {
  const q = cleanText(req.query.q, 100);
  let rows = [];
  if (EMAIL_RE.test(q.toLowerCase())) {
    rows = (await db.query('SELECT * FROM users WHERE email=$1 AND verified AND id<>$2', [q.toLowerCase(), req.uid])).rows;
  } else {
    const p = normPhone(q);
    if (p) rows = (await db.query('SELECT * FROM users WHERE phone=$1 AND verified AND id<>$2', [p, req.uid])).rows;
  }
  const peers = await extras.peerIds(req.uid);
  const allow = await extras.allowedBy(req.uid);
  res.json({ users: rows.map((u) => publicUser(extras.canView(req.uid, { id: u.id, visibility: u.visibility }, peers.has(u.id), allow) ? u : hidden(u))) });
}));

// Rehber eşleştirme: istemci, rehberindeki e-posta ve telefonların özetini yollar; yalnız eşleşen
// kullanıcıların kimliği döner. Gönderilen özetler saklanmaz. (Telefon özetleri güçlü bir gizlilik sağlamaz.)
const contactHash = (kind, value) => crypto.createHash('sha256').update(`${kind}:${value}`).digest('hex');
const phoneTail = (p) => String(p || '').replace(/[^0-9]/g, '').slice(-10);

app.post('/api/contacts/match', requireAuth, rateLimit('contacts', 12, 60 * 60 * 1000), ah(async (req, res) => {
  const list = (req.body || {}).hashes;
  if (!Array.isArray(list) || list.length > 3000) return res.status(400).json({ error: 'invalid_hashes' });
  const wanted = new Set(list.filter((h) => typeof h === 'string' && /^[0-9a-f]{64}$/.test(h)));
  const matches = [];
  if (wanted.size) {
    const rows = (await db.query('SELECT id, email, phone FROM users WHERE verified AND id<>$1', [req.uid])).rows;
    for (const u of rows) {
      const tail = phoneTail(u.phone);
      for (const h of [contactHash('e', String(u.email).toLowerCase()), tail ? contactHash('p', tail) : '']) {
        if (wanted.has(h)) matches.push({ hash: h, userId: u.id });
      }
    }
  }
  res.json({ matches });
}));

// ----- sohbetler -----
app.get('/api/chats', requireAuth, ah(async (req, res) => {
  const uid = req.uid;
  const mine = `SELECT chat_id FROM chat_members WHERE user_id=$1`;
  const chats = (await db.query(
    `SELECT c.id, c.type, c.name, c.avatar_v, c.created_by, c.created_at, c.pinned_message_id, c.ttl, m.wrapped_key, m.wrapped_by, m.last_read_id,
            (SELECT pub_key FROM users WHERE id = m.wrapped_by) AS wrapped_by_pub
       FROM chats c JOIN chat_members m ON m.chat_id=c.id WHERE m.user_id=$1`, [uid])).rows;
  const members = (await db.query(
    `SELECT cm.chat_id, cm.user_id, cm.role, cm.last_read_id, u.name, u.about, u.pub_key, u.visibility, u.avatar_v, u.email, u.verified
       FROM chat_members cm JOIN users u ON u.id=cm.user_id WHERE cm.chat_id IN (${mine})`, [uid])).rows;
  const last = (await db.query(
    `SELECT DISTINCT ON (chat_id) id, chat_id, sender_id, client_id, iv, ct, kind, created_at, edited_at, deleted_at
       FROM messages WHERE chat_id IN (${mine}) AND (expires_at IS NULL OR expires_at > $2) ORDER BY chat_id, id DESC`, [uid, now()])).rows;
  const unread = (await db.query(
    `SELECT m.chat_id, COUNT(*)::int AS n FROM messages m
       JOIN chat_members cm ON cm.chat_id=m.chat_id AND cm.user_id=$1
      WHERE m.id > cm.last_read_id AND m.sender_id <> $1 GROUP BY m.chat_id`, [uid])).rows;

  const allow = await extras.allowedBy(uid);
  for (let i = 0; i < members.length; i++) {
    const m = members[i];
    // sohbet listesindekilerle zaten ortak sohbet var ("kayıtlı kişiler" = ortak sohbeti olanlar)
    if (!extras.canView(uid, { id: m.user_id, visibility: m.visibility }, true, allow)) members[i] = hidden(m);
  }
  const byChat = (rows) => { const o = {}; for (const r of rows) (o[r.chat_id] = o[r.chat_id] || []).push(r); return o; };
  const mem = byChat(members);
  const lastBy = {}; for (const l of last) lastBy[l.chat_id] = l;
  const unrBy = {}; for (const u of unread) unrBy[u.chat_id] = u.n;

  const out = chats.map((c) => ({
    id: c.id, type: c.type, name: c.name, avatarV: c.avatar_v || 0, createdBy: c.created_by, createdAt: c.created_at,
    wrappedKey: c.wrapped_key, wrappedBy: c.wrapped_by, wrappedByPublicKey: c.wrapped_by_pub || null, lastReadId: c.last_read_id,
    unread: unrBy[c.id] || 0,
    pinnedMessageId: c.pinned_message_id || null,
    ttl: c.ttl || 0,
    lastMessage: lastBy[c.id] ? msgOut(lastBy[c.id]) : null,
    members: (mem[c.id] || []).map((m) => ({
      id: m.user_id, name: m.name, about: m.about, publicKey: m.pub_key, role: m.role, avatarV: m.avatar_v || 0, official: !!(m.verified && isOfficial(m.email)),
      lastReadId: m.last_read_id, online: sockets.has(m.user_id),
    })),
  }));
  out.sort((a, b) => ((b.lastMessage ? b.lastMessage.createdAt : b.createdAt) - (a.lastMessage ? a.lastMessage.createdAt : a.createdAt)));
  res.json({ chats: out });
}));

app.post('/api/chats', requireAuth, rateLimit('mkchat', 60, 10 * 60 * 1000), ah(async (req, res) => {
  const b = req.body || {};
  const uid = req.uid;
  const type = b.type;
  if (type !== 'direct' && type !== 'group') return res.status(400).json({ error: 'invalid_type' });
  if (!isB64(b.myWrappedKey, 200)) return res.status(400).json({ error: 'invalid_key' });
  const list = Array.isArray(b.members) ? b.members : [];
  const seen = new Set();
  const others = [];
  for (const m of list) {
    if (!m || typeof m.userId !== 'string' || !isB64(m.wrappedKey, 200)) return res.status(400).json({ error: 'invalid_members' });
    if (m.userId === uid || seen.has(m.userId)) continue;
    seen.add(m.userId); others.push(m);
  }
  if (type === 'direct' && others.length !== 1) return res.status(400).json({ error: 'invalid_members' });
  if (type === 'group' && (others.length < 1 || others.length > 255)) return res.status(400).json({ error: 'invalid_members' });
  const name = type === 'group' ? cleanText(b.name, 60) : null;
  if (type === 'group' && !name) return res.status(400).json({ error: 'invalid_name' });

  for (const m of others) {
    const ok = (await db.query('SELECT 1 FROM users WHERE id=$1 AND verified', [m.userId])).rows.length;
    if (!ok) return res.status(400).json({ error: 'unknown_user' });
  }
  let directKey = null;
  if (type === 'direct') {
    directKey = [uid, others[0].userId].sort().join(':');
    const ex = (await db.query('SELECT id FROM chats WHERE direct_key=$1', [directKey])).rows[0];
    if (ex) return res.json({ chatId: ex.id, existing: true });
  }
  const chatId = crypto.randomUUID();
  const t = now();
  const roleOf = {};
  for (const m of others) roleOf[m.userId] = type === 'group' && (await officialId(m.userId)) ? 'admin' : 'member';
  try {
    await db.tx(async (q) => {
      await q('INSERT INTO chats(id,type,name,created_by,direct_key,created_at) VALUES ($1,$2,$3,$4,$5,$6)', [chatId, type, name, uid, directKey, t]);
      await q(`INSERT INTO chat_members(chat_id,user_id,role,wrapped_key,wrapped_by,joined_at) VALUES ($1,$2,'admin',$3,$2,$4)`, [chatId, uid, b.myWrappedKey, t]);
      for (const m of others) {
        await q(`INSERT INTO chat_members(chat_id,user_id,role,wrapped_key,wrapped_by,joined_at) VALUES ($1,$2,$6,$3,$4,$5)`,
          [chatId, m.userId, m.wrappedKey, uid, t, roleOf[m.userId]]);
      }
    });
  } catch (e) {
    if (e && e.code === '23505' && directKey) {
      const ex = (await db.query('SELECT id FROM chats WHERE direct_key=$1', [directKey])).rows[0];
      if (ex) return res.json({ chatId: ex.id, existing: true });
    }
    throw e;
  }
  pushTo([uid, ...others.map((m) => m.userId)], { type: 'chat_updated', chatId });
  res.status(201).json({ chatId, existing: false });
}));

app.put('/api/chats/:id', requireAuth, ah(async (req, res) => {
  const mem = await getMember(req.params.id, req.uid);
  if (!mem) return res.status(403).json({ error: 'forbidden' });
  const c = (await db.query('SELECT type FROM chats WHERE id=$1', [req.params.id])).rows[0];
  if (!c || c.type !== 'group' || mem.role !== 'admin') return res.status(403).json({ error: 'forbidden' });
  const name = cleanText((req.body || {}).name, 60);
  if (!name) return res.status(400).json({ error: 'invalid_name' });
  await db.query('UPDATE chats SET name=$2 WHERE id=$1', [req.params.id, name]);
  pushTo(await memberIds(req.params.id), { type: 'chat_updated', chatId: req.params.id });
  res.json({ ok: true });
}));

app.post('/api/chats/:id/members', requireAuth, ah(async (req, res) => {
  const chatId = req.params.id;
  const mem = await getMember(chatId, req.uid);
  const c = (await db.query('SELECT type FROM chats WHERE id=$1', [chatId])).rows[0];
  if (!mem || !c || c.type !== 'group' || mem.role !== 'admin') return res.status(403).json({ error: 'forbidden' });
  const b = req.body || {};
  if (typeof b.userId !== 'string' || !isB64(b.wrappedKey, 200)) return res.status(400).json({ error: 'invalid_members' });
  const ok = (await db.query('SELECT 1 FROM users WHERE id=$1 AND verified', [b.userId])).rows.length;
  if (!ok) return res.status(400).json({ error: 'unknown_user' });
  const cnt = (await db.query('SELECT COUNT(*)::int AS n FROM chat_members WHERE chat_id=$1', [chatId])).rows[0].n;
  if (cnt >= 256) return res.status(400).json({ error: 'group_full' });
  await db.query(
    `INSERT INTO chat_members(chat_id,user_id,role,wrapped_key,wrapped_by,joined_at) VALUES ($1,$2,$6,$3,$4,$5)
     ON CONFLICT DO NOTHING`, [chatId, b.userId, b.wrappedKey, req.uid, now(), (await officialId(b.userId)) ? 'admin' : 'member']);
  await db.query('DELETE FROM community_requests WHERE chat_id=$1 AND user_id=$2', [chatId, b.userId]);
  pushTo(await memberIds(chatId), { type: 'chat_updated', chatId });
  res.json({ ok: true });
}));

app.delete('/api/chats/:id/members/:userId', requireAuth, ah(async (req, res) => {
  const chatId = req.params.id;
  const target = req.params.userId === 'me' ? req.uid : req.params.userId;
  const mem = await getMember(chatId, req.uid);
  const c = (await db.query('SELECT type FROM chats WHERE id=$1', [chatId])).rows[0];
  if (!mem || !c) return res.status(403).json({ error: 'forbidden' });
  if (target !== req.uid && (c.type !== 'group' || mem.role !== 'admin')) return res.status(403).json({ error: 'forbidden' });
  const tm = await getMember(chatId, target);
  if (!tm) return res.status(404).json({ error: 'not_found' });
  if (target !== req.uid && (await officialId(target))) return res.status(403).json({ error: 'protected' });
  await db.query('DELETE FROM chat_members WHERE chat_id=$1 AND user_id=$2', [chatId, target]);
  const left = await memberIds(chatId);
  if (left.length === 0 || c.type === 'direct') {
    // birebir sohbetten ayrılma = sohbeti tamamen silme (iki taraf için)
    await db.query('DELETE FROM chats WHERE id=$1', [chatId]);
    pushTo([...left, target], { type: 'chat_removed', chatId });
  } else {
    const admins = (await db.query(`SELECT 1 FROM chat_members WHERE chat_id=$1 AND role='admin'`, [chatId])).rows.length;
    if (!admins) {
      await db.query(
        `UPDATE chat_members SET role='admin' WHERE chat_id=$1 AND user_id=(SELECT user_id FROM chat_members WHERE chat_id=$1 ORDER BY joined_at, user_id LIMIT 1)`, [chatId]);
    }
    pushTo([target], { type: 'chat_removed', chatId });
    pushTo(left, { type: 'chat_updated', chatId });
  }
  res.json({ ok: true });
}));

app.get('/api/chats/:id/messages', requireAuth, ah(async (req, res) => {
  if (!(await getMember(req.params.id, req.uid))) return res.status(403).json({ error: 'forbidden' });
  const limit = Math.min(Math.max(parseInt(req.query.limit, 10) || 50, 1), 100);
  const before = parseInt(req.query.before, 10);
  const rows = (await db.query(
    `SELECT * FROM (SELECT * FROM messages WHERE chat_id=$1 AND (expires_at IS NULL OR expires_at > ${before > 0 ? '$4' : '$3'}) ${before > 0 ? 'AND id < $3' : ''} ORDER BY id DESC LIMIT $2) t ORDER BY id ASC`,
    before > 0 ? [req.params.id, limit, before, now()] : [req.params.id, limit, now()])).rows;
  const votes = rows.length
    ? (await db.query('SELECT message_id, user_id, option_idx FROM poll_votes WHERE message_id = ANY($1)', [rows.map((r) => r.id)])).rows : [];
  const votesOf = (id) => {
    const o = {};
    for (const v of votes) if (v.message_id === id) (o[v.user_id] = o[v.user_id] || []).push(v.option_idx);
    return Object.entries(o).map(([userId, options]) => ({ userId, options }));
  };
  const reacts = rows.length
    ? (await db.query('SELECT message_id, user_id, emoji FROM message_reactions WHERE message_id = ANY($1)', [rows.map((r) => r.id)])).rows : [];
  res.json({
    messages: rows.map((r) => ({ ...msgOut(r), reactions: reacts.filter((x) => x.message_id === r.id).map((x) => ({ userId: x.user_id, emoji: x.emoji })), votes: votesOf(r.id) })),
    hasMore: rows.length === limit,
  });
}));

app.post('/api/chats/:id/messages', requireAuth, rateLimit('send', 600, 10 * 60 * 1000), ah(async (req, res) => {
  const chatId = req.params.id;
  if (!(await getMember(chatId, req.uid))) return res.status(403).json({ error: 'forbidden' });
  const b = req.body || {};
  const kind = b.kind === 'file' ? 'file' : 'text';
  if (!isB64(b.iv, 32) || !isB64(b.ct, 200000)) return res.status(400).json({ error: 'invalid_message' });
  const clientId = typeof b.clientId === 'string' && b.clientId.length <= 64 ? b.clientId : null;
  const chat = (await db.query('SELECT ttl, type FROM chats WHERE id=$1', [chatId])).rows[0] || {};
  const ttl = chat.ttl || 0;
  // Tek seferlik fotoğraf: yalnızca birebir sohbette, gönderenin kendi yüklediği dosya
  let onceFile = null;
  if (b.once !== undefined && b.once !== null) {
    const f = typeof b.once === 'string' ? (await db.query('SELECT id FROM files WHERE id=$1 AND chat_id=$2 AND uploader=$3', [b.once, chatId, req.uid])).rows[0] : null;
    if (!f || kind !== 'file' || chat.type === 'group') return res.status(400).json({ error: 'invalid_value' });
    onceFile = f.id;
  }
  const t0 = now();
  let row = (await db.query(
    `INSERT INTO messages(chat_id,sender_id,client_id,iv,ct,kind,created_at,expires_at,once_file) VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9)
     ON CONFLICT (chat_id,sender_id,client_id) DO NOTHING RETURNING *`,
    [chatId, req.uid, clientId, b.iv, b.ct, kind, t0, ttl > 0 ? t0 + ttl * 1000 : null, onceFile])).rows[0];
  let duplicate = false;
  if (!row) {
    duplicate = true;
    row = (await db.query('SELECT * FROM messages WHERE chat_id=$1 AND sender_id=$2 AND client_id=$3', [chatId, req.uid, clientId])).rows[0];
  }
  const out = msgOut(row);
  if (!duplicate) pushTo(await memberIds(chatId), { type: 'message', message: out });
  res.status(duplicate ? 200 : 201).json({ message: out });
}));

// ----- mesaj düzenle / sil / sabitle -----
// Düzenleme: yalnızca gönderen, yalnızca metin mesajı. İçerik yine istemcide şifrelenir.
app.put('/api/chats/:id/messages/:mid', requireAuth, rateLimit('edit', 300, 10 * 60 * 1000), ah(async (req, res) => {
  const chatId = req.params.id, mid = parseInt(req.params.mid, 10);
  if (!(await getMember(chatId, req.uid))) return res.status(403).json({ error: 'forbidden' });
  const b = req.body || {};
  if (!(mid > 0) || !isB64(b.iv, 32) || !isB64(b.ct, 200000)) return res.status(400).json({ error: 'invalid_message' });
  const cur = (await db.query('SELECT * FROM messages WHERE id=$1 AND chat_id=$2', [mid, chatId])).rows[0];
  if (!cur) return res.status(404).json({ error: 'not_found' });
  if (cur.sender_id !== req.uid) return res.status(403).json({ error: 'forbidden' });
  if (cur.deleted_at) return res.status(409).json({ error: 'deleted' });
  if (cur.kind !== 'text') return res.status(400).json({ error: 'not_editable' });
  const row = (await db.query('UPDATE messages SET iv=$1, ct=$2, edited_at=$3 WHERE id=$4 RETURNING *', [b.iv, b.ct, now(), mid])).rows[0];
  const out = msgOut(row);
  pushTo(await memberIds(chatId), { type: 'message_edit', message: out });
  res.json({ message: out });
}));

// Silme: herkesten silinir (gönderen). İçerik boşaltılır, kayıt "silindi" işareti olarak kalır.
app.delete('/api/chats/:id/messages/:mid', requireAuth, ah(async (req, res) => {
  const chatId = req.params.id, mid = parseInt(req.params.mid, 10);
  if (!(await getMember(chatId, req.uid))) return res.status(403).json({ error: 'forbidden' });
  const cur = (await db.query('SELECT * FROM messages WHERE id=$1 AND chat_id=$2', [mid, chatId])).rows[0];
  if (!cur) return res.status(404).json({ error: 'not_found' });
  if (cur.sender_id !== req.uid) return res.status(403).json({ error: 'forbidden' });
  const row = (await db.query("UPDATE messages SET iv='', ct='', deleted_at=COALESCE(deleted_at,$1) WHERE id=$2 RETURNING *", [now(), mid])).rows[0];
  const ids = await memberIds(chatId);
  pushTo(ids, { type: 'message_delete', message: msgOut(row) });
  const ch = (await db.query('SELECT pinned_message_id FROM chats WHERE id=$1', [chatId])).rows[0];
  if (ch && ch.pinned_message_id === mid) {
    await db.query('UPDATE chats SET pinned_message_id=NULL WHERE id=$1', [chatId]);
    pushTo(ids, { type: 'pin', chatId, messageId: null });
  }
  res.json({ ok: true });
}));

// Tepki (emoji etiketi): kullanıcı başına mesaj başına tek tepki; emoji=null kaldırır.
const REACTIONS = new Set(['\u2764\ufe0f', '\ud83d\udc4d', '\ud83d\ude02', '\ud83d\ude2e', '\ud83d\ude22', '\ud83d\ude4f']);
app.put('/api/chats/:id/messages/:mid/reaction', requireAuth, rateLimit('react', 300, 10 * 60 * 1000), ah(async (req, res) => {
  const chatId = req.params.id;
  const mid = parseInt(req.params.mid, 10);
  if (!(await getMember(chatId, req.uid)) || !(mid > 0)) return res.status(403).json({ error: 'forbidden' });
  const m = (await db.query('SELECT deleted_at FROM messages WHERE id=$1 AND chat_id=$2', [mid, chatId])).rows[0];
  if (!m) return res.status(404).json({ error: 'not_found' });
  if (m.deleted_at) return res.status(409).json({ error: 'deleted' });
  const emoji = (req.body || {}).emoji;
  if (emoji === null || emoji === undefined) {
    await db.query('DELETE FROM message_reactions WHERE message_id=$1 AND user_id=$2', [mid, req.uid]);
  } else {
    if (typeof emoji !== 'string' || !REACTIONS.has(emoji)) return res.status(400).json({ error: 'invalid_value' });
    await db.query(`INSERT INTO message_reactions(message_id,user_id,emoji) VALUES ($1,$2,$3)
                    ON CONFLICT (message_id,user_id) DO UPDATE SET emoji=$3`, [mid, req.uid, emoji]);
  }
  pushTo(await memberIds(chatId), { type: 'reaction', chatId, messageId: mid, userId: req.uid, emoji: emoji || null });
  res.json({ ok: true });
}));

// Kaybolan mesajlar: süre (saniye) 0 = kapalı. Grupta yalnızca yönetici değiştirir.
const TTLS = new Set([0, 86400, 604800, 2592000]);
app.put('/api/chats/:id/ttl', requireAuth, ah(async (req, res) => {
  const chatId = req.params.id;
  const mem = await getMember(chatId, req.uid);
  if (!mem) return res.status(403).json({ error: 'forbidden' });
  const secs = (req.body || {}).seconds;
  if (!TTLS.has(secs)) return res.status(400).json({ error: 'invalid_value' });
  const ch = (await db.query('SELECT type FROM chats WHERE id=$1', [chatId])).rows[0];
  if (ch && ch.type === 'group' && mem.role !== 'admin') return res.status(403).json({ error: 'forbidden' });
  await db.query('UPDATE chats SET ttl=$1 WHERE id=$2', [secs, chatId]);
  pushTo(await memberIds(chatId), { type: 'chat_ttl', chatId, ttl: secs });
  res.json({ ok: true, ttl: secs });
}));

// Anket oyu: options = seçilen seçenek numaraları (boş dizi oyu geri çeker). Seçenek metinleri şifreli kalır, oylar düz tutulur.
app.put('/api/chats/:id/messages/:mid/vote', requireAuth, rateLimit('vote', 300, 10 * 60 * 1000), ah(async (req, res) => {
  const chatId = req.params.id;
  const mid = parseInt(req.params.mid, 10);
  if (!(await getMember(chatId, req.uid)) || !(mid > 0)) return res.status(403).json({ error: 'forbidden' });
  const m = (await db.query('SELECT deleted_at FROM messages WHERE id=$1 AND chat_id=$2', [mid, chatId])).rows[0];
  if (!m) return res.status(404).json({ error: 'not_found' });
  if (m.deleted_at) return res.status(409).json({ error: 'deleted' });
  const opts = (req.body || {}).options;
  if (!Array.isArray(opts) || opts.length > 100 || !opts.every((x) => Number.isInteger(x) && x >= 0 && x < 100)) return res.status(400).json({ error: 'invalid_value' });
  const uniq = [...new Set(opts)];
  await db.tx(async (q) => {
    await q('DELETE FROM poll_votes WHERE message_id=$1 AND user_id=$2', [mid, req.uid]);
    for (const o of uniq) await q('INSERT INTO poll_votes(message_id,user_id,option_idx) VALUES ($1,$2,$3)', [mid, req.uid, o]);
  });
  pushTo(await memberIds(chatId), { type: 'poll_vote', chatId, messageId: mid, userId: req.uid, options: uniq });
  res.json({ ok: true });
}));

// Tek seferlik fotoğraf açıldı: alıcı bir kez işaretler, dosya sunucudan silinir.
app.post('/api/chats/:id/messages/:mid/opened', requireAuth, ah(async (req, res) => {
  const chatId = req.params.id, mid = parseInt(req.params.mid, 10);
  if (!(await getMember(chatId, req.uid)) || !(mid > 0)) return res.status(403).json({ error: 'forbidden' });
  const row = (await db.query(
    'UPDATE messages SET opened_at=$1 WHERE id=$2 AND chat_id=$3 AND sender_id<>$4 AND once_file IS NOT NULL AND opened_at IS NULL RETURNING *',
    [now(), mid, chatId, req.uid])).rows[0];
  if (!row) return res.status(409).json({ error: 'already_opened' });
  await db.query('DELETE FROM files WHERE id=$1', [row.once_file]);
  const out = msgOut(row);
  pushTo(await memberIds(chatId), { type: 'message_opened', message: out });
  res.json({ message: out });
}));

// ----- zamanlanmış mesajlar (içerik istemcide şifrelenir, sunucu yalnızca zamanı bilir) -----
app.post('/api/chats/:id/scheduled', requireAuth, rateLimit('sched', 60, 10 * 60 * 1000), ah(async (req, res) => {
  const chatId = req.params.id;
  if (!(await getMember(chatId, req.uid))) return res.status(403).json({ error: 'forbidden' });
  const b = req.body || {};
  const at = Number(b.sendAt);
  if (!isB64(b.iv, 32) || !isB64(b.ct, 200000) || typeof b.clientId !== 'string' || !b.clientId || b.clientId.length > 64) return res.status(400).json({ error: 'invalid_message' });
  if (!(at > now() && at < now() + 366 * 24 * 3600e3)) return res.status(400).json({ error: 'invalid_value' });
  const n = (await db.query('SELECT COUNT(*) AS n FROM scheduled WHERE sender_id=$1', [req.uid])).rows[0].n;
  if (Number(n) >= 50) return res.status(429).json({ error: 'too_many_requests' });
  const r = (await db.query('INSERT INTO scheduled(chat_id,sender_id,client_id,iv,ct,send_at) VALUES ($1,$2,$3,$4,$5,$6) RETURNING id',
    [chatId, req.uid, b.clientId, b.iv, b.ct, at])).rows[0];
  res.status(201).json({ id: r.id });
}));

app.get('/api/chats/:id/scheduled', requireAuth, ah(async (req, res) => {
  if (!(await getMember(req.params.id, req.uid))) return res.status(403).json({ error: 'forbidden' });
  const rows = (await db.query('SELECT * FROM scheduled WHERE chat_id=$1 AND sender_id=$2 ORDER BY send_at', [req.params.id, req.uid])).rows;
  res.json({ scheduled: rows.map((r) => ({ id: r.id, iv: r.iv, ct: r.ct, sendAt: Number(r.send_at) })) });
}));

app.delete('/api/chats/:id/scheduled/:sid', requireAuth, ah(async (req, res) => {
  await db.query('DELETE FROM scheduled WHERE id=$1 AND chat_id=$2 AND sender_id=$3', [parseInt(req.params.sid, 10) || 0, req.params.id, req.uid]);
  res.json({ ok: true });
}));

async function sendDueScheduled() {
  const due = (await db.query('DELETE FROM scheduled WHERE send_at <= $1 RETURNING *', [now()])).rows;
  due.sort((a, b) => a.send_at - b.send_at);
  for (const s of due) {
    if (!(await getMember(s.chat_id, s.sender_id))) continue;
    const u = (await db.query('SELECT banned FROM users WHERE id=$1', [s.sender_id])).rows[0];
    if (!u || u.banned) continue;
    const ttl = ((await db.query('SELECT ttl FROM chats WHERE id=$1', [s.chat_id])).rows[0] || {}).ttl || 0;
    const t = now();
    const row = (await db.query(
      `INSERT INTO messages(chat_id,sender_id,client_id,iv,ct,kind,created_at,expires_at) VALUES ($1,$2,$3,$4,$5,'text',$6,$7)
       ON CONFLICT (chat_id,sender_id,client_id) DO NOTHING RETURNING *`,
      [s.chat_id, s.sender_id, s.client_id, s.iv, s.ct, t, ttl > 0 ? t + ttl * 1000 : null])).rows[0];
    if (row) pushTo(await memberIds(s.chat_id), { type: 'message', message: msgOut(row) });
  }
}

// Kullanıcıyı kimliğiyle getir (QR ile kişi ekleme). Görünürlük ayarına uyar.
app.get('/api/users/:id', requireAuth, rateLimit('userget', 60, 10 * 60 * 1000), ah(async (req, res) => {
  const u = (await db.query('SELECT * FROM users WHERE id=$1 AND verified', [req.params.id])).rows[0];
  if (!u || u.id === req.uid) return res.status(404).json({ error: 'not_found' });
  const peers = await extras.peerIds(req.uid);
  const allow = await extras.allowedBy(req.uid);
  res.json({ user: publicUser(extras.canView(req.uid, { id: u.id, visibility: u.visibility }, peers.has(u.id), allow) ? u : hidden(u)) });
}));

// Sabitle: sohbetin her üyesi tek bir mesaj sabitleyebilir; messageId=null sabitlemeyi kaldırır.
app.put('/api/chats/:id/pin', requireAuth, ah(async (req, res) => {
  const chatId = req.params.id;
  if (!(await getMember(chatId, req.uid))) return res.status(403).json({ error: 'forbidden' });
  const raw = (req.body || {}).messageId;
  let mid = null;
  if (raw !== null && raw !== undefined) {
    mid = parseInt(raw, 10);
    if (!(mid > 0)) return res.status(400).json({ error: 'invalid_value' });
    const m = (await db.query('SELECT deleted_at FROM messages WHERE id=$1 AND chat_id=$2', [mid, chatId])).rows[0];
    if (!m) return res.status(404).json({ error: 'not_found' });
    if (m.deleted_at) return res.status(409).json({ error: 'deleted' });
  }
  await db.query('UPDATE chats SET pinned_message_id=$1 WHERE id=$2', [mid, chatId]);
  pushTo(await memberIds(chatId), { type: 'pin', chatId, messageId: mid });
  res.json({ ok: true, messageId: mid });
}));

app.post('/api/chats/:id/read', requireAuth, ah(async (req, res) => {
  const chatId = req.params.id;
  if (!(await getMember(chatId, req.uid))) return res.status(403).json({ error: 'forbidden' });
  const upTo = parseInt((req.body || {}).upTo, 10);
  if (!(upTo > 0)) return res.status(400).json({ error: 'invalid_value' });
  const mx = (await db.query('SELECT COALESCE(MAX(id),0)::int AS m FROM messages WHERE chat_id=$1', [chatId])).rows[0].m;
  const val = Math.min(upTo, mx);
  await db.query('UPDATE chat_members SET last_read_id = GREATEST(last_read_id, $3) WHERE chat_id=$1 AND user_id=$2', [chatId, req.uid, val]);
  pushTo(await memberIds(chatId), { type: 'read', chatId, userId: req.uid, upTo: val });
  res.json({ ok: true });
}));

// ----- dosyalar (istemcide şifrelenmiş ikili veri) -----
app.post('/api/chats/:id/files', requireAuth, rateLimit('upload', 120, 10 * 60 * 1000),
  express.raw({ type: () => true, limit: MAX_FILE }),
  ah(async (req, res) => {
    const chatId = req.params.id;
    if (!(await getMember(chatId, req.uid))) return res.status(403).json({ error: 'forbidden' });
    const body = req.body;
    if (!Buffer.isBuffer(body) || body.length === 0) return res.status(400).json({ error: 'empty_file' });
    const sha = sha512hex(body);
    const claimed = String(req.headers['x-sha512'] || '').toLowerCase();
    if (claimed !== sha) return res.status(400).json({ error: 'sha512_mismatch' });
    const id = crypto.randomUUID();
    await db.query('INSERT INTO files(id,chat_id,uploader,sha512,size,data,created_at) VALUES ($1,$2,$3,$4,$5,$6,$7)',
      [id, chatId, req.uid, sha, body.length, body, now()]);
    res.status(201).json({ fileId: id, size: body.length, sha512: sha });
  }));

app.get('/api/files/:id', requireAuth, ah(async (req, res) => {
  const f = (await db.query('SELECT * FROM files WHERE id=$1', [req.params.id])).rows[0];
  if (!f || !(await getMember(f.chat_id, req.uid))) return res.status(404).json({ error: 'not_found' });
  res.setHeader('Content-Type', 'application/octet-stream');
  res.setHeader('X-Sha512', f.sha512);
  res.send(Buffer.from(f.data));
}));

// ----- v2.1 eklentileri -----
Object.assign(extras, require('./extras').mount({
  app, requireAuth, ah, rateLimit, cleanText, pushTo, getMember, memberIds, now, isHex128, checkPassword, session, sockets,
  bannedIds, officialId,
}));

require('./channels').mount({ app, requireAuth, ah, rateLimit, cleanText, pushTo, now, sockets });

// ----- hata yönetimi -----
app.use((req, res) => res.status(404).json({ error: 'not_found' }));
// eslint-disable-next-line no-unused-vars
app.use((err, req, res, next) => {
  if (err && err.type === 'entity.too.large') return res.status(413).json({ error: 'too_large' });
  if (err && err.type === 'entity.parse.failed') return res.status(400).json({ error: 'bad_json' });
  console.error('[hata]', err && err.stack ? err.stack : err);
  res.status(500).json({ error: 'server_error' });
});

// ---------- WebSocket ----------
async function announcePresence(uid, online) {
  try {
    const peers = (await db.query(
      `SELECT DISTINCT user_id FROM chat_members WHERE user_id<>$1 AND chat_id IN (SELECT chat_id FROM chat_members WHERE user_id=$1)`, [uid])).rows.map((x) => x.user_id);
    pushTo(peers, { type: 'presence', userId: uid, online });
  } catch (_) { /* yoksay */ }
}

// Arama sinyalleşmesi: yalnızca birebir sohbetin iki üyesi arasında röle. Medya sunucudan geçmez (WebRTC, uçtan uca DTLS-SRTP).
const CALL_KINDS = new Set(['invite', 'accept', 'reject', 'end', 'busy', 'offer', 'answer', 'ice', 'video']);
async function relayCall(ws, m) {
  if (!CALL_KINDS.has(m.kind) || typeof m.callId !== 'string' || m.callId.length > 64) return;
  if (m.data !== undefined && (typeof m.data !== 'string' || m.data.length > 40000)) return;
  const t = now();
  if (!ws.callWin || t - ws.callWin > 10000) { ws.callWin = t; ws.callCount = 0; }
  if (++ws.callCount > 200) return; // taşkınlık koruması
  const chat = (await db.query('SELECT type FROM chats WHERE id=$1', [m.chatId])).rows[0];
  if (!chat || chat.type !== 'direct' || !(await getMember(m.chatId, ws.uid))) return;
  const peers = (await memberIds(m.chatId)).filter((x) => x !== ws.uid);
  if (peers.length !== 1) return;
  const msg = { type: 'call', chatId: m.chatId, from: ws.uid, callId: m.callId, kind: m.kind, video: !!m.video, data: m.data || '' };
  const online = sockets.get(peers[0]);
  if (!online || online.size === 0) {
    if (m.kind === 'invite') ws.send(JSON.stringify({ type: 'call', chatId: m.chatId, from: peers[0], callId: m.callId, kind: 'unreachable', video: false, data: '' }));
    return;
  }
  pushTo(peers, msg);
}

const gcalls = require('./groupcalls')({ db, getMember, memberIds, pushTo, now });

function attachWs(server) {
  const wss = new WebSocketServer({ server, path: '/ws', maxPayload: 64 * 1024 });
  wss.on('connection', (ws) => {
    ws.isAlive = true;
    ws.uid = null;
    const authTimer = setTimeout(() => { if (!ws.uid) ws.close(4001, 'auth timeout'); }, 10000);
    ws.on('pong', () => { ws.isAlive = true; });
    ws.on('error', () => {});
    ws.on('message', async (raw) => {
      let m;
      try { m = JSON.parse(raw.toString()); } catch (_) { return; }
      if (!m || typeof m !== 'object') return;
      try {
        if (!ws.uid) {
          if (m.type !== 'auth') return;
          const p = verify(m.token);
          const ok = p && p.typ === 'access' && !bannedIds.has(p.uid) && (await db.query('SELECT 1 FROM users WHERE id=$1 AND verified', [p.uid])).rows.length;
          if (!ok) { ws.send('{"type":"auth_error"}'); ws.close(4003, 'bad token'); return; }
          ws.uid = p.uid;
          clearTimeout(authTimer);
          let set = sockets.get(ws.uid);
          if (!set) { set = new Set(); sockets.set(ws.uid, set); }
          set.add(ws);
          ws.send('{"type":"ready"}');
          if (set.size === 1) announcePresence(ws.uid, true);
          return;
        }
        if (m.type === 'typing' && typeof m.chatId === 'string') {
          if (await getMember(m.chatId, ws.uid)) {
            pushTo((await memberIds(m.chatId)).filter((x) => x !== ws.uid), { type: 'typing', chatId: m.chatId, userId: ws.uid });
          }
        } else if (m.type === 'call' && typeof m.chatId === 'string') {
          await relayCall(ws, m);
        } else if (m.type === 'gcall') {
          await gcalls.handle(ws, m);
        } else if (m.type === 'ping') {
          ws.send('{"type":"pong"}');
        }
      } catch (e) { console.error('[ws]', e.message); }
    });
    ws.on('close', () => {
      clearTimeout(authTimer);
      if (!ws.uid) return;
      gcalls.drop(ws);
      const set = sockets.get(ws.uid);
      if (set) {
        set.delete(ws);
        if (set.size === 0) { sockets.delete(ws.uid); announcePresence(ws.uid, false); }
      }
    });
  });
  const beat = setInterval(() => {
    for (const ws of wss.clients) {
      if (!ws.isAlive) { ws.terminate(); continue; }
      ws.isAlive = false;
      try { ws.ping(); } catch (_) { /* yoksay */ }
    }
  }, 25000);
  beat.unref();
  return wss;
}

// ---------- başlatma ----------
async function start({ port = process.env.PORT || 3000 } = {}) {
  await db.init();
  bannedIds.clear();
  for (const r of (await db.query('SELECT id FROM users WHERE banned')).rows) bannedIds.add(r.id);
  const server = http.createServer(app);
  const wss = attachWs(server);
  const sweep = setInterval(() => {
    const t = now();
    db.query('DELETE FROM email_codes WHERE expires_at < $1', [t - 3600e3]).catch(() => {});
    db.query('DELETE FROM users WHERE verified=FALSE AND created_at < $1', [t - 24 * 3600e3]).catch(() => {});
  }, 3600e3);
  sweep.unref();
  const expire = setInterval(async () => {
    sendDueScheduled().catch((e) => console.error('scheduled', e.message));
    try {
      const rows = (await db.query('DELETE FROM messages WHERE expires_at IS NOT NULL AND expires_at <= $1 RETURNING id, chat_id', [now()])).rows;
      const by = {};
      for (const r of rows) (by[r.chat_id] = by[r.chat_id] || []).push(r.id);
      for (const [chatId, ids] of Object.entries(by)) pushTo(await memberIds(chatId), { type: 'messages_expired', chatId, ids });
    } catch (_) { /* sonraki turda yeniden denenir */ }
  }, parseInt(process.env.EXPIRE_SWEEP_MS, 10) || 20000);
  expire.unref();
  await new Promise((resolve) => server.listen(port, resolve));
  return {
    server, port: server.address().port,
    close: async () => {
      clearInterval(sweep);
      clearInterval(expire);
      for (const ws of wss.clients) ws.terminate();
      await new Promise((r) => wss.close(r));
      await new Promise((r) => server.close(r));
      sockets.clear();
      await db.close();
    },
  };
}

module.exports = { start, app };

if (require.main === module) {
  start().then((s) => console.log(`VatsaBun sunucusu ${s.port} portunda çalışıyor (veritabanı: ${db.kind})`)).catch((e) => {
    console.error('Başlatılamadı:', e);
    process.exit(1);
  });
}
