'use strict';
process.env.MAIL_MODE = 'memory';
process.env.SMS_MODE = 'memory';
process.env.RATE_LIMIT_DISABLED = '1';
process.env.EXPIRE_SWEEP_MS = '300';
process.env.JWT_SECRET = 'test-secret';
if (process.env.TEST_DATABASE_URL) process.env.DATABASE_URL = process.env.TEST_DATABASE_URL; else delete process.env.DATABASE_URL;

const test = require('node:test');
const assert = require('node:assert/strict');
const { randomBytes } = require('node:crypto');
const WebSocket = require('ws');
const { start } = require('../src/index');
const { testInbox } = require('../src/mail');
const smsBox = require('../src/sms').testInbox;
const P = require('./protocol');

let srv; let base;
const api = async (method, path, { token, body, raw, headers } = {}) => {
  const h = { ...(headers || {}) };
  if (token) h.authorization = `Bearer ${token}`;
  let payload;
  if (raw) payload = raw; else if (body !== undefined) { h['content-type'] = 'application/json'; payload = JSON.stringify(body); }
  const r = await fetch(base + path, { method, headers: h, body: payload });
  const buf = Buffer.from(await r.arrayBuffer());
  let json = null; try { json = JSON.parse(buf.toString()); } catch (_) { /* ikili */ }
  return { status: r.status, json, buf, headers: r.headers };
};

// Bir kullanıcı: kayıt + doğrulama (istemci tarafı anahtar üretimiyle)
async function signup(email, password, name, phone) {
  const id = await P.generateIdentity();
  const body = {
    email, name, phone, password: await P.authSecret(email, password),
    publicKey: P.b64(id.pub), encPrivateKey: await P.wrapPrivateKey(password, id.priv),
  };
  const r = await api('POST', '/api/auth/register', { body });
  assert.equal(r.status, 200, JSON.stringify(r.json));
  const v = await api('POST', '/api/auth/verify', { body: { email, code: testInbox.get(email) } });
  assert.equal(v.status, 200, JSON.stringify(v.json));
  return { email, password, id, token: v.json.token, user: v.json.user };
}

// Birebir sohbet açar (anahtarı istemci üretir, iki tarafa sarar)
async function openDirect(a, b) {
  const chatKey = new Uint8Array(randomBytes(32));
  const body = {
    type: 'direct',
    myWrappedKey: await P.wrapChatKey(a.id.priv, a.id.pub, chatKey),
    members: [{ userId: b.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, b.id.pub, chatKey) }],
  };
  const r = await api('POST', '/api/chats', { token: a.token, body });
  return { r, chatKey };
}

const send = async (u, chatId, chatKey, obj, kind = 'text', clientId = P.b64(randomBytes(8))) => {
  const m = await P.encryptMessage(chatKey, chatId, u.user.id, obj);
  return api('POST', `/api/chats/${chatId}/messages`, { token: u.token, body: { ...m, kind, clientId } });
};

function wsConnect(token) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(base.replace('http', 'ws') + '/ws');
    ws.events = [];
    ws.on('message', (d) => ws.events.push(JSON.parse(d.toString())));
    ws.on('open', () => ws.send(JSON.stringify({ type: 'auth', token })));
    ws.on('error', reject);
    const t = setInterval(() => { if (ws.events.some((e) => e.type === 'ready')) { clearInterval(t); resolve(ws); } }, 10);
  });
}
const waitFor = async (ws, pred, ms = 3000) => {
  const end = Date.now() + ms;
  while (Date.now() < end) { const e = ws.events.find(pred); if (e) return e; await new Promise((r) => setTimeout(r, 15)); }
  throw new Error('olay gelmedi: ' + JSON.stringify(ws.events));
};

test.before(async () => { srv = await start({ port: 0 }); base = `http://127.0.0.1:${srv.port}`; });
test.after(async () => { await srv.close(); });

test('kayıt: e-posta zorunlu, telefon isteğe bağlı, doğrulama kodu, yanlış kod sınırı', async () => {
  const email = 'ayse@example.com';
  const id = await P.generateIdentity();
  const base0 = { email, name: 'Ayşe', password: await P.authSecret(email, 'sifre123'), publicKey: P.b64(id.pub), encPrivateKey: await P.wrapPrivateKey('sifre123', id.priv) };
  assert.equal((await api('POST', '/api/auth/register', { body: { ...base0, email: 'bozuk' } })).json.error, 'invalid_email');
  assert.equal((await api('POST', '/api/auth/register', { body: { ...base0, password: 'kisa' } })).json.error, 'invalid_password');
  assert.equal((await api('POST', '/api/auth/register', { body: { ...base0, phone: 'abc' } })).json.error, 'invalid_phone');
  // telefon yok -> sorun yok
  assert.equal((await api('POST', '/api/auth/register', { body: base0 })).status, 200);
  // doğrulanmadan giriş yapılamaz
  assert.equal((await api('POST', '/api/auth/login', { body: { email, password: base0.password } })).json.error, 'not_verified');
  // yanlış kod 5 kez, sonra doğru kod bile kilitli
  for (let i = 0; i < 5; i++) assert.equal((await api('POST', '/api/auth/verify', { body: { email, code: '000000' === testInbox.get(email) ? '111111' : '000000' } })).json.error, 'invalid_code');
  assert.equal((await api('POST', '/api/auth/verify', { body: { email, code: testInbox.get(email) } })).json.error, 'too_many_attempts');
  // yeniden kod iste (bekleme süresi var)
  assert.equal((await api('POST', '/api/auth/resend', { body: { email } })).json.error, 'too_soon');
});

test('giriş: yeni cihazda özel anahtar parolayla geri açılır, yanlış parola reddedilir', async () => {
  const u = await signup('can@example.com', 'gizliParola!', 'Can', '+90 555 111 22 33');
  assert.equal(u.user.phone, '+905551112233');
  const bad = await api('POST', '/api/auth/login', { body: { email: 'can@example.com', password: await P.authSecret('can@example.com', 'yanlis') } });
  assert.equal(bad.status, 401);
  const ok = await api('POST', '/api/auth/login', { body: { email: 'CAN@example.com ', password: await P.authSecret('can@example.com', 'gizliParola!') } });
  assert.equal(ok.status, 200);
  const priv = await P.unwrapPrivateKey('gizliParola!', ok.json.encPrivateKey);
  assert.deepEqual(Buffer.from(priv), Buffer.from(u.id.priv));
  await assert.rejects(() => P.unwrapPrivateKey('yanlis', ok.json.encPrivateKey));
  // aynı e-posta ikinci kez alınamaz
  const id2 = await P.generateIdentity();
  const dup = await api('POST', '/api/auth/register', { body: { email: 'can@example.com', name: 'X', password: await P.authSecret('can@example.com', 'x'), publicKey: P.b64(id2.pub), encPrivateKey: 'x'.repeat(20) } });
  assert.equal(dup.json.error, 'email_taken');
  // telefon başkasında
  const id3 = await P.generateIdentity();
  const dupPhone = await api('POST', '/api/auth/register', { body: { email: 'baska@example.com', name: 'Y', phone: '+905551112233', password: await P.authSecret('baska@example.com', 'x'), publicKey: P.b64(id3.pub), encPrivateKey: 'x'.repeat(20) } });
  assert.equal(dupPhone.json.error, 'phone_taken');
});

test('yetkisiz istek ve arama: yalnız tam e-posta veya telefonla bulunur', async () => {
  assert.equal((await api('GET', '/api/chats')).status, 401);
  assert.equal((await api('GET', '/api/chats', { token: 'sahte.token' })).status, 401);
  const a = await signup('ara1@example.com', 'p1', 'Ara Bir');
  const b = await signup('ara2@example.com', 'p2', 'Ara İki', '05321234567');
  const byMail = await api('GET', '/api/users/search?q=ARA2@example.com', { token: a.token });
  assert.equal(byMail.json.users.length, 1);
  assert.equal(byMail.json.users[0].id, b.user.id);
  assert.equal(byMail.json.users[0].email, undefined); // e-posta sızmaz
  assert.equal((await api('GET', '/api/users/search?q=05321234567', { token: a.token })).json.users[0].id, b.user.id);
  assert.equal((await api('GET', '/api/users/search?q=Ara', { token: a.token })).json.users.length, 0);
  assert.equal((await api('GET', '/api/users/search?q=ara1@example.com', { token: a.token })).json.users.length, 0); // kendini bulmaz
});

