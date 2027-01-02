// Xylora Listen Together server. No dependencies: node server.js
const http = require('http'), crypto = require('crypto');
const parties = new Map();
const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const now = () => Math.floor(performance.now());
// Profile pictures arrive as small JPEGs inside the join request.
const AVATAR = /^data:image\/jpeg;base64,[A-Za-z0-9+/]+={0,2}$/;
const avatarOf = v => (typeof v === 'string' && v.length <= 20000 && AVATAR.test(v) ? v : null);

function frame(socket, data, opcode = 1) {
  if (!socket || socket.destroyed) return;
  const body = Buffer.from(data), n = body.length;
  let head;
  if (n < 126) head = Buffer.from([0x80 | opcode, n]);
  else if (n < 65536) { head = Buffer.from([0x80 | opcode, 126, 0, 0]); head.writeUInt16BE(n, 2); }
  else { head = Buffer.alloc(10); head[0] = 0x80 | opcode; head[1] = 127; head.writeBigUInt64BE(BigInt(n), 2); }
  socket.write(Buffer.concat([head, body]));
}
const send = (m, obj) => frame(m.socket, JSON.stringify(obj));
const all = (p, obj) => p.members.forEach(m => send(m, obj));
const person = m => ({ memberId: m.id, displayName: m.name, isHost: m.host, connected: !!m.socket, joinedAtMs: m.joined, ...(m.avatar && { avatarUrl: m.avatar }) });
const membership = p => ({ members: [...p.members.values()].map(person), maxMembers: 10, hostOnlyControl: p.hostOnly });
const playback = p => ({ ...p.play, queueSeq: p.queue.seq, queueLength: p.queue.items.length, queueIndex: p.queue.index,
  effectivePositionMs: p.play.positionMs + (p.play.isPlaying ? Math.max(0, now() - p.play.anchorMs) : 0), updatedAtMs: now() });
const snapshot = p => ({ code: p.code, ...membership(p), playback: playback(p), queue: p.queue, serverMs: now() });
const sendMembers = p => all(p, { type: 'members', ...membership(p) });
const sendState = p => all(p, { type: 'state', playback: playback(p) });

function move(p, positionMs, isPlaying, lead = 0) {
  clearTimeout(p.timer);
  Object.assign(p.play, { seq: p.play.seq + 1, positionMs, isPlaying, waiting: false, anchorMs: now() + lead });
  sendState(p);
}
// Wait until every connected phone has buffered, at most 8 seconds.
function gather(p, positionMs) {
  move(p, positionMs, false);
  p.play.waiting = true;
  p.ready.clear();
  sendState(p);
  p.timer = setTimeout(() => move(p, positionMs, true, 600), 8000);
}
function release(p) {
  if (p.play.waiting && [...p.members.values()].every(m => !m.socket || p.ready.has(m.id))) move(p, p.play.positionMs, true, 600);
}
function remove(p, m, reason) {
  if (reason) send(m, { type: 'bye', message: reason });
  m.socket?.end();
  p.members.delete(m.id);
  sendMembers(p);
  release(p);
}
function end(p, reason) {
  clearTimeout(p.timer);
  [...p.members.values()].forEach(m => { send(m, { type: 'bye', message: reason }); m.socket?.end(); });
  parties.delete(p.code);
}

