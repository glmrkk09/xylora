// Party server for Xylora. Same protocol as app/.../party/PartyServer.kt; one Durable Object per party.
const ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const DOWNLOAD_URL = "https://app.jxsyed-vfx.workers.dev/app/9a9b5e99";
const PACKAGE = "com.xylora.app";
const MAX_MEMBERS = 10;
const LEAD_MS = 600;
const GATHER_LIMIT_MS = 8000;
const EMPTY_LIMIT_MS = 5 * 60 * 1000;
// Profile pictures arrive as small JPEGs inside the join request.
const AVATAR = /^data:image\/jpeg;base64,[A-Za-z0-9+/]+={0,2}$/;
const avatarOf = (v) => (typeof v === "string" && v.length <= 20000 && AVATAR.test(v) ? v : null);

const json = (value, status = 200) =>
  new Response(JSON.stringify(value), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
const fail = (status, message) => json({ error: "party", message }, status);

const assetLinks = (env) => {
  const fingerprints = String(env.CERT_SHA256 ?? "")
    .split(",")
    .map((value) => value.replace(/[^0-9a-f]/gi, "").toUpperCase())
    .filter((value) => value.length === 64)
    .map((value) => value.match(/../g).join(":"));
  return json([
    {
      relation: ["delegate_permission/common.handle_all_urls"],
      target: { namespace: "android_app", package_name: PACKAGE, sha256_cert_fingerprints: fingerprints },
    },
  ]);
};

const RELAY_HOSTS = [
  "youtube.com", "youtu.be", "googlevideo.com", "googleapis.com",
  "ggpht.com", "googleusercontent.com", "ytimg.com", "google.com",
];
const STRIP_REQUEST = new Set([
  "host", "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
  "te", "trailer", "transfer-encoding", "upgrade", "content-length", "accept-encoding",
  "cf-connecting-ip", "cf-ipcountry", "cf-ray", "cf-visitor", "x-forwarded-for",
  "x-forwarded-proto", "x-real-ip",
]);
const STRIP_RESPONSE = new Set([
  "content-encoding", "content-length", "transfer-encoding", "connection",
  "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailer", "upgrade",
]);

const relayAllowedHost = (hostname) => {
  const h = hostname.toLowerCase();
  return RELAY_HOSTS.some((d) => h === d || h.endsWith(`.${d}`));
};

async function handleRelay(request, url) {
  if (request.method === "OPTIONS") {
    return new Response(null, {
      status: 204,
      headers: {
        "Access-Control-Allow-Origin": "*",
        "Access-Control-Allow-Methods": "GET,HEAD,POST,PUT,PATCH,DELETE,OPTIONS",
        "Access-Control-Allow-Headers": "*",
      },
    });
  }
  const raw = url.searchParams.get("u");
  if (!raw) return json({ error: "relay", message: "Missing u" }, 400);
  let target;
  try {
    target = new URL(raw);
  } catch {
    return json({ error: "relay", message: "Bad u" }, 400);
  }
  if (target.protocol !== "https:" && target.protocol !== "http:") {
    return json({ error: "relay", message: "Bad protocol" }, 400);
  }
  if (!relayAllowedHost(target.hostname)) {
    return json({ error: "relay", message: "Host not allowed" }, 403);
  }
  const headers = new Headers();
  for (const [k, v] of request.headers) {
    if (!STRIP_REQUEST.has(k.toLowerCase())) headers.set(k, v);
  }
  const init = { method: request.method, headers, redirect: "follow" };
  if (request.method !== "GET" && request.method !== "HEAD") {
    init.body = await request.arrayBuffer();
  }
  let upstream;
  try {
    upstream = await fetch(target.toString(), init);
  } catch (e) {
    return json({ error: "relay", message: String(e?.message ?? e) }, 502);
  }
  const out = new Headers();
  for (const [k, v] of upstream.headers) {
    if (!STRIP_RESPONSE.has(k.toLowerCase())) out.set(k, v);
  }
  out.set("Access-Control-Allow-Origin", "*");
  out.set("Access-Control-Expose-Headers", "*");
  const method = request.method.toUpperCase();
  const noBody = method === "HEAD" || upstream.status === 204 || upstream.status === 304;
  return new Response(noBody ? null : upstream.body, { status: upstream.status, statusText: upstream.statusText, headers: out });
}

export { Updates } from "./updates.js";

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/relay" || url.pathname === "/relay/") return handleRelay(request, url);
    if (url.pathname === "/.well-known/assetlinks.json") return assetLinks(env);
    const parts = url.pathname.replace(/^\/+|\/+$/g, "").split("/");
    if (url.pathname === "/ws/friends") return env.FRIENDS.get(env.FRIENDS.idFromName("hub")).fetch(request);
    if (url.pathname === "/telegram" || url.pathname.startsWith("/upload/") || url.pathname.startsWith("/api/private-update/")) {
      return env.UPDATES.get(env.UPDATES.idFromName("hub")).fetch(request);
    }
    const party = (code) => env.PARTY.get(env.PARTY.idFromName(code.toUpperCase()));

    if (request.method === "POST" && url.pathname === "/api/parties") {
      const body = await request.text();
      for (let attempt = 0; attempt < 5; attempt++) {
        const random = crypto.getRandomValues(new Uint8Array(6));
        const code = Array.from(random, (b) => ALPHABET[b % ALPHABET.length]).join("");
        const response = await party(code).fetch(
          new Request(`${url.origin}/create/${code}`, { method: "POST", body }),
        );
        if (response.status !== 409) return response;
      }
      return fail(503, "Couldn't start a party. Try again.");
    }

    let code;
    if (parts[0] === "j" && parts.length === 2) code = parts[1];
    else if (parts[0] === "ws" && parts.length === 3) code = parts[2];
    else if (parts[0] === "api" && parts[1] === "parties" && parts.length === 4) code = parts[2];
    if (!code || !/^[A-Za-z0-9]{6}$/.test(code)) return fail(404, "Not found.");
    return party(code).fetch(request);
  },
};