test('birebir sohbet: uçtan uca şifreli mesaj, tekrar gönderim, gerçek zamanlı iletim, okundu', async () => {
  const a = await signup('alice@example.com', 'a-pass', 'Alice');
  const b = await signup('bob@example.com', 'b-pass', 'Bob');
  const wsB = await wsConnect(b.token);
  const { r, chatKey } = await openDirect(a, b);
  assert.equal(r.status, 201);
  const chatId = r.json.chatId;
  assert.equal((await openDirect(b, a)).r.json.chatId, chatId); // aynı çift = aynı sohbet
  await waitFor(wsB, (e) => e.type === 'chat_updated' && e.chatId === chatId);

  const s1 = await send(a, chatId, chatKey, { t: 'text', text: 'Selam Bob 👋' }, 'text', 'cid-1');
  assert.equal(s1.status, 201);
  const dupe = await send(a, chatId, chatKey, { t: 'text', text: 'Selam Bob 👋' }, 'text', 'cid-1');
  assert.equal(dupe.status, 200);
  assert.equal(dupe.json.message.id, s1.json.message.id); // yeniden denemede çift kayıt yok
  const ev = await waitFor(wsB, (e) => e.type === 'message');
  assert.equal(ev.message.id, s1.json.message.id);

  // Bob: sohbetleri çek, anahtarı aç, mesajı çöz
  const list = (await api('GET', '/api/chats', { token: b.token })).json.chats;
  assert.equal(list.length, 1);
  assert.equal(list[0].unread, 1);
  const wrapper = list[0].members.find((m) => m.id === list[0].wrappedBy);
  const bobKey = await P.unwrapChatKey(b.id.priv, P.unb64(wrapper.publicKey), list[0].wrappedKey);
  assert.deepEqual(Buffer.from(bobKey), Buffer.from(chatKey));
  const msgs = (await api('GET', `/api/chats/${chatId}/messages`, { token: b.token })).json.messages;
  assert.equal(msgs.length, 1);
  assert.deepEqual(await P.decryptMessage(bobKey, chatId, a.user.id, msgs[0]), { t: 'text', text: 'Selam Bob 👋' });
  // sunucu düz metni asla tutmaz
  assert.ok(!Buffer.from(msgs[0].ct, 'base64').toString('utf8').includes('Selam'));
  // başka gönderici / başka sohbet kimliğiyle çözme başarısız (AAD bağlama)
  await assert.rejects(() => P.decryptMessage(bobKey, chatId, b.user.id, msgs[0]));
  await assert.rejects(() => P.decryptMessage(bobKey, 'baska-sohbet', a.user.id, msgs[0]));

  // okundu bilgisi
  const wsA = await wsConnect(a.token);
  assert.equal((await api('POST', `/api/chats/${chatId}/read`, { token: b.token, body: { upTo: msgs[0].id } })).status, 200);
  const rd = await waitFor(wsA, (e) => e.type === 'read');
  assert.equal(rd.userId, b.user.id); assert.equal(rd.upTo, msgs[0].id);
  assert.equal((await api('GET', '/api/chats', { token: b.token })).json.chats[0].unread, 0);

  // yazıyor... ve çevrimiçi bilgisi
  wsB.send(JSON.stringify({ type: 'typing', chatId }));
  assert.equal((await waitFor(wsA, (e) => e.type === 'typing')).userId, b.user.id);
  const ca = (await api('GET', '/api/chats', { token: a.token })).json.chats[0];
  assert.equal(ca.members.find((m) => m.id === b.user.id).online, true);
  wsB.close();
  assert.equal((await waitFor(wsA, (e) => e.type === 'presence' && e.userId === b.user.id && e.online === false)).online, false);
  wsA.close();
});

test('üye olmayan sohbete erişemez (mesaj, yazma, dosya, okundu)', async () => {
  const a = await signup('x1@example.com', 'p', 'X1');
  const b = await signup('x2@example.com', 'p', 'X2');
  const e = await signup('eve@example.com', 'p', 'Eve');
  const { r, chatKey } = await openDirect(a, b);
  const chatId = r.json.chatId;
  assert.equal((await api('GET', `/api/chats/${chatId}/messages`, { token: e.token })).status, 403);
  assert.equal((await send(e, chatId, chatKey, { t: 'text', text: 'x' })).status, 403);
  assert.equal((await api('POST', `/api/chats/${chatId}/read`, { token: e.token, body: { upTo: 1 } })).status, 403);
  const blob = new Uint8Array(randomBytes(64));
  assert.equal((await api('POST', `/api/chats/${chatId}/files`, { token: e.token, raw: blob, headers: { 'x-sha512': P.sha512hex(blob), 'content-type': 'application/octet-stream' } })).status, 403);
  assert.equal((await api('GET', '/api/chats', { token: e.token })).json.chats.length, 0);
});

test('dosya: şifreli yükleme, SHA-512 doğrulama, indirme ve çözme', async () => {
  const a = await signup('f1@example.com', 'p', 'F1');
  const b = await signup('f2@example.com', 'p', 'F2');
  const e = await signup('f3@example.com', 'p', 'F3');
  const { r, chatKey } = await openDirect(a, b);
  const chatId = r.json.chatId;
  const original = new Uint8Array(randomBytes(300000));
  const blob = await P.encryptFile(chatKey, chatId, original);
  const sha = P.sha512hex(blob);
  const hdr = { 'content-type': 'application/octet-stream' };
  // yanlış özet reddedilir
  assert.equal((await api('POST', `/api/chats/${chatId}/files`, { token: a.token, raw: blob, headers: { ...hdr, 'x-sha512': '0'.repeat(128) } })).json.error, 'sha512_mismatch');
  const up = await api('POST', `/api/chats/${chatId}/files`, { token: a.token, raw: blob, headers: { ...hdr, 'x-sha512': sha } });
  assert.equal(up.status, 201);
  assert.equal(up.json.sha512, sha);
  const meta = { t: 'file', id: up.json.fileId, name: 'foto.jpg', mime: 'image/jpeg', size: original.length, sha };
  assert.equal((await send(a, chatId, chatKey, meta, 'file')).status, 201);

  const down = await api('GET', `/api/files/${up.json.fileId}`, { token: b.token });
  assert.equal(down.status, 200);
  assert.equal(down.headers.get('x-sha512'), sha);
  assert.equal(P.sha512hex(down.buf), sha);
  assert.deepEqual(Buffer.from(await P.decryptFile(chatKey, chatId, new Uint8Array(down.buf))), Buffer.from(original));
  assert.equal((await api('GET', `/api/files/${up.json.fileId}`, { token: e.token })).status, 404); // üye değil
  // bozulmuş veri çözülemez
  const bad = new Uint8Array(down.buf); bad[100] ^= 1;
  await assert.rejects(() => P.decryptFile(chatKey, chatId, bad));
});

