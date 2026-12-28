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
  }

  async fetch(request) {
    const url = new URL(request.url);

    if (url.pathname === "/push") {
      // another phone's inbox handing us mail
      const body = await request.json();