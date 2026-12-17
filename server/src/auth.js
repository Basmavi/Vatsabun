'use strict';
// Oturum token'ı (HMAC-SHA512 imzalı) ve parola özeti (scrypt) işlemleri.
// Not: Sunucuya gelen "password" alanı kullanıcının gerçek parolası DEĞİL; istemcinin
// PBKDF2-HMAC-SHA512 ile türettiği 64 baytlık "authSecret" değeridir. Gerçek parola sunucuya hiç ulaşmaz.

const crypto = require('crypto');

let SECRET = process.env.JWT_SECRET;
if (!SECRET) {
  SECRET = crypto.randomBytes(32).toString('hex');
  console.warn('[uyarı] JWT_SECRET tanımlı değil; geçici bir anahtar üretildi (sunucu yeniden başlayınca oturumlar düşer).');
}

const TOKEN_TTL_SEC = 60 * 60 * 24 * 60; // 60 gün

function sign(payload, ttlSec = TOKEN_TTL_SEC) {
  const body = Buffer.from(JSON.stringify({ ...payload, exp: Math.floor(Date.now() / 1000) + ttlSec })).toString('base64url');
  const mac = crypto.createHmac('sha512', SECRET).update(body).digest('base64url');
  return `${body}.${mac}`;
}

function verify(token) {
  if (typeof token !== 'string' || token.length > 2048) return null;
  const i = token.indexOf('.');
  if (i < 1) return null;
  const body = token.slice(0, i);
  const mac = token.slice(i + 1);
  const expected = crypto.createHmac('sha512', SECRET).update(body).digest();
  let given;
  try { given = Buffer.from(mac, 'base64url'); } catch (_) { return null; }
  if (given.length !== expected.length || !crypto.timingSafeEqual(given, expected)) return null;
  let p;
  try { p = JSON.parse(Buffer.from(body, 'base64url').toString('utf8')); } catch (_) { return null; }
  if (!p || typeof p.exp !== 'number' || p.exp < Date.now() / 1000) return null;
  return p;
}

function scrypt(secret, salt) {
  return new Promise((resolve, reject) => {
    crypto.scrypt(secret, salt, 64, { N: 16384, r: 8, p: 1 }, (err, key) => (err ? reject(err) : resolve(key)));
  });
}

async function hashPassword(secret) {
  const salt = crypto.randomBytes(16);
  const hash = await scrypt(secret, salt);
  return { salt: salt.toString('hex'), hash: hash.toString('hex') };
}

async function checkPassword(secret, saltHex, hashHex) {
  const hash = await scrypt(secret, Buffer.from(saltHex, 'hex'));
  const want = Buffer.from(hashHex, 'hex');
  return hash.length === want.length && crypto.timingSafeEqual(hash, want);
}

module.exports = { sign, verify, hashPassword, checkPassword };