test('grup: oluşturma, üye ekleme/çıkarma, yönetici yetkisi, ayrılma', async () => {
  const a = await signup('g1@example.com', 'p', 'G1');
  const b = await signup('g2@example.com', 'p', 'G2');
  const c = await signup('g3@example.com', 'p', 'G3');
  const d = await signup('g4@example.com', 'p', 'G4');
  const chatKey = new Uint8Array(randomBytes(32));
  const body = {
    type: 'group', name: 'Cuma Akşamı',
    myWrappedKey: await P.wrapChatKey(a.id.priv, a.id.pub, chatKey),
    members: [
      { userId: b.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, b.id.pub, chatKey) },
      { userId: c.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, c.id.pub, chatKey) },
    ],
  };
  assert.equal((await api('POST', '/api/chats', { token: a.token, body: { ...body, name: '' } })).json.error, 'invalid_name');
  const cr = await api('POST', '/api/chats', { token: a.token, body });
  assert.equal(cr.status, 201);
  const chatId = cr.json.chatId;

  // C gruba yazar, B çözer
  assert.equal((await send(c, chatId, chatKey, { t: 'text', text: 'Herkese merhaba' })).status, 201);
  const lb = (await api('GET', '/api/chats', { token: b.token })).json.chats[0];
  assert.equal(lb.wrappedByPublicKey, P.b64(a.id.pub));
  assert.equal(lb.name, 'Cuma Akşamı'); assert.equal(lb.members.length, 3);
  const kb = await P.unwrapChatKey(b.id.priv, P.unb64(lb.members.find((m) => m.id === lb.wrappedBy).publicKey), lb.wrappedKey);
  const m1 = (await api('GET', `/api/chats/${chatId}/messages`, { token: b.token })).json.messages[0];
  assert.equal((await P.decryptMessage(kb, chatId, c.user.id, m1)).text, 'Herkese merhaba');

  // yönetici olmayan üye ekleyemez / ad değiştiremez
  const addBody = { userId: d.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, d.id.pub, chatKey) };
  assert.equal((await api('POST', `/api/chats/${chatId}/members`, { token: b.token, body: addBody })).status, 403);
  assert.equal((await api('PUT', `/api/chats/${chatId}`, { token: b.token, body: { name: 'Hack' } })).status, 403);
  // yönetici ekler: D geçmiş mesajları da çözebilir (aynı sohbet anahtarı)
  assert.equal((await api('POST', `/api/chats/${chatId}/members`, { token: a.token, body: addBody })).status, 200);
  const ld = (await api('GET', '/api/chats', { token: d.token })).json.chats[0];
  assert.equal(ld.wrappedBy, a.user.id);
  const kd = await P.unwrapChatKey(d.id.priv, a.id.pub, ld.wrappedKey);
  const m2 = (await api('GET', `/api/chats/${chatId}/messages`, { token: d.token })).json.messages[0];
  assert.equal((await P.decryptMessage(kd, chatId, c.user.id, m2)).text, 'Herkese merhaba');
  assert.equal((await api('PUT', `/api/chats/${chatId}`, { token: a.token, body: { name: 'Cumartesi' } })).status, 200);

  // C'yi çıkar: artık mesajları göremez
  assert.equal((await api('DELETE', `/api/chats/${chatId}/members/${c.user.id}`, { token: b.token })).status, 403);
  assert.equal((await api('DELETE', `/api/chats/${chatId}/members/${c.user.id}`, { token: a.token })).status, 200);
  assert.equal((await api('GET', `/api/chats/${chatId}/messages`, { token: c.token })).status, 403);
  // tek yönetici ayrılırsa yetki en eski üyeye geçer
  assert.equal((await api('DELETE', `/api/chats/${chatId}/members/me`, { token: a.token })).status, 200);
  const after = (await api('GET', '/api/chats', { token: b.token })).json.chats[0];
  assert.equal(after.members.length, 2);
  assert.ok(after.members.some((m) => m.role === 'admin'));
  assert.equal(after.name, 'Cumartesi');
});

test('profil güncelleme (telefon ekle/kaldır) ve hesap silme', async () => {
  const a = await signup('p1@example.com', 'p-asıl', 'P1');
  const upd = await api('PUT', '/api/me', { token: a.token, body: { name: 'Yeni Ad', about: 'Müsait', phone: '+90 532 000 00 01' } });
  assert.equal(upd.json.name, 'Yeni Ad'); assert.equal(upd.json.phone, '+905320000001');
  assert.equal((await api('PUT', '/api/me', { token: a.token, body: { phone: '' } })).json.phone, null);
  assert.equal((await api('DELETE', '/api/me', { token: a.token, body: { password: '0'.repeat(128) } })).status, 401);
  assert.equal((await api('DELETE', '/api/me', { token: a.token, body: { password: await P.authSecret('p1@example.com', 'p-asıl') } })).status, 200);
  assert.equal((await api('GET', '/api/me', { token: a.token })).status, 401);
});