function handle(p, m, msg) {
  if (msg.type === 'ping') return send(m, { type: 'pong', clientMs: msg.clientMs, serverMs: now() });
  if (msg.type === 'syncQueue') return send(m, { type: 'queue', queue: p.queue });
  if (msg.type === 'ready') { if (msg.seq === p.play.seq) { p.ready.add(m.id); release(p); } return; }
  if (msg.type === 'chat') {
    const message = String(msg.text || '').trim().slice(0, 500);
    if (!message || now() - (m.lastChat || 0) < 300) return;
    m.lastChat = now();
    return all(p, { type: 'chat', fromId: m.id, text: message });
  }
  if (msg.type === 'fx' && now() - (m.lastFx || 0) >= 700) {
    m.lastFx = now();
    return all(p, { type: 'fx', kind: String(msg.kind).slice(0, 16), fromId: m.id, to: String(msg.to || '').slice(0, 64) });
  }
  if (msg.type !== 'control') return;
  const { action } = msg;
  if (!m.host && (p.hostOnly || action === 'kick' || action === 'setHostOnlyControl')) {
    send(m, { type: 'error', message: 'Only the host can do that.' });
    return send(m, { type: 'state', playback: playback(p) });
  }
  const at = Math.max(0, Number(msg.positionMs) || 0);
  if (action === 'setTrack' && msg.track) {
    Object.assign(p.play, { track: msg.track, startedBy: m.id, startedByName: m.name });
    msg.isPlaying === false ? move(p, at, false) : gather(p, at);
  } else if (action === 'play' && !p.play.waiting) move(p, at, true, 600);
  else if (action === 'pause') move(p, at, false);
  else if (action === 'seek') p.play.isPlaying || p.play.waiting ? gather(p, at) : move(p, at, false);
  else if (action === 'setQueue' && Array.isArray(msg.queue)) {
    p.queue = { seq: p.queue.seq + 1, index: msg.queueIndex ?? -1, items: msg.queue };
    all(p, { type: 'queue', queue: p.queue });
    sendState(p);
  } else if (action === 'setHostOnlyControl') { p.hostOnly = !!msg.enabled; sendMembers(p); }
  else if (action === 'kick') {
    const target = p.members.get(msg.memberId);
    if (target && !target.host) remove(p, target, 'The host removed you.');
  }
}

const reply = (res, status, obj) => res.writeHead(status, { 'Content-Type': 'application/json' }).end(JSON.stringify(obj));
const fail = (res, status, message) => reply(res, status, { error: 'party', message });
const find = (req, code) => {
  const p = parties.get((code || '').toUpperCase());
  const m = p && [...p.members.values()].find(x => `Bearer ${x.token}` === req.headers.authorization);
  return m ? [p, m] : [];
};

function invitePage(req, res, code) {
  const p = parties.get((code || '').toUpperCase()), host = req.headers.host || '';
  if (!p || !/^[a-z0-9.-]+(:\d+)?$/i.test(host)) return fail(res, 404, 'This party has ended.');
  const by = [...p.members.values()].find(m => m.host)?.name || '';
  const open = `intent://party?server=${encodeURIComponent('https://' + host)}&code=${p.code}&by=${encodeURIComponent(by).replace(/'/g, '%27')}` +
    '#Intent;scheme=xylora;package=com.xylora.app;end';
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }).end(
    `<!doctype html><meta name="viewport" content="width=device-width"><h1>Join the party</h1><a href="${open}">Open in Xylora</a>`);
}

const server = http.createServer((req, res) => {
  const [api, root, code, action] = req.url.split('?')[0].split('/').filter(Boolean);
  if (req.method === 'GET' && api === 'j') return invitePage(req, res, root);
  if (req.method !== 'POST' || api !== 'api' || root !== 'parties') return fail(res, 404, 'Not found.');
  let text = '';
  req.on('data', d => { text += d; if (text.length > 65536) req.destroy(); });
  req.on('end', () => {
    if (action === 'leave') {
      const [p, m] = find(req, code);
      if (!m) return fail(res, 401, 'Not in this party.');
      m.host ? end(p, 'The host ended the party.') : remove(p, m);
      return reply(res, 200, {});
    }
    let body;
    try { body = JSON.parse(text); } catch { return fail(res, 400, 'Bad request.'); }
    let p = code && parties.get(code.toUpperCase());
    if (code && !p) return fail(res, 404, 'No party with that code.');
    if (!p) {
      if (parties.size >= 100) return fail(res, 409, 'Server is busy.');
      let id;
      do id = Array.from({ length: 6 }, () => ALPHABET[crypto.randomInt(ALPHABET.length)]).join(''); while (parties.has(id));
      p = { code: id, members: new Map(), hostOnly: false, ready: new Set(), idle: 0,
        queue: { seq: 0, index: -1, items: [] },
        play: { seq: 0, isPlaying: false, positionMs: 0, anchorMs: 0, waiting: false } };
      parties.set(id, p);
    }
    const device = String(body?.deviceId || '').slice(0, 100);
    p.members.forEach(x => { if (!x.host && device && x.device === device) remove(p, x); });
    if (p.members.size >= 10) return fail(res, 409, 'This party is full.');
    const m = { id: crypto.randomUUID(), token: crypto.randomUUID(), device, host: !code, avatar: avatarOf(body?.avatarUrl),
      name: String(body?.displayName || 'Listener').slice(0, 80), joined: now() };
    p.members.set(m.id, m);
    sendMembers(p);
    reply(res, 200, { code: p.code, token: m.token, you: person(m), party: snapshot(p), serverMs: now() });
  });
});

