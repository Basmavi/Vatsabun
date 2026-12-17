'use strict';
// Vatsabun şifreleme protokolünün referans uygulaması (Node WebCrypto).
// Android'deki Crypto.kt bununla bayt bayt uyumlu olmak zorundadır (bkz. PROTOCOL.md).

const { webcrypto, createHmac, createHash, randomBytes } = require('node:crypto');
const subtle = webcrypto.subtle;
const enc = new TextEncoder();
const dec = new TextDecoder();

const AUTH_ITER = 100000;
const b64 = (u8) => Buffer.from(u8).toString('base64');
const unb64 = (s) => new Uint8Array(Buffer.from(s, 'base64'));
const sha512hex = (data) => createHash('sha512').update(data).digest('hex');

async function pbkdf2(password, salt, iter, bytes) {
  const k = await subtle.importKey('raw', enc.encode(password), 'PBKDF2', false, ['deriveBits']);
  return new Uint8Array(await subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-512', salt, iterations: iter }, k, bytes * 8));
}

// Sunucuya giden "parola": gerçek parola asla gönderilmez.
async function authSecret(email, password) {
  const salt = enc.encode('vatsabun:auth:v2:' + email.trim().toLowerCase());
  return Buffer.from(await pbkdf2(password, salt, AUTH_ITER, 64)).toString('hex');
}

async function gcmEncrypt(rawKey, iv12, plain, aad) {
  const k = await subtle.importKey('raw', rawKey, 'AES-GCM', false, ['encrypt']);
  const params = { name: 'AES-GCM', iv: iv12, tagLength: 128 };
  if (aad) params.additionalData = aad;
  return new Uint8Array(await subtle.encrypt(params, k, plain));
}
async function gcmDecrypt(rawKey, iv12, ct, aad) {
  const k = await subtle.importKey('raw', rawKey, 'AES-GCM', false, ['decrypt']);
  const params = { name: 'AES-GCM', iv: iv12, tagLength: 128 };
  if (aad) params.additionalData = aad;
  return new Uint8Array(await subtle.decrypt(params, k, ct));
}

// Parola ile özel anahtar yedeği: PBKDF2(parola, rastgele tuz) -> 16 bayt AES anahtarı
async function wrapPrivateKey(password, pkcs8) {
  const salt = randomBytes(16); const iv = randomBytes(12);
  const key = await pbkdf2(password, salt, AUTH_ITER, 32);
  const ct = await gcmEncrypt(key, iv, pkcs8);
  return `v2.${b64(salt)}.${b64(iv)}.${b64(ct)}`;
}
async function unwrapPrivateKey(password, json) {
  const [v, salt, iv, ct] = json.split('.');
  if (v !== 'v2') throw new Error('bad backup');
  const key = await pbkdf2(password, unb64(salt), AUTH_ITER, 32);
  return gcmDecrypt(key, unb64(iv), unb64(ct));
}

async function generateIdentity() {
  const kp = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-384' }, true, ['deriveBits']);
  return {
    pub: new Uint8Array(await subtle.exportKey('spki', kp.publicKey)),
    priv: new Uint8Array(await subtle.exportKey('pkcs8', kp.privateKey)),
  };
}

// HKDF-SHA512 (RFC 5869), tuz = 64 sıfır baytı, tek blok (ilk 32 bayt = AES-256 anahtarı)
function hkdf32(ikm, info) {
  const prk = createHmac('sha512', Buffer.alloc(64)).update(ikm).digest();
  return new Uint8Array(createHmac('sha512', prk).update(Buffer.concat([Buffer.from(info, 'utf8'), Buffer.from([1])])).digest().subarray(0, 32));
}
async function sharedWrapKey(myPrivPkcs8, theirPubSpki) {
  const priv = await subtle.importKey('pkcs8', myPrivPkcs8, { name: 'ECDH', namedCurve: 'P-384' }, false, ['deriveBits']);
  const pub = await subtle.importKey('spki', theirPubSpki, { name: 'ECDH', namedCurve: 'P-384' }, false, []);
  const secret = new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: pub }, priv, 384));
  return hkdf32(secret, 'vatsabun:keywrap:v2');
}