export class Party {
  constructor() {
    this.reset();
  }

  reset() {
    clearInterval(this.ticker);
    clearTimeout(this.gatherTimer);
    clearTimeout(this.emptyTimer);
    this.ticker = null;
    this.code = null;
    this.createdAt = 0;
    this.members = new Map();
    this.hostOnly = false;
    this.seq = 0;
    this.track = null;
    this.playing = false;
    this.position = 0;
    this.anchor = 0;
    this.waiting = false;
    this.ready = new Set();
    this.startedBy = null;
    this.queueSeq = 0;
    this.queueIndex = -1;
    this.queueItems = [];
  }

  async fetch(request) {
    const url = new URL(request.url);
    const parts = url.pathname.replace(/^\/+|\/+$/g, "").split("/");
    if (parts[0] === "create") return this.enter(request, parts[1], true);
    if (parts[0] === "j") return this.invitePage(url.origin, parts[1]);
    if (parts[0] === "ws") return this.upgrade(request);
    if (parts[3] === "join") return this.enter(request, parts[2], false);
    if (parts[3] === "leave") return this.leave(request);
    return fail(404, "Not found.");
  }

  async enter(request, wanted, host) {
    let body;
    try {
      body = await request.json();
    } catch {
      return fail(400, "Bad request.");
    }
    const device = String(body?.deviceId ?? "").slice(0, 100);
    const name = String(body?.displayName ?? "").slice(0, 80).trim() || "Listener";
    if (host && this.code) return fail(409, "A party is already running.");
    if (!host && wanted.toUpperCase() !== this.code) return fail(404, "No party with that code.");

    for (const [id, m] of this.members) {
      if (!m.host && device && m.device === device) {
        this.close(m);
        this.members.delete(id);
      }
    }
    if (this.members.size >= MAX_MEMBERS) return fail(409, "This party is full.");
    if (host) {
      this.code = wanted;
      this.createdAt = Date.now();
    }
    // A hash, so the room can point at a friend account without showing the device id.
    const userId = device ? await sha(device) : "";
    const member = {
      id: crypto.randomUUID(), userId, device, name, host,
      avatar: avatarOf(body?.avatarUrl),
      token: crypto.randomUUID(), joinedAt: Date.now(), socket: null, lastFx: 0,
    };
    this.members.set(member.id, member);
    this.expireIfEmpty();
    this.broadcast(this.membersFrame());
    return json({
      code: this.code,
      token: member.token,
      you: this.memberJson(member),
      party: this.snapshot(),
      serverMs: Date.now(),
    });
  }

  authorized(request) {
    const token = request.headers.get("authorization")?.replace(/^Bearer /, "");
    return [...this.members.values()].find((m) => m.token === token);
  }

  leave(request) {
    const member = this.authorized(request);
    if (!member) return fail(401, "Not in this party.");
    if (member.host) this.end();
    else this.remove(member);
    return json({});
  }