server.on('upgrade', (req, socket) => {
  socket.on('error', () => socket.destroy());
  const [ws, root, code] = req.url.split('/').filter(Boolean);
  const [p, m] = ws === 'ws' && root === 'parties' ? find(req, code) : [];
  const key = req.headers['sec-websocket-key'];
  if (!m || !key) return socket.end('HTTP/1.1 401 Unauthorized\r\n\r\n');
  const accept = crypto.createHash('sha1').update(key + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
  socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`);
  m.socket?.destroy();
  m.socket = socket;
  send(m, { type: 'welcome', party: snapshot(p), you: person(m) });
  sendMembers(p);

  let buffer = Buffer.alloc(0), parts = [];
  socket.setTimeout(60000, () => socket.destroy());
  socket.on('data', chunk => {
    buffer = Buffer.concat([buffer, chunk]);
    while (buffer.length >= 2) {
      let n = buffer[1] & 127, at = 2;
      if (!(buffer[1] & 128)) return socket.destroy();
      if (n === 126) { if (buffer.length < 4) return; n = buffer.readUInt16BE(2); at = 4; }
      else if (n === 127) { if (buffer.length < 10) return; n = Number(buffer.readBigUInt64BE(2)); at = 10; }
      if (n + parts.reduce((s, b) => s + b.length, 0) > 1048576) return socket.destroy();
      if (buffer.length < at + 4 + n) return;
      const mask = buffer.subarray(at, at + 4);
      const data = Buffer.from(buffer.subarray(at + 4, at + 4 + n)).map((b, i) => b ^ mask[i % 4]);
      const opcode = buffer[0] & 15, fin = buffer[0] & 128;
      buffer = buffer.subarray(at + 4 + n);
      if (opcode === 8) return socket.end();
      if (opcode === 9) frame(socket, data, 10);
      // Voice: pass it to everyone else, marked with who is speaking.
      if (opcode === 2 && fin && data.length <= 2000 && p.members.get(m.id) === m) {
        const out = Buffer.concat([Buffer.from(m.id), data]);
        p.members.forEach(x => { if (x !== m && x.socket && x.socket.writableLength < 32000) frame(x.socket, out, 2); });
      }
      if (opcode > 1) continue;
      parts.push(data);
      if (!fin) continue;
      const message = Buffer.concat(parts).toString();
      parts = [];
      try { if (p.members.get(m.id) === m) handle(p, m, JSON.parse(message)); } catch (e) { console.error(e.message); }
    }
  });
  socket.on('close', () => {
    if (m.socket !== socket) return;
    m.socket = null;
    if (p.members.has(m.id)) { sendMembers(p); release(p); }
  });
});

// Heartbeat, and drop parties nobody has been connected to for 10 minutes.
setInterval(() => parties.forEach(p => {
  p.idle = [...p.members.values()].some(m => m.socket) ? 0 : p.idle + 5;
  p.idle >= 600 ? end(p, 'This party has ended.') : sendState(p);
}), 5000);

server.listen(process.env.PORT || 8765, () => console.log('Party server on', server.address().port));
