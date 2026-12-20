'use strict';
// Vatsabun Yapay Zeka: sunucu üzerinden Gemini (asıl) ve Groq (yedek).
// Anahtarlar sadece ortam değişkeninde durur: GEMINI_API_KEY, GROQ_API_KEY.
// Sohbet sunucuda SAKLANMAZ; ama yazdığın metin Google/Groq'a gider (uçtan uca şifreli değildir).

const SYSTEM = 'Sen Vatsabun uygulamasının yapay zeka asistanısın. Kısa, net ve kullanıcının dilinde yanıt ver.';
// çok hızlı / hızlı / kaliteli
const MODES = {
  ultra: 'gemini-3.1-flash-lite',
  fast: 'gemini-3.5-flash-lite',
  quality: 'gemini-3.8-flash',
};
const GEMINI_MODELS = (mode) => {
  if (process.env.GEMINI_MODEL) return [process.env.GEMINI_MODEL];
  const first = MODES[mode] || MODES.fast;
  return [first, ...Object.values(MODES).filter((m) => m !== first)];
};
const GROQ_MODEL = () => process.env.GROQ_MODEL || 'llama-3.3-70b-versatile';

const available = () => process.env.AI_MODE === 'mock' || !!(process.env.GEMINI_API_KEY || process.env.GROQ_API_KEY);

async function timeoutFetch(url, opt) {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), 30000);
  try { return await fetch(url, { ...opt, signal: ctl.signal }); } finally { clearTimeout(t); }
}

async function geminiModel(model, msgs) {
  const r = await timeoutFetch(
    `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`,
    {
      method: 'POST',
      headers: { 'content-type': 'application/json', 'x-goog-api-key': process.env.GEMINI_API_KEY },
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: SYSTEM }] },
        contents: msgs.map((m) => ({ role: m.role === 'assistant' ? 'model' : 'user', parts: [{ text: m.text }] })),
      }),
    },
  );
  if (!r.ok) {
    let m = '';
    try { m = ((await r.json()).error || {}).message || ''; } catch (_) { /* boş */ }
    throw new Error(`gemini_${r.status} (${model}): ${m}`.slice(0, 300));
  }
  const j = await r.json();
  const t = (((j.candidates || [])[0] || {}).content || {}).parts;
  const out = (t || []).map((p) => p.text || '').join('').trim();
  if (!out) throw new Error('gemini_empty');
  return out;
}

async function gemini(msgs, mode) {
  const errs = [];
  for (const m of GEMINI_MODELS(mode)) {
    try { return await geminiModel(m, msgs); } catch (e) { errs.push(e.message); if (/gemini_(401|403|429)/.test(e.message)) break; }
  }
  throw new Error(errs.join(' | '));
}

async function groq(msgs) {
  const r = await timeoutFetch('https://api.groq.com/openai/v1/chat/completions', {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: 'Bearer ' + process.env.GROQ_API_KEY },
    body: JSON.stringify({
      model: GROQ_MODEL(),
      messages: [{ role: 'system', content: SYSTEM }, ...msgs.map((m) => ({ role: m.role, content: m.text }))],
    }),
  });
  if (!r.ok) throw new Error('groq_' + r.status);
  const j = await r.json();
  const out = (((j.choices || [])[0] || {}).message || {}).content;
  if (!out) throw new Error('groq_empty');
  return String(out).trim();
}

function mount({ app, requireAuth, ah, rateLimit }) {
  app.get('/api/ai/status', requireAuth, (req, res) => res.json({ available: available() }));
  app.post('/api/ai/chat', requireAuth, rateLimit('ai', 30, 10 * 60 * 1000), ah(async (req, res) => {
    if (!available()) return res.status(503).json({ error: 'ai_unavailable' });
    const arr = Array.isArray((req.body || {}).messages) ? req.body.messages.slice(-20) : [];
    const msgs = arr
      .filter((m) => m && (m.role === 'user' || m.role === 'assistant') && typeof m.text === 'string' && m.text.trim())
      .map((m) => ({ role: m.role, text: m.text.slice(0, 4000) }));
    if (!msgs.length || msgs[msgs.length - 1].role !== 'user') return res.status(400).json({ error: 'invalid_messages' });
    if (process.env.AI_MODE === 'mock') return res.json({ reply: 'mock: ' + msgs[msgs.length - 1].text, provider: 'mock' });
    const mode = String((req.body || {}).mode || 'fast');
    const tries = [];
    if (process.env.GEMINI_API_KEY) tries.push(['gemini', gemini]);
    if (process.env.GROQ_API_KEY) tries.push(['groq', groq]);
    const errs = [];
    for (const [name, fn] of tries) {
      try { return res.json({ reply: await fn(msgs, mode), provider: name }); } catch (e) { console.error('[ai]', name, e.message); errs.push(e.message); }
    }
    res.status(502).json({ error: 'ai_failed', detail: errs.join(' | ').slice(0, 400) });
  }));
}
module.exports = { mount };