  end() {
    for (const m of this.members.values()) {
      this.send(m, { type: "bye", message: "The host ended the party." });
      this.close(m);
    }
    this.reset();
  }

  remove(member) {
    this.close(member);
    this.members.delete(member.id);
    this.broadcast(this.membersFrame());
    this.release();
  }

  upgrade(request) {
    const member = this.authorized(request);
    if (!member) return fail(401, "Not in this party.");
    if (request.headers.get("upgrade")?.toLowerCase() !== "websocket") return fail(400, "Bad request.");
    const [client, socket] = Object.values(new WebSocketPair());
    socket.binaryType = "arraybuffer";
    socket.accept();
    this.close(member);
    member.socket = socket;
    socket.addEventListener("message", (event) => {
      if (this.members.get(member.id) !== member || member.socket !== socket) return;
      if (typeof event.data === "string") this.handle(member, event.data);
      else this.voice(member, new Uint8Array(event.data));
    });
    const gone = () => {
      if (member.socket !== socket) return;
      member.socket = null;
      try { socket.close(1000); } catch {}
      this.broadcast(this.membersFrame());
      this.release();
      this.expireIfEmpty();
    };
    socket.addEventListener("close", gone);
    socket.addEventListener("error", gone);
    this.ticker ??= setInterval(() => this.broadcast(this.stateFrame()), 5000);
    this.expireIfEmpty();
    this.send(member, { type: "welcome", party: this.snapshot(), you: this.memberJson(member) });
    this.broadcast(this.membersFrame());
    return new Response(null, { status: 101, webSocket: client });
  }

  // A party nobody is connected to is dropped after a few minutes.
  expireIfEmpty() {
    clearTimeout(this.emptyTimer);
    if ([...this.members.values()].some((m) => m.socket)) return;
    clearInterval(this.ticker);
    this.ticker = null;
    this.emptyTimer = setTimeout(() => this.reset(), EMPTY_LIMIT_MS);
  }

  voice(member, payload) {
    if (payload.length > 2000) return;
    const id = new TextEncoder().encode(member.id);
    const out = new Uint8Array(id.length + payload.length);
    out.set(id);
    out.set(payload, id.length);
    for (const other of this.members.values()) {
      if (other !== member) try { other.socket?.send(out); } catch {}
    }
  }

  handle(member, text) {
    if (text.length > 1_000_000) return;
    let frame;
    try {
      frame = JSON.parse(text);
    } catch {
      return;
    }
    switch (frame?.type) {
      case "ping":
        this.send(member, { type: "pong", clientMs: Number(frame.clientMs) || 0, serverMs: Date.now() });
        break;
      case "syncQueue":
        this.send(member, this.queueFrame());
        break;
      case "ready":
        if (this.waiting && Number(frame.seq) === this.seq) {
          this.ready.add(member.id);
          this.release();
        }
        break;
      case "control":
        this.control(member, frame);
        break;
      case "chat": {
        const message = String(frame.text ?? "").trim().slice(0, 500);
        if (message && Date.now() - (member.lastChat || 0) >= 300) {
          member.lastChat = Date.now();
          this.broadcast({ type: "chat", fromId: member.id, text: message });
        }
        break;
      }
      case "fx":
        if (Date.now() - member.lastFx >= 700) {
          member.lastFx = Date.now();
          this.broadcast({
            type: "fx",
            kind: String(frame.kind ?? "").slice(0, 16),
            fromId: member.id,
            to: String(frame.to ?? "").slice(0, 64),
          });
        }
        break;
    }
  }

  control(member, frame) {
    const action = frame.action;
    const hostAction = action === "setHostOnlyControl" || action === "kick";
    if (!member.host && (hostAction || this.hostOnly)) {
      this.send(member, { type: "error", message: "Only the host can do that." });
      this.send(member, this.stateFrame());
      return;
    }
    const at = Math.max(0, Math.trunc(Number(frame.positionMs) || 0));
    switch (action) {
      case "setTrack":
        if (!frame.track || typeof frame.track !== "object") return;
        this.track = frame.track;
        this.startedBy = member;
        if (frame.isPlaying !== false) this.gather(at);
        else this.move(at, false);
        break;
      case "play":
        if (!this.waiting) this.move(at, true, LEAD_MS);
        break;
      case "pause":
        this.move(at, false);
        break;
      case "seek":
        if (this.playing || this.waiting) this.gather(at);
        else this.move(at, false);
        break;
      case "setQueue":
        if (!Array.isArray(frame.queue)) return;
        this.queueItems = frame.queue;
        this.queueIndex = Number.isInteger(frame.queueIndex) ? frame.queueIndex : -1;
        this.queueSeq++;
        this.broadcast(this.queueFrame());
        this.broadcast(this.stateFrame());
        break;
      case "setHostOnlyControl":
        this.hostOnly = frame.enabled === true;
        this.broadcast(this.membersFrame());
        break;
      case "kick": {
        const target = this.members.get(frame.memberId);
        if (!target || target.host) return;
        this.send(target, { type: "bye", message: "The host removed you." });
        this.remove(target);
        break;
      }
    }
  }

