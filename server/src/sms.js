'use strict';
// SMS gönderimi (isteğe bağlı). Twilio kullanılır:
//   TWILIO_SID, TWILIO_TOKEN, TWILIO_FROM (Twilio numaran ya da gönderici adın)
// SMS_MODE=memory test içindir. Hiçbiri tanımlı değilse SMS gönderilmez (configured() false döner).

const testInbox = new Map();

function configured() {
  return process.env.SMS_MODE === 'memory' ||
    !!(process.env.TWILIO_SID && process.env.TWILIO_TOKEN && process.env.TWILIO_FROM);
}

async function sendSms(phone, text) {
  if (process.env.SMS_MODE === 'memory') {
    testInbox.set(phone, text);
    return 'memory';
  }
  if (!configured()) return null;
  const sid = process.env.TWILIO_SID;
  const body = new URLSearchParams({ To: phone, From: process.env.TWILIO_FROM, Body: text });
  const r = await fetch(`https://api.twilio.com/2010-04-01/Accounts/${encodeURIComponent(sid)}/Messages.json`, {
    method: 'POST',
    headers: {
      authorization: 'Basic ' + Buffer.from(`${sid}:${process.env.TWILIO_TOKEN}`).toString('base64'),
      'content-type': 'application/x-www-form-urlencoded',
    },
    body,
  });
  if (!r.ok) throw new Error(`Twilio ${r.status}: ${(await r.text()).slice(0, 200)}`);
  return 'twilio';
}

module.exports = { configured, sendSms, testInbox };