test('çok büyük gövde ve bozuk JSON güvenli şekilde reddedilir', async () => {
  const a = await signup('big@example.com', 'p', 'Big');
  const r = await fetch(base + '/api/auth/login', { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{bozuk' });
  assert.equal(r.status, 400);
  const huge = await api('POST', '/api/auth/login', { body: { email: 'a'.repeat(400000) } });
  assert.equal(huge.status, 413);
  assert.equal((await api('GET', '/healthz')).json.ok, true);
  assert.ok(a.token);
});

test('G5B katmanı: gidiş-dönüş, büyük/Türkçe metin, bozulma reddi', async () => {
  const P = require('./protocol');
  for (const t of ['', 'a', 'Türkçe çğıöşü 🚀 '.repeat(300)]) {
    assert.equal(P.g5bUnpack(P.g5bPack(Buffer.from(t))).toString(), t);
  }
  const p = P.g5bPack(Buffer.from('gizli'));
  assert.equal(p.length % 8, 0);
  const bad = Buffer.from(p); bad[70] ^= 1;
  assert.throws(() => P.g5bUnpack(bad));
  // tekrarlı metin sıkışır: bit metni yine de 8x'ten küçük kalır
  assert.ok(P.g5bPack(Buffer.from('x'.repeat(3000))).length < 3000 * 2);
});

test('mesaj düzenle, sil, sabitle, yanıt (yanıt şifreli yükün içinde)', async () => {
  const a = await signup('edit-a@example.com', 'parola-A-123', 'Ayşe');
  const b = await signup('edit-b@example.com', 'parola-B-123', 'Bora');
  const { r, chatKey } = await openDirect(a, b);
  const chatId = r.json.chatId;
  const wb = await wsConnect(b.token);
  const m1 = (await send(a, chatId, chatKey, { t: 'text', text: 'ilk' })).json.message;
  const m2 = (await send(b, chatId, chatKey, { t: 'text', text: 'cevap', re: { id: m1.id, who: a.user.id, text: 'ilk' } })).json.message;
  assert.equal((await P.decryptMessage(chatKey, chatId, b.user.id, m2)).re.id, m1.id);

  // düzenleme: yalnız gönderen
  const enc = await P.encryptMessage(chatKey, chatId, a.user.id, { t: 'text', text: 'düzeltildi' });
  const evt = waitFor(wb, (e) => e.type === 'message_edit');
  const ok = await api('PUT', `/api/chats/${chatId}/messages/${m1.id}`, { token: a.token, body: enc });
  assert.equal(ok.status, 200);
  assert.ok(ok.json.message.editedAt);
  assert.equal((await P.decryptMessage(chatKey, chatId, a.user.id, (await evt).message)).text, 'düzeltildi');
  const bad = await api('PUT', `/api/chats/${chatId}/messages/${m1.id}`, { token: b.token, body: enc });
  assert.equal(bad.status, 403);
  const encB = await P.encryptMessage(chatKey, chatId, a.user.id, { t: 'file', id: 'x' });
  const file = (await send(a, chatId, chatKey, { t: 'file', id: 'x', name: 'a.m4a', mime: 'audio/mp4', size: 1, sha: 'x' }, 'file')).json.message;
  assert.equal((await api('PUT', `/api/chats/${chatId}/messages/${file.id}`, { token: a.token, body: encB })).status, 400);

  // sabitleme: her üye; sohbet listesinde görünür
  const pe = waitFor(wb, (e) => e.type === 'pin');
  assert.equal((await api('PUT', `/api/chats/${chatId}/pin`, { token: a.token, body: { messageId: m1.id } })).status, 200);
  assert.equal((await pe).messageId, m1.id);
  let list = (await api('GET', '/api/chats', { token: b.token })).json.chats.find((c) => c.id === chatId);
  assert.equal(list.pinnedMessageId, m1.id);
  assert.equal((await api('PUT', `/api/chats/${chatId}/pin`, { token: b.token, body: { messageId: 999999 } })).status, 404);

  // silme: yalnız gönderen; içerik boşalır; sabit kalkar
  assert.equal((await api('DELETE', `/api/chats/${chatId}/messages/${m1.id}`, { token: b.token })).status, 403);
  const de = waitFor(wb, (e) => e.type === 'message_delete');
  const pe2 = waitFor(wb, (e) => e.type === 'pin' && e.messageId === null);
  assert.equal((await api('DELETE', `/api/chats/${chatId}/messages/${m1.id}`, { token: a.token })).status, 200);
  const dm = (await de).message;
  assert.ok(dm.deletedAt); assert.equal(dm.ct, '');
  await pe2;
  list = (await api('GET', '/api/chats', { token: b.token })).json.chats.find((c) => c.id === chatId);
  assert.equal(list.pinnedMessageId, null);
  const hist = (await api('GET', `/api/chats/${chatId}/messages`, { token: b.token })).json.messages.find((m) => m.id === m1.id);
  assert.ok(hist.deletedAt);
  assert.equal((await api('PUT', `/api/chats/${chatId}/messages/${m1.id}`, { token: a.token, body: enc })).status, 409);
  wb.close();
});

test('telefonla giriş araması ve hesap kurtarma (kurtarma anahtarıyla / kimlik sıfırlama)', async () => {
  const a = await signup('rec-a@example.com', 'eskiparola1', 'Rec A', '+905551110000');
  const b = await signup('rec-b@example.com', 'parolaB123', 'Rec B', null);

  // telefon -> e-posta araması
  assert.equal((await api('POST', '/api/auth/lookup', { body: { phone: '0 555 111 0000' } })).status, 401);
  const lk = await api('POST', '/api/auth/lookup', { body: { phone: '+905551110000' } });
  assert.equal(lk.status, 200); assert.equal(lk.json.email, 'rec-a@example.com');
  assert.equal((await api('POST', '/api/auth/lookup', { body: { phone: '+905559999999' } })).status, 401);

  // kurtarma anahtarı yedeği
  const recKey = 'ABCDE-FGHJK-MNPQR-STVWX-YZ234';
  assert.equal((await api('PUT', '/api/me/recovery', { token: a.token, body: { recoveryBackup: 'x' } })).status, 400);
  const rb = await P.wrapPrivateKey(recKey, a.id.priv);
  assert.equal((await api('PUT', '/api/me/recovery', { token: a.token, body: { recoveryBackup: rb } })).status, 200);
  assert.equal((await api('GET', '/api/me', { token: a.token })).json.hasRecovery, true);

  // ortak bir sohbet
  const { r } = await openDirect(a, b);
  assert.equal(r.status, 201);

  // 1) kurtarma anahtarıyla: kimlik korunur, sohbetler kalır
  assert.equal((await api('POST', '/api/auth/recover/request', { body: { email: 'yok@example.com' } })).status, 200);
  assert.equal((await api('POST', '/api/auth/recover/request', { body: { email: a.email } })).status, 200);
  assert.equal((await api('POST', '/api/auth/recover/check', { body: { email: a.email, code: '000000' } })).status, 400);
  const ck = await api('POST', '/api/auth/recover/check', { body: { email: a.email, code: testInbox.get(a.email) } });
  assert.equal(ck.status, 200); assert.equal(ck.json.recoveryBackup, rb);
  const priv = await P.unwrapPrivateKey(recKey, ck.json.recoveryBackup);
  assert.deepEqual(Buffer.from(priv), Buffer.from(a.id.priv));
  const fin = await api('POST', '/api/auth/recover/finish', { body: {
    token: ck.json.token, password: await P.authSecret(a.email, 'yeniparola2'),
    encPrivateKey: await P.wrapPrivateKey('yeniparola2', priv) } });
  assert.equal(fin.status, 200, JSON.stringify(fin.json));
  // jeton tek kullanımlık, eski parola geçersiz, yenisi geçerli
  assert.equal((await api('POST', '/api/auth/recover/finish', { body: { token: ck.json.token, password: await P.authSecret(a.email, 'x12345678'), encPrivateKey: 'yyyyyyyyyyyy' } })).status, 401);
  assert.equal((await api('POST', '/api/auth/login', { body: { email: a.email, password: await P.authSecret(a.email, 'eskiparola1') } })).status, 401);
  const lg = await api('POST', '/api/auth/login', { body: { email: a.email, password: await P.authSecret(a.email, 'yeniparola2') } });
  assert.equal(lg.status, 200);
  assert.deepEqual(Buffer.from(await P.unwrapPrivateKey('yeniparola2', lg.json.encPrivateKey)), Buffer.from(a.id.priv));
  assert.equal((await api('GET', '/api/chats', { token: lg.json.token })).json.chats.length, 1);

  // 2) anahtarsız: kimlik sıfırlanır, sohbetlerden çıkarılır
  assert.equal((await api('POST', '/api/auth/recover/request', { body: { email: b.email } })).status, 200);
  const ck2 = await api('POST', '/api/auth/recover/check', { body: { email: b.email, code: testInbox.get(b.email) } });
  assert.equal(ck2.json.recoveryBackup, null);
  const nid = await P.generateIdentity();
  const f2 = await api('POST', '/api/auth/recover/finish', { body: {
    token: ck2.json.token, password: await P.authSecret(b.email, 'baskaparola9'),
    publicKey: P.b64(nid.pub), encPrivateKey: await P.wrapPrivateKey('baskaparola9', nid.priv) } });
  assert.equal(f2.status, 200, JSON.stringify(f2.json));
  assert.equal(f2.json.user.publicKey, P.b64(nid.pub));
  assert.equal((await api('GET', '/api/chats', { token: f2.json.token })).json.chats.length, 0);
});

test('arama sinyalleşmesi: yalnız birebir sohbet üyeleri, çevrimdışına ulaşılamadı, ICE listesi', async () => {
  const a = await signup('call-a@example.com', 'parolaA123', 'Çağrı A', null);
  const b = await signup('call-b@example.com', 'parolaB123', 'Çağrı B', null);
  const c = await signup('call-c@example.com', 'parolaC123', 'Çağrı C', null);
  const { r } = await openDirect(a, b);
  const chatId = r.json.chatId;

  const ice = await api('GET', '/api/calls/ice', { token: a.token });
  assert.equal(ice.status, 200); assert.ok(ice.json.iceServers[0].urls.length >= 1);
  assert.equal((await api('GET', '/api/calls/ice')).status, 401);

  // B çevrimdışı: davet ulaşılamadı döner
  const wa = await wsConnect(a.token);
  wa.send(JSON.stringify({ type: 'call', chatId, callId: 'c1', kind: 'invite', video: true }));
  assert.equal((await waitFor(wa, (e) => e.type === 'call' && e.kind === 'unreachable')).callId, 'c1');

  // B çevrimiçi: davet, teklif, cevap, ice, bitir röle edilir
  const wb = await wsConnect(b.token);
  wa.send(JSON.stringify({ type: 'call', chatId, callId: 'c2', kind: 'invite', video: true }));
  const inv = await waitFor(wb, (e) => e.type === 'call' && e.kind === 'invite');
  assert.equal(inv.from, a.user.id); assert.equal(inv.video, true); assert.equal(inv.callId, 'c2');
  wb.send(JSON.stringify({ type: 'call', chatId, callId: 'c2', kind: 'accept' }));
  await waitFor(wa, (e) => e.type === 'call' && e.kind === 'accept');
  wa.send(JSON.stringify({ type: 'call', chatId, callId: 'c2', kind: 'offer', data: 'v=0 sdp' }));
  assert.equal((await waitFor(wb, (e) => e.type === 'call' && e.kind === 'offer')).data, 'v=0 sdp');
  wb.send(JSON.stringify({ type: 'call', chatId, callId: 'c2', kind: 'end' }));
  await waitFor(wa, (e) => e.type === 'call' && e.kind === 'end');

  // üye olmayan araya giremez; geçersiz tür yok sayılır
  const wc = await wsConnect(c.token);
  wc.send(JSON.stringify({ type: 'call', chatId, callId: 'c3', kind: 'invite' }));
  wa.send(JSON.stringify({ type: 'call', chatId, callId: 'c4', kind: 'hack' }));
  await new Promise((r2) => setTimeout(r2, 250));
  assert.equal(wa.events.some((e) => e.callId === 'c3') || wb.events.some((e) => e.callId === 'c3' || e.callId === 'c4'), false);
  wa.close(); wb.close(); wc.close();
});

test('grup araması: katılma, eş listesi, hedefli sinyal, ayrılma, üye olmayan giremez', async () => {
  const a = await signup('g-a@example.com', 'parolaA123', 'Grup A', null);
  const b = await signup('g-b@example.com', 'parolaB123', 'Grup B', null);
  const c = await signup('g-c@example.com', 'parolaC123', 'Grup C', null);
  const x = await signup('g-x@example.com', 'parolaX123', 'Yabancı', null);
  const key = new Uint8Array(randomBytes(32));
  const r = await api('POST', '/api/chats', { token: a.token, body: {
    type: 'group', name: 'Arama grubu',
    myWrappedKey: await P.wrapChatKey(a.id.priv, a.id.pub, key),
    members: [
      { userId: b.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, b.id.pub, key) },
      { userId: c.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, c.id.pub, key) },
    ],
  } });
  assert.equal(r.status, 201, JSON.stringify(r.json));
  const chatId = r.json.chatId;
  const [wa, wb, wc, wx] = [await wsConnect(a.token), await wsConnect(b.token), await wsConnect(c.token), await wsConnect(x.token)];
  const g = (ws, kind, extra = {}) => ws.send(JSON.stringify({ type: 'gcall', chatId, callId: 'g1', kind, ...extra }));
  const got = (ws, kind, from) => waitFor(ws, (e) => e.type === 'gcall' && e.kind === kind && (!from || e.from === from));

  g(wa, 'join', { video: true });
  assert.deepEqual(JSON.parse((await got(wa, 'peers')).data), []);
  assert.equal((await got(wb, 'ring')).from, a.user.id);
  await got(wc, 'ring');

  // ikinci katılan: oda kimliği ve ilk üye döner
  g(wb, 'join', { callId: 'baska' });
  const peers = await got(wb, 'peers');
  assert.equal(peers.callId, 'g1'); assert.deepEqual(JSON.parse(peers.data), [a.user.id]);
  await got(wa, 'joined', b.user.id);

  g(wb, 'offer', { to: a.user.id, data: 'sdp-b' });
  assert.equal((await got(wa, 'offer', b.user.id)).data, 'sdp-b');
  g(wa, 'answer', { to: b.user.id, data: 'sdp-a' });
  assert.equal((await got(wb, 'answer', a.user.id)).data, 'sdp-a');

  g(wc, 'offer', { to: a.user.id, data: 'katilmadan' }); // odada değil: iletilmez
  g(wx, 'join');                                          // üye değil: alınmaz
  await new Promise((r2) => setTimeout(r2, 250));
  assert.equal(wa.events.some((e) => e.data === 'katilmadan'), false);
  assert.equal(wx.events.some((e) => e.type === 'gcall'), false);

  g(wb, 'leave');
  await got(wa, 'left', b.user.id);
  wa.close(); // son kişi düşünce arama biter
  await got(wc, 'ended');
  wb.close(); wc.close(); wx.close();
});

const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(40, 7)]);