  move(to, playing, lead = 0) {
    clearTimeout(this.gatherTimer);
    this.seq++;
    this.waiting = false;
    this.position = to;
    this.playing = playing;
    this.anchor = Date.now() + lead;
    this.broadcast(this.stateFrame());
  }

  // Wait for everyone to load the song before starting it.
  gather(at) {
    clearTimeout(this.gatherTimer);
    this.seq++;
    this.waiting = true;
    this.ready.clear();
    this.position = at;
    this.playing = false;
    this.anchor = Date.now();
    this.broadcast(this.stateFrame());
    this.gatherTimer = setTimeout(() => this.move(this.position, true, LEAD_MS), GATHER_LIMIT_MS);
  }

  release() {
    if (!this.waiting) return;
    if ([...this.members.values()].every((m) => !m.socket || this.ready.has(m.id))) {
      this.move(this.position, true, LEAD_MS);
    }
  }

  send(member, frame) {
    try { member.socket?.send(JSON.stringify(frame)); } catch {}
  }

  close(member) {
    const socket = member.socket;
    member.socket = null;
    try { socket?.close(1000); } catch {}
  }

  broadcast(frame) {
    for (const m of this.members.values()) this.send(m, frame);
  }

  memberJson(m) {
    return { memberId: m.id, userId: m.userId, displayName: m.name, isHost: m.host, connected: !!m.socket, joinedAtMs: m.joinedAt, ...(m.avatar && { avatarUrl: m.avatar }) };
  }

  membership() {
    return {
      members: [...this.members.values()].map((m) => this.memberJson(m)),
      maxMembers: MAX_MEMBERS,
      hostOnlyControl: this.hostOnly,
    };
  }

  playback() {
    const time = Date.now();
    return {
      seq: this.seq,
      ...(this.track && { track: this.track }),
      queueSeq: this.queueSeq,
      queueLength: this.queueItems.length,
      queueIndex: this.queueIndex,
      isPlaying: this.playing,
      positionMs: this.position,
      anchorMs: this.anchor,
      waiting: this.waiting,
      effectivePositionMs: this.playing ? this.position + Math.max(0, time - this.anchor) : this.position,
      ...(this.startedBy && { startedBy: this.startedBy.id, startedByName: this.startedBy.name }),
      updatedAtMs: time,
    };
  }

  queue() {
    return { seq: this.queueSeq, index: this.queueIndex, items: this.queueItems };
  }

  snapshot() {
    return {
      code: this.code,
      createdAtMs: this.createdAt,
      ...this.membership(),
      playback: this.playback(),
      queue: this.queue(),
      serverMs: Date.now(),
    };
  }

  membersFrame() { return { type: "members", ...this.membership() }; }
  stateFrame() { return { type: "state", playback: this.playback() }; }
  queueFrame() { return { type: "queue", queue: this.queue() }; }

  invitePage(origin, wanted) {
    const code = wanted.toUpperCase() === this.code ? this.code : null;
    const by = [...this.members.values()].find((m) => m.host)?.name ?? "";
    let body = "<h1>This party has ended</h1>";
    let redirect = "";
    if (code) {
      const open = `intent://party?server=${encodeURIComponent(origin)}&code=${code}&by=${encodeURIComponent(by).replace(/'/g, "%27")}` +
        `#Intent;scheme=xylora;package=${PACKAGE};S.browser_fallback_url=${encodeURIComponent(DOWNLOAD_URL)};end`;
      body = `<h1>Join the party</h1><p class="code">${code}</p><a class="main" href="${open}">Open in Xylora</a>`;
      redirect = `<script>location.replace("${open}")</script>`;
    }
    const html =
      '<!doctype html><html><head><meta charset="utf-8">' +
      '<meta name="viewport" content="width=device-width,initial-scale=1"><title>Xylora party</title>' +
      "<style>body{background:#000;color:#fff;font-family:sans-serif;text-align:center;padding:48px 24px}" +
      "a{display:block;margin:16px auto;max-width:320px;padding:16px;border-radius:99px;" +
      "border:1px solid #555;color:#fff;text-decoration:none}a.main{background:#fff;color:#000}" +
      ".code{font-size:40px;letter-spacing:6px;font-weight:bold}</style></head><body>" +
      body + `<a href="${DOWNLOAD_URL}">Download Xylora</a>` + redirect + "</body></html>";
    return new Response(html, {
      status: code ? 200 : 404,
      headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" },
    });
  }
}

