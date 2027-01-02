// Private updates: the admin sends an APK (or link) to a Telegram bot and gets a code.
const CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const DAYS = 7;
const json = (body, status = 200) => Response.json(body, { status });
const api = (env, method, body) =>
  fetch(`https://api.telegram.org/bot${env.TG_TOKEN}/${method}`, {
    method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body),
  }).then((r) => r.json());

const MENU = { inline_keyboard: [
  [{ text: "📱 New code: one phone", callback_data: "one" }],
  [{ text: "👥 New code: many phones", callback_data: "many" }],
  [{ text: "🔑 My codes", callback_data: "list" }],
] };

const PAGE = `<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Upload APK</title>
<style>
:root{color-scheme:dark light;--bg:#0b1220;--card:#121c30;--bd:#2a3a58;--fg:#e8eef9;--mut:#9fb0cc;--acc:#3dd6b0}
@media(prefers-color-scheme:light){:root{--bg:#eef3f8;--card:#fff;--bd:#c9d5e6;--fg:#14203a;--mut:#506080;--acc:#00806a}}
body{margin:0;padding:24px 16px;background:var(--bg);color:var(--fg);font:16px/1.5 system-ui,sans-serif}
main{max-width:420px;margin:auto;background:var(--card);border:1px solid var(--bd);border-radius:16px;padding:22px}
h1{margin:0;font-size:1.4rem}p{color:var(--mut);overflow-wrap:anywhere}
label{display:block;text-align:center;padding:28px 12px;border:2px dashed var(--bd);border-radius:12px;font-weight:600;color:var(--acc)}
input{display:none}progress{width:100%;height:12px;accent-color:var(--acc)}
</style>
<main><h1>📦 Upload APK</h1><p>Up to 200 MB. Keep this page open.</p>
<label>Tap to choose your APK<input type="file" id="f" accept=".apk"></label>
<progress id="bar" max="100" value="0" hidden></progress><p id="s"></p></main>
<script>
f.onchange = async () => {
  const file = f.files[0];
  if (!file) return;
  if (!/\\.apk$/i.test(file.name)) return s.textContent = "Choose an .apk file.";
  if (file.size > 200e6) return s.textContent = "That file is over 200 MB.";
  f.disabled = true;
  bar.hidden = false;
  const size = 4000000, count = Math.ceil(file.size / size), sent = [], began = Date.now();
  const put = (i) => new Promise((done, fail) => {
    const x = new XMLHttpRequest();
    x.open("PUT", location.pathname + "?part=" + i);
    x.upload.onprogress = (e) => {
      sent[i] = e.loaded;
      const total = sent.reduce((a, b) => a + (b || 0), 0);
      bar.value = total * 100 / file.size;
      s.textContent = file.name + " · " + Math.floor(bar.value) + "% · " + (total / 1000 / (Date.now() - began + 1)).toFixed(1) + " MB/s";
    };
    x.onload = () => x.status === 200 ? done() : fail(new Error("Server said " + x.status + "."));
    x.onerror = () => fail(new Error("Connection lost."));
    x.send(file.slice(i * size, (i + 1) * size));
  });
  let next = 0;
  const worker = async () => {
    while (next < count) {
      const i = next++;
      await put(i).catch(() => put(i)).catch(() => put(i));
    }
  };
  try {
    await Promise.all([worker(), worker(), worker()]);
    s.textContent = "Making your code…";
    const r = await fetch(location.pathname + "?size=" + file.size + "&name=" + encodeURIComponent(file.name), { method: "POST" });
    const body = await r.json();
    if (!r.ok) throw new Error(body.message);
    s.textContent = "✅ " + body.message;
  } catch (e) {
    s.textContent = "Upload failed: " + e.message + " Choose the file again.";
    f.disabled = false;
  }
};
</script>`;

export class Updates {
  constructor(ctx, env) {
    this.store = ctx.storage;
    this.env = env;
    // Uploaded APKs are kept here in 1 MB rows, so no R2 bucket is needed.
    this.store.sql.exec("CREATE TABLE IF NOT EXISTS parts (id TEXT, n INTEGER, data BLOB, PRIMARY KEY (id, n))");
  }