test('profil/grup fotoğrafı ve gizlilik: herkes / kayıtlı kişiler / belirli kişiler', async () => {
  const a = await signup('pv-a@example.com', 'parolaA123', 'Pv A', null);
  const b = await signup('pv-b@example.com', 'parolaB123', 'Pv B', null);
  const c = await signup('pv-c@example.com', 'parolaC123', 'Pv C', null);
  assert.equal((await api('PUT', '/api/me/avatar', { token: a.token, raw: Buffer.from('not an image at all') })).json.error, 'invalid_image');
  const up = await api('PUT', '/api/me/avatar', { token: a.token, raw: JPEG });
  assert.equal(up.status, 200); assert.ok(up.json.avatarV > 0);
  await api('PUT', '/api/me', { token: a.token, body: { name: 'Pv A', about: 'merhaba' } });
  const { r } = await openDirect(a, b);
  assert.equal(r.status, 201);
  const view = async (u) => (await api('GET', '/api/chats', { token: u.token })).json.chats[0].members.find((m) => m.id === a.user.id);

  // herkes
  assert.equal((await view(b)).about, 'merhaba');
  assert.equal((await api('GET', `/api/avatars/user/${a.user.id}`, { token: b.token })).status, 200);
  // kayıtlı kişiler: ortak sohbeti olan B görür, olmayan C göremez
  assert.equal((await api('PUT', '/api/me/privacy', { token: a.token, body: { visibility: 'contacts', allow: [] } })).status, 200);
  assert.equal((await view(b)).about, 'merhaba');
  assert.equal((await api('GET', `/api/avatars/user/${a.user.id}`, { token: c.token })).status, 404);
  // belirli kişiler: yalnız seçilen
  assert.equal((await api('PUT', '/api/me/privacy', { token: a.token, body: { visibility: 'selected', allow: [c.user.id] } })).status, 200);
  const hiddenB = await view(b);
  assert.equal(hiddenB.about, ''); assert.equal(hiddenB.avatarV, 0);
  assert.equal((await api('GET', `/api/avatars/user/${a.user.id}`, { token: b.token })).status, 404);
  assert.equal((await api('GET', `/api/avatars/user/${a.user.id}`, { token: c.token })).status, 200);
  assert.equal((await api('GET', `/api/avatars/user/${a.user.id}`, { token: a.token })).status, 200);
  assert.equal((await api('PUT', '/api/me/privacy', { token: a.token, body: { visibility: 'bogus' } })).status, 400);
  assert.equal((await api('GET', '/api/me/privacy', { token: a.token })).json.allow[0].id, c.user.id);

  // grup fotoğrafı: yalnız yönetici; üyeler görür
  const key = new Uint8Array(randomBytes(32));
  const g = await api('POST', '/api/chats', { token: a.token, body: {
    type: 'group', name: 'Foto', myWrappedKey: await P.wrapChatKey(a.id.priv, a.id.pub, key),
    members: [{ userId: b.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, b.id.pub, key) }] } });
  const gid = g.json.chatId;
  assert.equal((await api('PUT', `/api/chats/${gid}/avatar`, { token: b.token, raw: JPEG })).status, 403);
  assert.equal((await api('PUT', `/api/chats/${gid}/avatar`, { token: a.token, raw: JPEG })).status, 200);
  assert.equal((await api('GET', `/api/avatars/chat/${gid}`, { token: b.token })).status, 200);
  assert.equal((await api('GET', `/api/avatars/chat/${gid}`, { token: c.token })).status, 404);
  const gl = (await api('GET', '/api/chats', { token: b.token })).json.chats.find((x) => x.id === gid);
  assert.ok(gl.avatarV > 0);
});

test('durumlar: 24 saatlik metin/foto, yalnız ortak sohbetliler ve görünürlük, görüntüleme listesi', async () => {
  const a = await signup('st-a@example.com', 'parolaA123', 'St A', null);
  const b = await signup('st-b@example.com', 'parolaB123', 'St B', null);
  const c = await signup('st-c@example.com', 'parolaC123', 'St C', null);
  await openDirect(a, b);
  assert.equal((await api('POST', '/api/statuses', { token: a.token, body: { text: '' } })).status, 400);
  const t = await api('POST', '/api/statuses', { token: a.token, body: { text: 'Günaydın', bg: '#112233' } });
  assert.equal(t.status, 201);
  const ph = await api('POST', '/api/statuses/photo', { token: a.token, raw: JPEG, headers: { 'x-caption': encodeURIComponent('Çay') } });
  assert.equal(ph.status, 201);
  assert.equal((await api('POST', '/api/statuses/photo', { token: a.token, raw: Buffer.from('x'.repeat(30)) })).status, 400);

  const lb = (await api('GET', '/api/statuses', { token: b.token })).json;
  assert.equal(lb.others.length, 1); assert.equal(lb.others[0].items.length, 2);
  assert.equal(lb.others[0].items[0].viewed, false);
  assert.equal((await api('GET', '/api/statuses', { token: c.token })).json.others.length, 0); // ortak sohbet yok
  assert.equal((await api('GET', `/api/statuses/${ph.json.id}/media`, { token: b.token })).status, 200);
  assert.equal((await api('GET', `/api/statuses/${ph.json.id}/media`, { token: c.token })).status, 404);

  assert.equal((await api('POST', `/api/statuses/${t.json.id}/view`, { token: b.token })).status, 200);
  const la = (await api('GET', '/api/statuses', { token: a.token })).json;
  assert.equal(la.mine.items.find((x) => x.id === t.json.id).views, 1);
  assert.equal((await api('GET', `/api/statuses/${t.json.id}/views`, { token: a.token })).json.views[0].id, b.user.id);
  assert.equal((await api('GET', `/api/statuses/${t.json.id}/views`, { token: b.token })).status, 404);

  // gizlilik: belirli kişiler (B yok) -> B göremez
  await api('PUT', '/api/me/privacy', { token: a.token, body: { visibility: 'selected', allow: [c.user.id] } });
  assert.equal((await api('GET', '/api/statuses', { token: b.token })).json.others.length, 0);
  // silme yalnız sahibi
  await api('DELETE', `/api/statuses/${t.json.id}`, { token: b.token });
  assert.equal((await api('GET', '/api/statuses', { token: a.token })).json.mine.items.length, 2);
  await api('DELETE', `/api/statuses/${t.json.id}`, { token: a.token });
  assert.equal((await api('GET', '/api/statuses', { token: a.token })).json.mine.items.length, 1);
});