async function sha(text) {
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(String(text)));
  return Array.from(new Uint8Array(hash), (b) => b.toString(16).padStart(2, "0")).join("");
}

// Friends: one shared object. Sockets hibernate, so waiting online costs nothing.
export class Friends {
  constructor(ctx) {
    this.ctx = ctx;
    this.sql = ctx.storage.sql;
    this.sql.exec("CREATE TABLE IF NOT EXISTS users (id TEXT PRIMARY KEY, code TEXT UNIQUE, pid TEXT, name TEXT, avatar TEXT, tag TEXT, seen INTEGER)");
    this.sql.exec("CREATE INDEX IF NOT EXISTS pids ON users (pid)");
    this.sql.exec("CREATE TABLE IF NOT EXISTS stats (id TEXT PRIMARY KEY, data TEXT)");
    // state is seen from a: out, in, friend or blocked.
    this.sql.exec("CREATE TABLE IF NOT EXISTS links (a TEXT, b TEXT, state TEXT, PRIMARY KEY (a, b))");
  }

  rows(query, ...args) { return this.sql.exec(query, ...args).toArray(); }
  link(a, b) { return this.rows("SELECT state FROM links WHERE a = ? AND b = ?", a, b)[0]?.state; }
  set(a, b, state) { this.sql.exec("INSERT OR REPLACE INTO links VALUES (?, ?, ?)", a, b, state); }
  drop(a, b) { this.sql.exec("DELETE FROM links WHERE a = ? AND b = ?", a, b); }
  online(id, not) { return this.ctx.getWebSockets(id).some((s) => s !== not && s.readyState === 1); }
  send(id, frame) {
    for (const s of this.ctx.getWebSockets(id)) try { s.send(JSON.stringify(frame)); } catch {}
  }

  async fetch(request) {
    const key = (request.headers.get("Authorization") ?? "").replace("Bearer ", "");
    if (request.headers.get("Upgrade") !== "websocket" || key.length < 32) return fail(401, "Not allowed.");
    const id = await sha(key);
    const [client, socket] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(socket, [id]);
    socket.serializeAttachment({ id, added: 0 });
    return new Response(null, { status: 101, webSocket: client });
  }

  list(id) {
    const found = this.rows("SELECT u.id, u.name, u.tag, u.seen, l.state FROM links l JOIN users u ON u.id = l.b WHERE l.a = ?", id);
    this.send(id, {
      type: "list",
      people: found.map((p) => ({ ...p, seen: p.state === "friend" ? p.seen : 0, online: p.state === "friend" && this.online(p.id) })),
    });
  }

  presence(id, online) {
    for (const { b } of this.rows("SELECT b FROM links WHERE a = ? AND state = 'friend'", id)) {
      this.send(b, { type: "presence", id, online, seen: Date.now() });
    }
  }

