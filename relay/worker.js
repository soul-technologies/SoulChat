/**
 * SoulChat relay: the smallest thing that lets two phones find each other and drop sealed mail.
 *
 * It authenticates a phone by a signature over a random challenge, keeps the sealed envelopes a
 * phone has not fetched yet (30 days at most, deleted the moment the phone takes them), and tells a
 * sender whether the other phone is connected. It cannot open anything it carries.
 */

const MAX_FRAME = 900 * 1024;
const MAX_QUEUE = 2000;
const TTL_MS = 30 * 24 * 60 * 60 * 1000;

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), { status, headers: { "content-type": "application/json" } });
}

function b64ToBytes(b64) {
  const s = b64.replace(/-/g, "+").replace(/_/g, "/");
  const pad = s.length % 4 ? "=".repeat(4 - (s.length % 4)) : "";
  const bin = atob(s + pad);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function bytesToB64(bytes) {
  let bin = "";
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/health") {
      return json({ ok: true, service: "soulchat-relay", time: Date.now() });
    }
    if (url.pathname === "/ws") {
      const id = url.searchParams.get("id") || "";
      if (!id || id.length > 64) return new Response("missing id", { status: 400 });
      const stub = env.INBOX.get(env.INBOX.idFromName(id));
      return stub.fetch(request);
    }
    return new Response("SoulChat relay. Connect at /ws?id=<your id>.", { status: 200 });
  },
};