test('2 ve 3 adımlı doğrulama: e-posta kodu, telefon varsa ikinci kod, SMS yoksa yalnız e-posta', async () => {
  const a = await signup('tf-a@example.com', 'parolaA123', 'Tf A', null);
  const secret = await P.authSecret('tf-a@example.com', 'parolaA123');
  assert.equal((await api('PUT', '/api/me/security', { token: a.token, body: { twoFactor: true, password: 'x'.repeat(128) } })).status, 401);
  assert.equal((await api('PUT', '/api/me/security', { token: a.token, body: { twoFactor: true, password: secret } })).json.twoFactor, true);

  // yalnız e-posta: 2 adım
  const l1 = await api('POST', '/api/auth/login', { body: { email: 'tf-a@example.com', password: secret } });
  assert.equal(l1.status, 202); assert.equal(l1.json.needsPhone, false); assert.equal(l1.json.token, undefined);
  const cid = l1.json.challengeId;
  assert.equal((await api('POST', '/api/auth/login/2fa', { body: { challengeId: cid, emailCode: '000000' } })).status, 400);
  const ok = await api('POST', '/api/auth/login/2fa', { body: { challengeId: cid, emailCode: testInbox.get('tf-a@example.com') } });
  assert.equal(ok.status, 200); assert.ok(ok.json.token); assert.ok(ok.json.encPrivateKey);
  assert.equal((await api('POST', '/api/auth/login/2fa', { body: { challengeId: cid, emailCode: testInbox.get('tf-a@example.com') } })).status, 400); // tek kullanımlık

  // telefon + SMS: 3 adım, iki farklı kod
  const b = await signup('tf-b@example.com', 'parolaB123', 'Tf B', '+905559998877');
  const sb = await P.authSecret('tf-b@example.com', 'parolaB123');
  await api('PUT', '/api/me/security', { token: b.token, body: { twoFactor: true, password: sb } });
  const l2 = await api('POST', '/api/auth/login', { body: { email: 'tf-b@example.com', password: sb } });
  assert.equal(l2.status, 202); assert.equal(l2.json.needsPhone, true);
  const em = testInbox.get('tf-b@example.com');
  const smsCode = /(\d{6})/.exec(smsBox.get('+905559998877'))[1];
  assert.notEqual(em, smsCode);
  assert.equal((await api('POST', '/api/auth/login/2fa', { body: { challengeId: l2.json.challengeId, emailCode: em } })).status, 400); // telefon kodu eksik
  const l3 = await api('POST', '/api/auth/login', { body: { email: 'tf-b@example.com', password: sb } });
  const em3 = testInbox.get('tf-b@example.com'); const sm3 = /(\d{6})/.exec(smsBox.get('+905559998877'))[1];
  assert.equal((await api('POST', '/api/auth/login/2fa', { body: { challengeId: l3.json.challengeId, emailCode: em3, phoneCode: sm3 } })).status, 200);

  // SMS servisi yok: numara olsa da yalnız e-posta kodu
  delete process.env.SMS_MODE;
  try {
    const l4 = await api('POST', '/api/auth/login', { body: { email: 'tf-b@example.com', password: sb } });
    assert.equal(l4.json.needsPhone, false); assert.equal(l4.json.phoneSkipped, true);
  } finally { process.env.SMS_MODE = 'memory'; }

  // kurtarma kodu numaraya da gider
  await api('POST', '/api/auth/recover/request', { body: { email: 'tf-b@example.com' } });
  assert.match(smsBox.get('+905559998877'), /\d{6}/);
});

test('topluluklar: duyuru grubu, gruplar, katılma isteği ve yönetici onayı', async () => {
  const a = await signup('cm-a@example.com', 'parolaA123', 'Cm A', null);
  const b = await signup('cm-b@example.com', 'parolaB123', 'Cm B', null);
  const mkGroup = async (u, name, others) => {
    const key = new Uint8Array(randomBytes(32));
    const r = await api('POST', '/api/chats', { token: u.token, body: {
      type: 'group', name, myWrappedKey: await P.wrapChatKey(u.id.priv, u.id.pub, key),
      members: await Promise.all(others.map(async (o) => ({ userId: o.user.id, wrappedKey: await P.wrapChatKey(u.id.priv, o.id.pub, key) }))) } });
    return { id: r.json.chatId, key };
  };
  const ann = await mkGroup(a, 'Site - Duyurular', [b]);
  const g1 = await mkGroup(a, 'Site Sohbet', []).catch(() => null);
  assert.equal(g1.id, undefined); // üye olmadan grup kurulamaz
  const g2 = await mkGroup(a, 'Site Sohbet', [b]);
  // b yeni bir grup kurup a'yı eklemez; b'nin grubuna a yönetici değil
  const bgroup = await mkGroup(b, 'B Grubu', [a]);

  assert.equal((await api('POST', '/api/communities', { token: b.token, body: { name: 'X', announceChatId: ann.id } })).status, 400); // admin değil
  const cm = await api('POST', '/api/communities', { token: a.token, body: { name: 'Site', description: 'Apartman', announceChatId: ann.id } });
  assert.equal(cm.status, 201);
  assert.equal((await api('POST', '/api/communities', { token: a.token, body: { name: 'Y', announceChatId: ann.id } })).status, 409);
  assert.equal((await api('POST', `/api/communities/${cm.json.id}/groups`, { token: a.token, body: { chatId: bgroup.id } })).status, 400); // grubun yöneticisi değil
  assert.equal((await api('POST', `/api/communities/${cm.json.id}/groups`, { token: b.token, body: { chatId: g2.id } })).status, 403);

  const c3 = await signup('cm-c@example.com', 'parolaC123', 'Cm C', null);
  const g4 = await mkGroup(a, 'Gizli Oda', [c3]);
  assert.equal((await api('POST', `/api/communities/${cm.json.id}/groups`, { token: a.token, body: { chatId: g4.id } })).status, 200);
  assert.equal((await api('POST', `/api/communities/${cm.json.id}/groups`, { token: a.token, body: { chatId: g2.id } })).status, 200);

  const list = (await api('GET', '/api/communities', { token: b.token })).json.communities;
  assert.equal(list.length, 1); assert.equal(list[0].role, 'member'); assert.equal(list[0].groups.length, 2);
  const gizli = list[0].groups.find((x) => x.chatId === g4.id);
  assert.equal(gizli.joined, false);
  assert.equal((await api('GET', '/api/communities', { token: c3.token })).json.communities.length, 0); // duyuru grubunda değil

  // b gizli odaya katılma isteği yollar; yönetici görür ve ekler
  assert.equal((await api('POST', `/api/communities/${cm.json.id}/groups/${g4.id}/request`, { token: b.token })).status, 200);
  assert.equal((await api('POST', `/api/communities/${cm.json.id}/groups/${bgroup.id}/request`, { token: b.token })).status, 404);
  const reqs = (await api('GET', '/api/communities/requests', { token: a.token })).json.requests;
  assert.equal(reqs.length, 1); assert.equal(reqs[0].userId, b.user.id); assert.ok(reqs[0].publicKey);
  assert.equal((await api('GET', '/api/communities/requests', { token: b.token })).json.requests.length, 0);
  const add = await api('POST', `/api/chats/${g4.id}/members`, { token: a.token, body: { userId: b.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, b.id.pub, g4.key) } });
  assert.equal(add.status, 200);
  assert.equal((await api('GET', '/api/communities/requests', { token: a.token })).json.requests.length, 0);
  assert.equal((await api('GET', '/api/communities', { token: b.token })).json.communities[0].groups.find((x) => x.chatId === g4.id).joined, true);

  assert.equal((await api('PUT', `/api/communities/${cm.json.id}`, { token: b.token, body: { name: 'Hack' } })).status, 403);
  assert.equal((await api('PUT', `/api/communities/${cm.json.id}`, { token: a.token, body: { name: 'Site 2' } })).status, 200);
  assert.equal((await api('DELETE', `/api/communities/${cm.json.id}/groups/${g2.id}`, { token: a.token })).status, 200);
  assert.equal((await api('DELETE', `/api/communities/${cm.json.id}`, { token: a.token })).status, 200);
  assert.equal((await api('GET', '/api/communities', { token: b.token })).json.communities.length, 0);
});