  async webSocketMessage(socket, text) {
    if (typeof text !== "string" || text.length > 30000) return;
    let f;
    try { f = JSON.parse(text); } catch { return; }
    const held = socket.deserializeAttachment();
    const me = held.id;
    const user = () => this.rows("SELECT code, tag FROM users WHERE id = ?", me)[0];
    const say = (message) => this.send(me, { type: "notice", message });

    if (f.type === "hello") {
      const first = !user();
      if (first) {
        const random = crypto.getRandomValues(new Uint8Array(8));
        const code = Array.from(random, (b) => ALPHABET[b % ALPHABET.length]).join("");
        const pid = f.pid ? await sha(f.pid) : "";
        // The first account to claim a room id keeps it.
        const taken = this.rows("SELECT 1 FROM users WHERE pid = ?", pid).length > 0;
        this.sql.exec("INSERT OR IGNORE INTO users VALUES (?, ?, ?, '', NULL, '', 0)", me, code, taken ? "" : pid);
      }
      this.sql.exec("UPDATE users SET name = ? WHERE id = ?", String(f.name ?? "").slice(0, 40) || "Listener", me);
      this.send(me, { type: "me", ...user() });
      this.list(me);
      this.presence(me, true);
      return;
    }
    if (!user()) return;
    if (f.type === "avatar") {
      this.sql.exec("UPDATE users SET avatar = ?, tag = ? WHERE id = ?", avatarOf(f.avatar), String(f.tag ?? "").slice(0, 20), me);
      for (const { b } of this.rows("SELECT b FROM links WHERE a = ?", me)) this.list(b);
      return;
    }
    if (f.type === "delete") {
      const others = this.rows("SELECT b FROM links WHERE a = ?", me);
      this.sql.exec("DELETE FROM links WHERE a = ? OR b = ?", me, me);
      this.sql.exec("DELETE FROM users WHERE id = ?", me);
      this.sql.exec("DELETE FROM stats WHERE id = ?", me);
      for (const { b } of others) this.list(b);
      return socket.close(1000, "deleted");
    }

    // Listening stats: stored only while sharing is on, shown only to confirmed friends.
    if (f.type === "stats") {
      const data = String(f.data ?? "");
      if (data) this.sql.exec("INSERT OR REPLACE INTO stats VALUES (?, ?)", me, data);
      else this.sql.exec("DELETE FROM stats WHERE id = ?", me);
      return;
    }
    if (f.type === "profile") {
      const id = String(f.id ?? "");
      if (this.link(me, id) !== "friend") return;
      return this.send(me, { type: "profile", id, data: this.rows("SELECT data FROM stats WHERE id = ?", id)[0]?.data ?? "" });
    }

    if (f.type === "invite") {
      const id = String(f.id ?? "");
      if (this.link(me, id) !== "friend") return;
      if (Date.now() - (held.invited ?? 0) < 3000) return say("Wait a moment, then try again.");
      socket.serializeAttachment({ ...held, invited: Date.now() });
      if (!this.online(id)) return say("They're not online right now.");
      const { name } = this.rows("SELECT name FROM users WHERE id = ?", me)[0];
      this.send(id, { type: "invite", name, server: String(f.server ?? "").slice(0, 200), code: String(f.code ?? "").slice(0, 6) });
      return say("Invite sent.");
    }

    let other = String(f.id ?? "");
    if (f.type === "add") {
      if (Date.now() - held.added < 1000) return say("Wait a moment, then try again.");
      socket.serializeAttachment({ ...held, added: Date.now() });
      const found = f.userId
        ? this.rows("SELECT id FROM users WHERE pid = ?", String(f.userId))
        : this.rows("SELECT id FROM users WHERE code = ?", String(f.code ?? "").toUpperCase());
      other = found[0]?.id;
      if (!other) return say(f.userId ? "They haven't turned on friends yet." : "No one has that friend code.");
      if (other === me) return say("That's your own code.");
      const mine = this.link(me, other);
      if (mine === "friend") return say("You're already friends.");
      if (mine === "blocked") return say("Unblock them first.");
      // A blocked sender gets the same answer as anyone else.
      if (this.link(other, me) === "blocked") return say("Friend request sent.");
      if (mine !== "in") {
        if (this.rows("SELECT 1 FROM links WHERE a = ? AND state = 'in'", other).length >= 50) return say("Their request list is full.");
        this.set(me, other, "out");
        this.set(other, me, "in");
        say("Friend request sent.");
      } else f.type = "accept";
    }

    const mine = this.link(me, other);
    if (f.type === "accept" && mine === "in") {
      this.set(me, other, "friend");
      this.set(other, me, "friend");
    } else if (f.type === "remove" && mine) {
      this.drop(me, other);
      if (mine !== "blocked" && this.link(other, me) !== "blocked") this.drop(other, me);
    } else if (f.type === "block" && mine) {
      this.set(me, other, "blocked");
      if (this.link(other, me) !== "blocked") this.drop(other, me);
    } else if (f.type === "photo" && mine && mine !== "blocked") {
      const p = this.rows("SELECT avatar, tag FROM users WHERE id = ?", other)[0];
      if (p?.avatar) this.send(me, { type: "photo", id: other, ...p });
      return;
    } else if (f.type !== "add") return;
    this.list(me);
    this.list(other);
  }

  webSocketClose(socket) { this.left(socket); }
  webSocketError(socket) { this.left(socket); }

  left(socket) {
    const { id } = socket.deserializeAttachment();
    try { socket.close(1000); } catch {}
    if (this.online(id, socket)) return;
    this.sql.exec("UPDATE users SET seen = ? WHERE id = ?", Date.now(), id);
    this.presence(id, false);
  }
}