  drop(id) { this.store.sql.exec("DELETE FROM parts WHERE id = ?", id); }

  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/telegram") return this.telegram(request);
    if (url.pathname.startsWith("/upload/")) return this.upload(request, url);
    const [, , , code = "", file] = url.pathname.split("/");
    const key = `code:${code.toUpperCase()}`;
    const item = await this.store.get(key);
    if (!item || item.expires < Date.now()) return json({ message: "Wrong or expired code." }, 404);
    const device = url.searchParams.get("device") ?? "";
    if (device.length < 8) return json({ message: "Not allowed." }, 403);
    if (item.once) {
      // The first phone to use the code keeps it, so a failed download can be retried.
      if (item.device && item.device !== device) return json({ message: "This code was already used." }, 403);
      if (!item.device) await this.store.put(key, { ...item, device });
    }
    if (file !== "apk") {
      return json({
        version: item.name, versionCode: 0, sha256: "", changelog: item.note,
        apkUrl: `${url.origin}/api/private-update/${code}/apk?device=${encodeURIComponent(device)}`,
      });
    }
    if (item.link) return Response.redirect(item.link, 302);
    if (item.parts) {
      const sql = this.store.sql;
      let n = 0;
      // One row at a time, so a large APK never sits in memory.
      return new Response(new ReadableStream({
        pull(controller) {
          const row = sql.exec("SELECT data FROM parts WHERE id = ? AND n = ?", item.parts, n++).toArray()[0];
          if (row) controller.enqueue(new Uint8Array(row.data));
          else controller.close();
        },
      }), { headers: { "content-type": "application/vnd.android.package-archive", "content-length": String(item.size) } });
    }
    const found = await api(this.env, "getFile", { file_id: item.fileId });
    if (!found.ok) return json({ message: "Telegram couldn't provide the file." }, 502);
    // Streamed through the worker, so the bot token never reaches the phone.
    const apk = await fetch(`https://api.telegram.org/file/bot${this.env.TG_TOKEN}/${found.result.file_path}`);
    const headers = { "content-type": "application/vnd.android.package-archive" };
    if (apk.headers.get("content-length")) headers["content-length"] = apk.headers.get("content-length");
    return new Response(apk.body, { status: apk.status, headers });
  }

  async upload(request, url) {
    const key = `upload:${url.pathname.split("/")[2]}`;
    const ticket = await this.store.get(key);
    if (!ticket || ticket.expires < Date.now()) return json({ message: "This link expired. Ask the bot for a new one." }, 404);
    if (request.method === "GET") return new Response(PAGE, { headers: { "content-type": "text/html; charset=utf-8" } });
    const id = key.slice(7);
    if (request.method === "PUT") {
      const part = Number(url.searchParams.get("part"));
      const data = await request.arrayBuffer();
      if (!Number.isInteger(part) || part < 0 || part >= 50 || data.byteLength > 4000000) return json({ message: "Bad part." }, 400);
      if (part === 0) await this.cleanup(id);
      // Sent in 4 MB pieces for speed, saved as 1 MB rows.
      for (let k = 0; k * 1000000 < data.byteLength; k++) {
        this.store.sql.exec("INSERT OR REPLACE INTO parts VALUES (?, ?, ?)", id, part * 4 + k, data.slice(k * 1000000, (k + 1) * 1000000));
      }
      return json({});
    }
    const name = (url.searchParams.get("name") ?? "").slice(0, 100);
    const size = Number(url.searchParams.get("size"));
    const stored = this.store.sql.exec("SELECT SUM(LENGTH(data)) AS total FROM parts WHERE id = ?", id).toArray()[0].total;
    if (request.method !== "POST" || !/\.apk$/i.test(name) || !size || stored !== size) return json({ message: "The file didn't arrive whole." }, 400);
    // The link works for one finished upload.
    if (!(await this.store.delete(key))) return json({ message: "This link was already used." }, 409);
    const code = await this.publish({ parts: id, size, name, note: "", once: ticket.once });
    await api(this.env, "sendMessage", { chat_id: ticket.chat, text: `${name} uploaded.\nCode: ${code}\nWorks for ${DAYS} days.` });
    return json({ message: `Done. Your code is ${code}` });
  }

  // Removes expired codes, then any stored file that no code points to.
  async cleanup(current) {
    const keep = new Set([current]);
    for (const [k, v] of await this.store.list({ prefix: "code:" })) {
      if (v.expires < Date.now()) await this.store.delete(k);
      else if (v.parts) keep.add(v.parts);
    }
    for (const { id } of this.store.sql.exec("SELECT DISTINCT id FROM parts").toArray()) {
      if (!keep.has(id)) this.drop(id);
    }
  }

  async publish(item) {
    const code = Array.from(crypto.getRandomValues(new Uint8Array(10)), (b) => CHARS[b % CHARS.length]).join("");
    await this.store.put(`code:${code}`, { ...item, expires: Date.now() + DAYS * 86400000 });
    return code;
  }

  async telegram(request) {
    const secret = request.headers.get("x-telegram-bot-api-secret-token");
    if (!this.env.TG_SECRET || secret !== this.env.TG_SECRET) return json({}, 403);
    const update = await request.json();
    const press = update.callback_query;
    const message = press?.message ?? update.message;
    const from = String((press ?? update.message)?.from?.id ?? "");
    if (!message || message.chat.type !== "private") return json({});
    const say = (text, extra) => api(this.env, "sendMessage", { chat_id: message.chat.id, text, ...extra });
    if (press) await api(this.env, "answerCallbackQuery", { callback_query_id: press.id });
    // Only the admin can publish. Anyone else just learns their own ID.
    const admins = `${this.env.ADMIN_IDS ?? ""},${this.env.TG_ADMIN_ID ?? ""}`.split(/[,\s]+/).filter(Boolean);
    if (!admins.includes(from)) {
      await say(`This bot is private. Your Telegram ID is ${from}.`);
      return json({});
    }

    const text = message.text ?? "";
    const doc = update.message?.document;
    const active = async () => [...(await this.store.list({ prefix: "code:" }))].filter(([, v]) => v.expires > Date.now());
    const remove = async (code) => {
      const item = await this.store.get(`code:${code}`);
      if (item?.parts) this.drop(item.parts);
      return this.store.delete(`code:${code}`);
    };
    if (press?.data?.startsWith("del:")) {
      await say((await remove(press.data.slice(4))) ? "🗑 Deleted." : "That code is already gone.");
    } else if (press?.data === "list") {
      const all = (await active()).slice(-20);
      await say(all.length ? "🔑 Active codes. Tap one to delete it." : "No active codes.", {
        reply_markup: { inline_keyboard: all.map(([k, v]) => [{
          text: `🗑 ${k.slice(5)} · ${v.once ? (v.device ? "used" : "1 phone") : "many"} · ${v.name}`,
          callback_data: `del:${k.slice(5)}`,
        }]) },
      });
    } else if (press) {
      await this.store.put("mode", press.data);
      const token = crypto.randomUUID();
      await this.store.put(`upload:${token}`, { once: press.data !== "many", chat: message.chat.id, expires: Date.now() + 3600000 });
      await say(`Send the APK here if it's up to 20 MB.\n\nBigger? Upload it on this page (up to 200 MB, link lasts 1 hour):\n${new URL(request.url).origin}/upload/${token}`);
    } else if (text.startsWith("/delete ")) {
      await say((await remove(text.slice(8).trim().toUpperCase())) ? "Deleted." : "No such code.");
    } else if (doc || text.startsWith("https://")) {
      if (doc && !/\.apk$/i.test(doc.file_name ?? "")) await say("That isn't an .apk file.");
      else if (doc && doc.file_size > 20 * 1024 * 1024) await say("Too big for Telegram. Send /start and use the upload page.");
      else {
        const code = await this.publish({
          fileId: doc?.file_id, link: doc ? "" : text.trim(),
          name: doc?.file_name ?? "private build", note: message.caption ?? "",
          once: (await this.store.get("mode")) !== "many",
        });
        await say(`Code: ${code}\nWorks for ${DAYS} days.`);
      }
    } else {
      await say(`🛠 Update panel\n\nActive codes: ${(await active()).length}`, { reply_markup: MENU });
    }
    return json({});
  }
}