test('resmi hesap: rozet, gruplarda korumalı yönetici', async () => {
  const off = await signup('vatsabun.org@gmail.com', 'parolaO123', 'Vatsabun', null);
  const a = await signup('of-a@example.com', 'parolaA123', 'Of A', null);
  assert.equal(off.user.official, true); assert.equal(a.user.official, false);
  const key = new Uint8Array(randomBytes(32));
  const g = await api('POST', '/api/chats', { token: a.token, body: {
    type: 'group', name: 'Resmi', myWrappedKey: await P.wrapChatKey(a.id.priv, a.id.pub, key),
    members: [{ userId: off.user.id, wrappedKey: await P.wrapChatKey(a.id.priv, off.id.pub, key) }] } });
  const ch = (await api('GET', '/api/chats', { token: a.token })).json.chats.find((x) => x.id === g.json.chatId);
  const m = ch.members.find((x) => x.id === off.user.id);
  assert.equal(m.role, 'admin'); assert.equal(m.official, true);
  assert.equal((await api('DELETE', `/api/chats/${g.json.chatId}/members/${off.user.id}`, { token: a.token })).json.error, 'protected');
  assert.equal((await api('DELETE', `/api/chats/${g.json.chatId}/members/me`, { token: off.token })).status, 200);
});

test('tepkiler, ban ve toplu duyuru', async () => {
  const off = await signup('vatsabun.org@gmail.com', 'parolaO123', 'Vatsabun', null).catch(async () => {
    const secret = await P.authSecret('vatsabun.org@gmail.com', 'parolaO123');
    const r = await api('POST', '/api/auth/login', { body: { email: 'vatsabun.org@gmail.com', password: secret } });
    return { token: r.json.token, user: r.json.user };
  });
  const a = await signup('rx-a@example.com', 'parolaA123', 'Rx A', null);
  const b = await signup('rx-b@example.com', 'parolaB123', 'Rx B', null);
  const { r, chatId } = await openDirect(a, b);
  assert.equal(r.status, 201);
  const cid = chatId || r.json.chatId;
  const send = await api('POST', `/api/chats/${cid}/messages`, { token: a.token, body: { iv: 'AAAAAAAAAAAAAAAA', ct: 'AAAAAAAAAAAAAAAAAAAAAA==', clientId: 'rx1' } });
  const mid = send.json.message.id;
  assert.equal((await api('PUT', `/api/chats/${cid}/messages/${mid}/reaction`, { token: b.token, body: { emoji: 'x' } })).status, 400);
  assert.equal((await api('PUT', `/api/chats/${cid}/messages/${mid}/reaction`, { token: b.token, body: { emoji: '\u2764\ufe0f' } })).status, 200);
  assert.equal((await api('PUT', `/api/chats/${cid}/messages/${mid}/reaction`, { token: b.token, body: { emoji: '\ud83d\udc4d' } })).status, 200);
  let list = (await api('GET', `/api/chats/${cid}/messages`, { token: a.token })).json.messages;
  assert.deepEqual(list[0].reactions, [{ userId: b.user.id, emoji: '\ud83d\udc4d' }]);
  await api('PUT', `/api/chats/${cid}/messages/${mid}/reaction`, { token: b.token, body: { emoji: null } });
  list = (await api('GET', `/api/chats/${cid}/messages`, { token: a.token })).json.messages;
  assert.deepEqual(list[0].reactions, []);

  // yalnız resmi hesap banlayabilir / duyuru yapabilir
  assert.equal((await api('POST', '/api/admin/ban', { token: a.token, body: { userId: b.user.id } })).status, 403);
  assert.equal((await api('POST', '/api/admin/broadcast', { token: a.token, body: { text: 'x' } })).status, 403);
  assert.equal((await api('POST', '/api/admin/ban', { token: off.token, body: { userId: off.user.id } })).status, 400);
  const bc = await api('POST', '/api/admin/broadcast', { token: off.token, body: { text: 'Merhaba herkese' } });
  assert.equal(bc.status, 201); assert.ok(bc.json.recipients >= 3);
  assert.equal((await api('GET', '/api/broadcasts', { token: b.token })).json.broadcasts[0].text, 'Merhaba herkese');
  assert.equal((await api('POST', '/api/admin/ban', { token: off.token, body: { userId: b.user.id } })).status, 200);
  assert.equal((await api('GET', '/api/chats', { token: b.token })).status, 403);
  const sb = await P.authSecret('rx-b@example.com', 'parolaB123');
  assert.equal((await api('POST', '/api/auth/login', { body: { email: 'rx-b@example.com', password: sb } })).json.error, 'banned');
  assert.equal((await api('POST', '/api/admin/ban', { token: off.token, body: { userId: b.user.id, banned: false } })).status, 200);
  assert.equal((await api('GET', '/api/chats', { token: b.token })).status, 200);
});

test('kaybolan mesajlar, anket oyu ve kimlikle kullanıcı', async () => {
  const a = await signup('v24-a@example.com', 'parolaA123', 'V24 A', null);
  const b = await signup('v24-b@example.com', 'parolaB123', 'V24 B', null);
  const { r, chatKey } = await openDirect(a, b);
  const cid = r.json.chat ? r.json.chat.id : r.json.chatId;
  const mk = async (id) => (await send(a, cid, chatKey, { t: 'poll', q: 'x', o: ['a', 'b'] }, 'text', id)).json.message;
  // sınır dışı süre reddedilir
  assert.equal((await api('PUT', `/api/chats/${cid}/ttl`, { token: a.token, body: { seconds: 5 } })).status, 400);
  const m1 = await mk('p1');
  assert.equal(m1.expiresAt, null);
  // anket oyu
  assert.equal((await api('PUT', `/api/chats/${cid}/messages/${m1.id}/vote`, { token: b.token, body: { options: [1] } })).status, 200);
  assert.equal((await api('PUT', `/api/chats/${cid}/messages/${m1.id}/vote`, { token: b.token, body: { options: [100] } })).status, 400);
  let list = (await api('GET', `/api/chats/${cid}/messages`, { token: a.token })).json.messages;
  assert.deepEqual(list[0].votes, [{ userId: b.user.id, options: [1] }]);
  await api('PUT', `/api/chats/${cid}/messages/${m1.id}/vote`, { token: b.token, body: { options: [] } });
  list = (await api('GET', `/api/chats/${cid}/messages`, { token: a.token })).json.messages;
  assert.deepEqual(list[0].votes, []);
  // kaybolan mesaj
  assert.equal((await api('PUT', `/api/chats/${cid}/ttl`, { token: b.token, body: { seconds: 86400 } })).status, 200);
  const chats = (await api('GET', '/api/chats', { token: a.token })).json.chats;
  assert.equal(chats.find((c) => c.id === cid).ttl, 86400);
  const m2 = await mk('p2');
  assert.ok(m2.expiresAt > m2.createdAt + 86000 * 1000);
  require('../src/db').query('UPDATE messages SET expires_at=$1 WHERE id=$2', [Date.now() - 1000, m2.id]);
  await new Promise((res) => setTimeout(res, 800));
  list = (await api('GET', `/api/chats/${cid}/messages`, { token: a.token })).json.messages;
  assert.equal(list.some((m) => m.id === m2.id), false);
  assert.equal(list.some((m) => m.id === m1.id), true);
  // kimlikle kullanıcı (QR)
  const u = await api('GET', `/api/users/${b.user.id}`, { token: a.token });
  assert.equal(u.json.user.name, 'V24 B');
  assert.equal((await api('GET', `/api/users/${a.user.id}`, { token: a.token })).status, 404);
  assert.equal((await api('GET', '/api/users/yok', { token: a.token })).status, 404);
});