export class Inbox {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.sql = state.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS q (id TEXT PRIMARY KEY, from_id TEXT, env TEXT, ts INTEGER)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS log (ts INTEGER, n INTEGER)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS keys (id TEXT PRIMARY KEY, bundle TEXT, ts INTEGER)`);
  }

  async fetch(request) {
    const url = new URL(request.url);

    if (url.pathname === "/push") {
      // another phone's inbox handing us mail
      const body = await request.json();
      return this.deliver(body.from, body.env);
    }
    if (url.pathname === "/keys") {
      // the owner publishing what others need to start a session with them
      const body = await request.json();
      this.sql.exec(
        `INSERT OR REPLACE INTO keys (id, bundle, ts) VALUES ('self', ?, ?)`,
        JSON.stringify(body.bundle), Date.now()
      );
      return json({ ok: true });
    }
    if (url.pathname === "/keys-take") {
      // someone wants to open a session with us: hand out the bundle with one one-time prekey
      const row = this.sql.exec(`SELECT bundle FROM keys WHERE id = 'self'`).toArray()[0];
      if (!row) return json({ error: "no bundle" }, 404);
      const bundle = JSON.parse(row.bundle);
      const pre = Array.isArray(bundle.pk) ? bundle.pk : [];
      const taken = pre.shift();
      bundle.pk = pre;
      this.sql.exec(`UPDATE keys SET bundle = ? WHERE id = 'self'`, JSON.stringify(bundle));
      if (pre.length < 5) {
        for (const s of this.sockets()) {
          try { s.send(JSON.stringify({ t: "keys-low" })); } catch (e) {}
        }
      }
      return json({ bundle: taken ? { ...bundle, pk: [taken] } : { ...bundle, pk: [] } });
    }
    if (url.pathname === "/presence") {
      return json({ online: this.sockets().length > 0 });
    }
    if (request.headers.get("Upgrade") !== "websocket") {
      return new Response("expected websocket", { status: 400 });
    }
    return this.accept();
  }

  sockets() {
    return this.state.getWebSockets();
  }

  accept() {
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    const challenge = bytesToB64(crypto.getRandomValues(new Uint8Array(32)));
    this.state.acceptWebSocket(server);
    server.serializeAttachment({ authed: false, challenge });
    server.send(JSON.stringify({ t: "challenge", n: challenge }));
    return new Response(null, { status: 101, webSocket: client });
  }

  async deliver(from, env) {
    const frame = JSON.stringify({ t: "env", from, e: JSON.parse(env) });
    const live = this.sockets().filter((s) => s.deserializeAttachment()?.authed);
    if (live.length > 0) {
      for (const s of live) {
        try { s.send(frame); } catch (e) { /* socket died; fall through to queue */ }
      }
      if (live.length > 0) return json({ delivered: true });
    }
    const count = this.sql.exec(`SELECT COUNT(*) AS n FROM q`).one().n;
    if (count >= MAX_QUEUE) return json({ error: "queue full" }, 429);
    this.sql.exec(
      `INSERT OR REPLACE INTO q (id, from_id, env, ts) VALUES (?, ?, ?, ?)`,
      JSON.parse(env).id, from, env, Date.now()
    );
    return json({ delivered: false });
  }

  async flush(socket) {
    this.sql.exec(`DELETE FROM q WHERE ts < ?`, Date.now() - TTL_MS);
    const rows = this.sql.exec(`SELECT id, from_id, env FROM q ORDER BY ts LIMIT 200`).toArray();
    for (const r of rows) {
      try {
        socket.send(JSON.stringify({ t: "env", from: r.from_id, e: JSON.parse(r.env) }));
      } catch (e) {
        return;
      }
    }
  }

  async webSocketMessage(socket, message) {
    let msg;
    try { msg = JSON.parse(typeof message === "string" ? message : new TextDecoder().decode(message)); }
    catch (e) { return; }
    const att = socket.deserializeAttachment() || {};

    if (!att.authed) {
      if (msg.t !== "auth" || typeof msg.id !== "string" || typeof msg.sig !== "string") return;
      const ok = await this.verify(msg.id, att.challenge, msg.sig);
      if (!ok) {
        socket.send(JSON.stringify({ t: "error", m: "auth" }));
        socket.close(1008, "auth");
        return;
      }
      socket.serializeAttachment({ authed: true, id: msg.id });
      socket.send(JSON.stringify({ t: "ready" }));
      await this.flush(socket);
      return;
    }

    if (typeof message === "string" && message.length > MAX_FRAME) return;

    if (msg.t === "send" && typeof msg.to === "string" && msg.e) {
      if (!(await this.rateOk())) {
        socket.send(JSON.stringify({ t: "error", m: "rate" }));
        return;
      }
      const target = this.env.INBOX.get(this.env.INBOX.idFromName(msg.to));
      const res = await target.fetch("https://inbox/push", {
        method: "POST",
        body: JSON.stringify({ from: att.id, env: JSON.stringify(msg.e) }),
      });
      const out = await res.json();
      socket.send(JSON.stringify({ t: "sent", id: msg.e.id }));
      socket.send(JSON.stringify({ t: "presence", id: msg.to, online: !!out.delivered }));
      return;
    }

    if (msg.t === "keys" && msg.b) {
      this.sql.exec(
        `INSERT OR REPLACE INTO keys (id, bundle, ts) VALUES ('self', ?, ?)`,
        JSON.stringify(msg.b), Date.now()
      );
      return;
    }

    if (msg.t === "keys-get" && typeof msg.id === "string") {
      const target = this.env.INBOX.get(this.env.INBOX.idFromName(msg.id));
      const res = await target.fetch("https://inbox/keys-take", { method: "POST" });
      if (res.ok) {
        const out = await res.json();
        socket.send(JSON.stringify({ t: "keys", id: msg.id, b: out.bundle }));
      }
      return;
    }

    if (msg.t === "got" && Array.isArray(msg.ids)) {
      for (const id of msg.ids.slice(0, 200)) this.sql.exec(`DELETE FROM q WHERE id = ?`, String(id));
      return;
    }
  }

  async rateOk() {
    const now = Date.now();
    const row = this.sql.exec(`SELECT n FROM log WHERE ts > ?`, now - 60000).toArray();
    const used = row.reduce((a, r) => a + r.n, 0);
    if (used > 600) return false;
    this.sql.exec(`INSERT INTO log (ts, n) VALUES (?, 1)`, now);
    this.sql.exec(`DELETE FROM log WHERE ts < ?`, now - 120000);
    return true;
  }

  async verify(id, challenge, sig) {
    try {
      const raw = b64ToBytes(id);
      if (raw.length !== 32) return false;
      const key = await crypto.subtle.importKey("raw", raw, { name: "Ed25519" }, false, ["verify"]);
      return await crypto.subtle.verify("Ed25519", key, b64ToBytes(sig), b64ToBytes(challenge));
    } catch (e) {
      return false;
    }
  }
}