// Sohbet anahtarını (32 bayt) bir üyeye sarar: base64( iv(12) || GCM(kw, chatKey) )
async function wrapChatKey(myPrivPkcs8, theirPubSpki, chatKey) {
  const kw = await sharedWrapKey(myPrivPkcs8, theirPubSpki);
  const iv = randomBytes(12);
  const ct = await gcmEncrypt(kw, iv, chatKey);
  return b64(Buffer.concat([iv, ct]));
}
async function unwrapChatKey(myPrivPkcs8, wrapperPubSpki, wrapped) {
  const kw = await sharedWrapKey(myPrivPkcs8, wrapperPubSpki);
  const all = unb64(wrapped);
  return gcmDecrypt(kw, all.subarray(0, 12), all.subarray(12));
}

// ---- G5B Max katmanı: zstd(2) -> 0/1 bit metni -> ters çevir -> SHA-512 özeti başa -> AES-256-GCM ----
// G5B_STUB=1: yalnızca Kotlin çapraz testinde (zstd-jni burada yok) sıkıştırma yerine kimlik dönüşümü kullanılır.
const zlib = require('zlib');
const STUB = process.env.G5B_STUB === '1';
const zc = (b) => (STUB ? Buffer.from(b) : zlib.zstdCompressSync(b, { params: { [zlib.constants.ZSTD_c_compressionLevel]: 2 } }));
const zd = (b) => (STUB ? Buffer.from(b) : zlib.zstdDecompressSync(b));
function g5bPack(bytes) {
  const z = zc(Buffer.from(bytes));
  const bits = Buffer.alloc(z.length * 8);
  for (let i = 0; i < z.length; i++) for (let k = 0; k < 8; k++) bits[i * 8 + k] = 48 + ((z[i] >> (7 - k)) & 1);
  bits.reverse();
  const digest = require('crypto').createHash('sha512').update(bits).digest();
  return Buffer.concat([digest, bits]);
}
function g5bUnpack(payload) {
  const buf = Buffer.from(payload);
  const digest = buf.subarray(0, 64);
  const bits = Buffer.from(buf.subarray(64));
  if (!require('crypto').timingSafeEqual(digest, require('crypto').createHash('sha512').update(bits).digest())) throw new Error('g5b_sha512_mismatch');
  if (bits.length % 8) throw new Error('g5b_bad_length');
  bits.reverse();
  const z = Buffer.alloc(bits.length / 8);
  for (let i = 0; i < z.length; i++) { let v = 0; for (let k = 0; k < 8; k++) { const c = bits[i * 8 + k]; if (c !== 48 && c !== 49) throw new Error('g5b_bad_bit'); v = (v << 1) | (c - 48); } z[i] = v; }
  return zd(z);
}

const aadMsg = (chatId, senderId) => enc.encode(`${chatId}|${senderId}`);
async function encryptMessage(chatKey, chatId, senderId, obj) {
  const iv = randomBytes(12);
  const ct = await gcmEncrypt(chatKey, iv, g5bPack(enc.encode(JSON.stringify(obj))), aadMsg(chatId, senderId));
  return { iv: b64(iv), ct: b64(ct) };
}
async function decryptMessage(chatKey, chatId, senderId, m) {
  return JSON.parse(dec.decode(g5bUnpack(await gcmDecrypt(chatKey, unb64(m.iv), unb64(m.ct), aadMsg(chatId, senderId)))));
}
async function encryptFile(chatKey, chatId, bytes) {
  const iv = randomBytes(12);
  const ct = await gcmEncrypt(chatKey, iv, bytes, enc.encode(`${chatId}|file`));
  return new Uint8Array(Buffer.concat([iv, ct]));
}
async function decryptFile(chatKey, chatId, blob) {
  return gcmDecrypt(chatKey, blob.subarray(0, 12), blob.subarray(12), enc.encode(`${chatId}|file`));
}

module.exports = {
  g5bPack, g5bUnpack,
  b64, unb64, sha512hex, authSecret, generateIdentity, wrapPrivateKey, unwrapPrivateKey,
  wrapChatKey, unwrapChatKey, encryptMessage, decryptMessage, encryptFile, decryptFile, hkdf32,
};
