// Private updates: the admin sends an APK (or link) to a Telegram bot and gets a code.
const CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const DAYS = 7;
const json = (body, status = 200) => Response.json(body, { status });
const api = (env, method, body) =>
  fetch(`https://api.telegram.org/bot${env.TG_TOKEN}/${method}`, {
    method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body),
  }).then((r) => r.json());

const MENU = { inline_keyboard: [
  [{ text: "New code: one phone", callback_data: "one" }],
  [{ text: "New code: many phones", callback_data: "many" }],
  [{ text: "My codes", callback_data: "list" }],
] };

const PAGE = `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Upload APK</title><body style="font-family:sans-serif;padding:24px">
<h2>Upload APK</h2><p>Up to 100 MB. Keep this page open.</p>
<input type="file" id="f" accept=".apk"><p id="s"></p>
<script>
f.onchange = () => {
  const file = f.files[0];
  if (!file) return;
  if (!/\\.apk$/i.test(file.name)) return s.textContent = "Choose an .apk file.";
  if (file.size > 100e6) return s.textContent = "That file is over 100 MB.";
  f.disabled = true;
  const x = new XMLHttpRequest();
  x.open("PUT", location.pathname + "?name=" + encodeURIComponent(file.name));
  x.upload.onprogress = (e) => s.textContent = "Uploading " + Math.round(e.loaded * 100 / e.total) + "%";
  x.onload = x.onerror = () => {
    let message = "Upload failed. Choose the file again.";
    try { message = JSON.parse(x.responseText).message; } catch {}
    s.textContent = message;
    f.disabled = x.status === 200;
  };
  x.send(file);
};
</script>`;

export class Updates {
  constructor(ctx, env) { this.store = ctx.storage; this.env = env; }

  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/telegram") return this.telegram(request);
    if (url.pathname.startsWith("/upload/")) return this.upload(request, url);
    const [, , code = "", file] = url.pathname.split("/");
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
    if (item.r2) {
      const object = await this.env.APKS.get(item.r2);
      if (!object) return json({ message: "The file is gone." }, 404);
      return new Response(object.body, {
        headers: { "content-type": "application/vnd.android.package-archive", "content-length": String(object.size) },
      });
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
    const name = (url.searchParams.get("name") ?? "").slice(0, 100);
    const size = Number(request.headers.get("content-length"));
    if (request.method !== "PUT" || !/\.apk$/i.test(name) || !size || size > 100e6) return json({ message: "Send an .apk up to 100 MB." }, 400);
    // Clear out files whose codes have expired.
    for (const [k, v] of await this.store.list({ prefix: "code:" })) {
      if (v.expires > Date.now()) continue;
      if (v.r2) await this.env.APKS.delete(v.r2);
      await this.store.delete(k);
    }
    const r2 = `${crypto.randomUUID()}.apk`;
    await this.env.APKS.put(r2, request.body);
    // The link works for one finished upload.
    if (!(await this.store.delete(key))) {
      await this.env.APKS.delete(r2);
      return json({ message: "This link was already used." }, 409);
    }
    const code = await this.publish({ r2, name, note: "", once: ticket.once });
    await api(this.env, "sendMessage", { chat_id: ticket.chat, text: `${name} uploaded.\nCode: ${code}\nWorks for ${DAYS} days.` });
    return json({ message: `Done. Your code is ${code}` });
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
    if (from !== String(this.env.TG_ADMIN_ID ?? "")) {
      await say(`This bot is private. Your Telegram ID is ${from}.`);
      return json({});
    }

    const text = message.text ?? "";
    const doc = update.message?.document;
    if (press?.data === "list") {
      const all = [...(await this.store.list({ prefix: "code:" }))];
      const lines = all.filter(([, v]) => v.expires > Date.now()).slice(-30)
        .map(([k, v]) => `${k.slice(5)}  ${v.name}  ${v.once ? (v.device ? "used" : "one phone") : "many"}`);
      await say(lines.length ? `${lines.join("\n")}\n\nRemove one with /delete CODE` : "No active codes.");
    } else if (press) {
      await this.store.put("mode", press.data);
      const token = crypto.randomUUID();
      await this.store.put(`upload:${token}`, { once: press.data !== "many", chat: message.chat.id, expires: Date.now() + 3600000 });
      await say(`Send the APK here if it's up to 20 MB.\n\nBigger? Upload it on this page (up to 100 MB, link lasts 1 hour):\n${new URL(request.url).origin}/upload/${token}`);
    } else if (text.startsWith("/delete ")) {
      const key = `code:${text.slice(8).trim().toUpperCase()}`;
      const item = await this.store.get(key);
      if (item?.r2) await this.env.APKS.delete(item.r2);
      const gone = await this.store.delete(key);
      await say(gone ? "Deleted." : "No such code.");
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
      await say("What do you want to do?", { reply_markup: MENU });
    }
    return json({});
  }
}
