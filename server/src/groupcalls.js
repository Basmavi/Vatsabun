'use strict';
// Grup araması (mesh WebRTC). Sunucu yalnızca kimin aramada olduğunu tutar ve sinyalleri hedefine iletir;
// ses/görüntü cihazlar arasında doğrudan (DTLS-SRTP) akar, sunucudan geçmez.

const MAX_PEERS = 6; // mesh: herkes herkese gönderir, telefon için sınır
const RELAY = new Set(['offer', 'answer', 'ice', 'video']);

module.exports = function groupCalls({ db, getMember, memberIds, pushTo, now }) {
  const rooms = new Map(); // chatId -> { callId, video, members: Map<userId, ws> }

  const send = (ws, obj) => { if (ws && ws.readyState === 1) ws.send(JSON.stringify(obj)); };
  const event = (chatId, room, kind, extra) =>
    ({ type: 'gcall', chatId, callId: room.callId, kind, video: room.video, from: '', data: '', ...extra });

  function leave(chatId, uid) {
    const room = rooms.get(chatId);
    if (!room || !room.members.delete(uid)) return;
    for (const other of room.members.values()) send(other, event(chatId, room, 'left', { from: uid }));
    if (room.members.size === 0) {
      rooms.delete(chatId);
      // Hâlâ zili çalanlar sussun
      // (bu arada aynı sohbette yeni oda açıldıysa gönderme)
      memberIds(chatId).then((ids) => { if (!rooms.has(chatId)) pushTo(ids, event(chatId, room, 'ended')); }).catch(() => {});
    }
  }

  async function handle(ws, m) {
    if (typeof m.chatId !== 'string' || typeof m.callId !== 'string' || !m.callId || m.callId.length > 64) return;
    if (m.data !== undefined && (typeof m.data !== 'string' || m.data.length > 40000)) return;
    const t = now();
    if (!ws.gWin || t - ws.gWin > 10000) { ws.gWin = t; ws.gCount = 0; }
    if (++ws.gCount > 800) return; // taşkınlık koruması (5 eşe kadar ICE için geniş)

    if (m.kind === 'leave') {
      const room = rooms.get(m.chatId);
      if (room && room.members.get(ws.uid) === ws) leave(m.chatId, ws.uid);
      return;
    }
    if (m.kind !== 'join' && !RELAY.has(m.kind)) return;

    const chat = (await db.query('SELECT type FROM chats WHERE id=$1', [m.chatId])).rows[0];
    if (!chat || chat.type !== 'group' || !(await getMember(m.chatId, ws.uid))) return;

    if (m.kind === 'join') {
      const ids = await memberIds(m.chatId);
      if (ws.readyState !== 1) return;
      let room = rooms.get(m.chatId);
      const fresh = !room;
      if (fresh) {
        room = { callId: m.callId, video: !!m.video, members: new Map() };
        rooms.set(m.chatId, room);
      }
      const old = room.members.get(ws.uid);
      if (!old && room.members.size >= MAX_PEERS) return send(ws, event(m.chatId, room, 'full'));
      if (old) {
        // aynı hesabın eski bağlantısı düşer; oda silinmeden yenisiyle değişir
        room.members.delete(ws.uid);
        for (const other of room.members.values()) send(other, event(m.chatId, room, 'left', { from: ws.uid }));
        if (old !== ws) send(old, event(m.chatId, room, 'ended'));
      }
      const peers = [...room.members.keys()];
      room.members.set(ws.uid, ws);
      send(ws, event(m.chatId, room, 'peers', { data: JSON.stringify(peers) }));
      for (const [uid, other] of room.members) {
        if (uid !== ws.uid) send(other, event(m.chatId, room, 'joined', { from: ws.uid }));
      }
      if (fresh) pushTo(ids.filter((x) => x !== ws.uid), event(m.chatId, room, 'ring', { from: ws.uid }));
      return;
    }

    const room = rooms.get(m.chatId);
    if (!room || room.callId !== m.callId || room.members.get(ws.uid) !== ws) return;
    if (typeof m.to !== 'string' || m.to === ws.uid) return;
    send(room.members.get(m.to), event(m.chatId, room, m.kind, { from: ws.uid, video: !!m.video, data: m.data || '' }));
  }

  function drop(ws) {
    for (const [chatId, room] of rooms) {
      if (room.members.get(ws.uid) === ws) leave(chatId, ws.uid);
    }
  }

  return { handle, drop };
};
