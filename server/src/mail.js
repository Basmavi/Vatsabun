'use strict';
// E-posta doğrulama kodu gönderimi.
// Birçok barındırıcı SMTP portlarını (25/465/587) kapattığı için HTTP API'li servisler kullanılır:
//   1) Brevo   : BREVO_API_KEY  + MAIL_FROM ("Vatsabun <senin@adresin.com>", Brevo'da doğrulanmış gönderici)
//   2) Resend  : RESEND_API_KEY + MAIL_FROM (doğrulanmış alan adı gerekir)
//   3) Hiçbiri tanımlı değilse kod, sunucu günlüğüne (docker compose logs app) yazılır; sadece sunucu sahibi görür.
// MAIL_MODE=memory test içindir: kodlar bellekte tutulur.

const testInbox = new Map();

function parseFrom(from) {
  const m = /^\s*(.*?)\s*<([^>]+)>\s*$/.exec(from || '');
  return m ? { name: m[1] || 'Vatsabun', email: m[2] } : { name: 'Vatsabun', email: (from || '').trim() };
}

async function sendCode(email, code) {
  const subject = 'Vatsabun doğrulama kodun';
  const text = `Vatsabun doğrulama kodun: ${code}\n\nBu kod 10 dakika geçerlidir. Bunu sen istemediysen bu e-postayı yok sayabilirsin.`;
  const from = process.env.MAIL_FROM;

  if (process.env.MAIL_MODE === 'memory') {
    testInbox.set(email, code);
    return 'memory';
  }
  if (process.env.BREVO_API_KEY && from) {
    const r = await fetch('https://api.brevo.com/v3/smtp/email', {
      method: 'POST',
      headers: { 'api-key': process.env.BREVO_API_KEY, 'content-type': 'application/json', accept: 'application/json' },
      body: JSON.stringify({ sender: parseFrom(from), to: [{ email }], subject, textContent: text }),
    });
    if (!r.ok) throw new Error(`Brevo ${r.status}: ${(await r.text()).slice(0, 200)}`);
    return 'brevo';
  }
  if (process.env.RESEND_API_KEY) {
    const r = await fetch('https://api.resend.com/emails', {
      method: 'POST',
      headers: { authorization: `Bearer ${process.env.RESEND_API_KEY}`, 'content-type': 'application/json' },
      body: JSON.stringify({ from: from || 'Vatsabun <onboarding@resend.dev>', to: [email], subject, text }),
    });
    if (!r.ok) throw new Error(`Resend ${r.status}: ${(await r.text()).slice(0, 200)}`);
    return 'resend';
  }
  console.warn(`[MAIL-LOG] E-posta servisi tanımlı değil. ${email} için doğrulama kodu: ${code}`);
  return 'log';
}

module.exports = { sendCode, testInbox };