test('kanallar', async () => {
  const o = await signup('ch-o@example.com', 'parolaO123', 'Kanal Sahibi', null);
  const f = await signup('ch-f@example.com', 'parolaF123', 'Takipçi', null);
  const c = await api('POST', '/api/channels', { token: o.token, body: { name: 'Haberler', description: 'günlük' } });
  assert.equal(c.status, 201);
  const id = c.json.channel.id;
  assert.equal(c.json.channel.owner, true);
  assert.equal((await api('POST', '/api/channels', { token: o.token, body: { name: '' } })).status, 400);
  // keşfet + takip
  const d = await api('GET', '/api/channels/discover?q=haber', { token: f.token });
  assert.equal(d.json.channels.length, 1);
  assert.equal((await api('GET', '/api/channels/discover?q=haber', { token: o.token })).json.channels.length, 0);
  const ws = await wsConnect(f.token);
  assert.equal((await api('POST', `/api/channels/${id}/follow`, { token: f.token })).json.channel.following, true);
  // yalnız sahibi paylaşır
  assert.equal((await api('POST', `/api/channels/${id}/posts`, { token: f.token, body: { text: 'ben' } })).status, 403);
  const waiting = waitFor(ws, (m) => m.type === 'channel_post');
  const p = await api('POST', `/api/channels/${id}/posts`, { token: o.token, body: { text: 'Merhaba kanal' } });
  assert.equal(p.status, 201);
  assert.equal((await waiting).post.text, 'Merhaba kanal');
  ws.close();
  assert.equal((await api('GET', `/api/channels/${id}/posts`, { token: f.token })).json.posts.length, 1);
  const mine = (await api('GET', '/api/channels', { token: f.token })).json.channels;
  assert.equal(mine[0].lastPost, 'Merhaba kanal');
  assert.equal(mine[0].followers, 2);
  // sahibi ayrılamaz, takipçi ayrılır; paylaşım silinir; kanal silinir
  assert.equal((await api('DELETE', `/api/channels/${id}/follow`, { token: o.token })).status, 400);
  assert.equal((await api('DELETE', `/api/channels/${id}/follow`, { token: f.token })).status, 200);
  assert.equal((await api('DELETE', `/api/channels/${id}/posts/${p.json.post.id}`, { token: f.token })).status, 403);
  assert.equal((await api('DELETE', `/api/channels/${id}/posts/${p.json.post.id}`, { token: o.token })).status, 200);
  assert.equal((await api('DELETE', `/api/channels/${id}`, { token: f.token })).status, 403);
  assert.equal((await api('DELETE', `/api/channels/${id}`, { token: o.token })).status, 200);
  assert.equal((await api('GET', `/api/channels/${id}/posts`, { token: o.token })).status, 404);
});

test('tek seferlik fotoğraf ve zamanlanmış mesaj', async () => {
  const a = await signup('once-a@example.com', 'parolaA123', 'Bir', null);
  const b = await signup('once-b@example.com', 'parolaB123', 'İki', null);
  const { r, chatKey } = await openDirect(a, b);
  const chatId = r.json.chatId;
  // tek seferlik
  const blob = Buffer.from('sifreli-veri');
  const sha = require('crypto').createHash('sha512').update(blob).digest('hex');
  const up = await api('POST', `/api/chats/${chatId}/files`, { token: a.token, raw: blob, headers: { 'content-type': 'application/octet-stream', 'x-sha512': sha } });
  const fileId = up.json.fileId;
  const enc = await P.encryptMessage(chatKey, chatId, a.user.id, { t: 'file', id: fileId, once: true });
  const bad = await api('POST', `/api/chats/${chatId}/messages`, { token: b.token, body: { ...enc, kind: 'file', clientId: 'x1', once: fileId } });
  assert.equal(bad.status, 400);
  const sent = await api('POST', `/api/chats/${chatId}/messages`, { token: a.token, body: { ...enc, kind: 'file', clientId: 'x2', once: fileId } });
  assert.equal(sent.status, 201);
  const mid = sent.json.message.id;
  assert.equal(sent.json.message.once, true);
  assert.equal((await api('POST', `/api/chats/${chatId}/messages/${mid}/opened`, { token: a.token })).status, 409);
  const op = await api('POST', `/api/chats/${chatId}/messages/${mid}/opened`, { token: b.token });
  assert.equal(op.status, 200);
  assert.ok(op.json.message.openedAt > 0);
  assert.equal((await api('GET', `/api/files/${fileId}`, { token: b.token })).status, 404);
  assert.equal((await api('POST', `/api/chats/${chatId}/messages/${mid}/opened`, { token: b.token })).status, 409);
  // zamanlanmış
  const m = await P.encryptMessage(chatKey, chatId, a.user.id, { t: 'text', text: 'sonra' });
  const past = await api('POST', `/api/chats/${chatId}/scheduled`, { token: a.token, body: { ...m, clientId: 's0', sendAt: Date.now() - 1000 } });
  assert.equal(past.status, 400);
  const sc = await api('POST', `/api/chats/${chatId}/scheduled`, { token: a.token, body: { ...m, clientId: 's1', sendAt: Date.now() + 500 } });
  assert.equal(sc.status, 201);
  const later = await api('POST', `/api/chats/${chatId}/scheduled`, { token: a.token, body: { ...m, clientId: 's2', sendAt: Date.now() + 3600000 } });
  assert.equal((await api('GET', `/api/chats/${chatId}/scheduled`, { token: b.token })).json.scheduled.length, 0);
  await new Promise((res) => setTimeout(res, 1300));
  const list = (await api('GET', `/api/chats/${chatId}/messages`, { token: b.token })).json.messages;
  assert.ok(list.some((x) => x.clientId === 's1'));
  assert.equal((await api('GET', `/api/chats/${chatId}/scheduled`, { token: a.token })).json.scheduled.length, 1);
  await api('DELETE', `/api/chats/${chatId}/scheduled/${later.json.id}`, { token: a.token });
  assert.equal((await api('GET', `/api/chats/${chatId}/scheduled`, { token: a.token })).json.scheduled.length, 0);
});

test('rehber eşleştirme: e-posta ve telefon son 10 haneyle bulunur, kendisi dönmez', async () => {
  const sha256 = (s) => require('node:crypto').createHash('sha256').update(s).digest('hex');
  const me = await signup('rehber1@ornek.com', 'parola-rehber-1', 'Ben', '+905551110001');
  const other = await signup('rehber2@ornek.com', 'parola-rehber-2', 'Profil Adi', '+90 555 111 00 02');
  const mail = sha256('e:rehber2@ornek.com');
  const tel = sha256('p:5551110002');
  const own = sha256('e:rehber1@ornek.com');
  const r = await api('POST', '/api/contacts/match', { token: me.token, body: { hashes: [mail, tel, own, sha256('p:5550000000'), 'bozuk'] } });
  assert.equal(r.status, 200);
  assert.deepEqual(r.json.matches.map((m) => m.hash).sort(), [mail, tel].sort());
  assert.ok(r.json.matches.every((m) => m.userId === other.user.id && Object.keys(m).length === 2));
  assert.equal((await api('POST', '/api/contacts/match', { body: { hashes: [] } })).status, 401);
  assert.equal((await api('POST', '/api/contacts/match', { token: me.token, body: { hashes: 'x' } })).status, 400);
});
