'use strict';
process.env.MAIL_MODE = 'memory';
process.env.RATE_LIMIT_DISABLED = '1';
process.env.JWT_SECRET = 'test-secret';
if (process.env.TEST_DATABASE_URL) process.env.DATABASE_URL = process.env.TEST_DATABASE_URL; else delete process.env.DATABASE_URL;

const test = require('node:test');
const assert = require('node:assert/strict');
const { randomBytes } = require('node:crypto');
const WebSocket = require('ws');
const { start } = require('../src/index');
const { testInbox } = require('../src/mail');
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
