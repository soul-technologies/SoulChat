var __defProp = Object.defineProperty;
var __name = (target, value) => __defProp(target, "name", { value, configurable: true });

// worker.js
var MAX_FRAME = 900 * 1024;
var MAX_QUEUE = 2e3;
var TTL_MS = 30 * 24 * 60 * 60 * 1e3;
function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), { status, headers: { "content-type": "application/json" } });
}
__name(json, "json");
function b64ToBytes(b64) {
  const s = b64.replace(/-/g, "+").replace(/_/g, "/");
  const pad = s.length % 4 ? "=".repeat(4 - s.length % 4) : "";
  const bin = atob(s + pad);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}
__name(b64ToBytes, "b64ToBytes");
function bytesToB64(bytes) {
  let bin = "";
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
__name(bytesToB64, "bytesToB64");
var worker_default = {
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
  }
};
var Inbox = class {
  static {
    __name(this, "Inbox");
  }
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
      const body = await request.json();
      return this.deliver(body.from, body.env);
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
        try {
          s.send(frame);
        } catch (e) {
        }
      }
      if (live.length > 0) return json({ delivered: true });
    }
    const count = this.sql.exec(`SELECT COUNT(*) AS n FROM q`).one().n;
    if (count >= MAX_QUEUE) return json({ error: "queue full" }, 429);
    this.sql.exec(
      `INSERT OR REPLACE INTO q (id, from_id, env, ts) VALUES (?, ?, ?, ?)`,
      JSON.parse(env).id,
      from,
      env,
      Date.now()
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
    try {
      msg = JSON.parse(typeof message === "string" ? message : new TextDecoder().decode(message));
    } catch (e) {
      return;
    }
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
      if (!await this.rateOk()) {
        socket.send(JSON.stringify({ t: "error", m: "rate" }));
        return;
      }
      const target = this.env.INBOX.get(this.env.INBOX.idFromName(msg.to));
      const res = await target.fetch("https://inbox/push", {
        method: "POST",
        body: JSON.stringify({ from: att.id, env: JSON.stringify(msg.e) })
      });
      const out = await res.json();
      socket.send(JSON.stringify({ t: "sent", id: msg.e.id }));
      socket.send(JSON.stringify({ t: "presence", id: msg.to, online: !!out.delivered }));
      return;
    }
    if (msg.t === "got" && Array.isArray(msg.ids)) {
      for (const id of msg.ids.slice(0, 200)) this.sql.exec(`DELETE FROM q WHERE id = ?`, String(id));
      return;
    }
  }
  async rateOk() {
    const now = Date.now();
    const row = this.sql.exec(`SELECT n FROM log WHERE ts > ?`, now - 6e4).toArray();
    const used = row.reduce((a, r) => a + r.n, 0);
    if (used > 600) return false;
    this.sql.exec(`INSERT INTO log (ts, n) VALUES (?, 1)`, now);
    this.sql.exec(`DELETE FROM log WHERE ts < ?`, now - 12e4);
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
};

// ../../../tmp/relaytest/node_modules/wrangler/templates/middleware/middleware-ensure-req-body-drained.ts
var drainBody = /* @__PURE__ */ __name(async (request, env, _ctx, middlewareCtx) => {
  try {
    return await middlewareCtx.next(request, env);
  } finally {
    try {
      if (request.body !== null && !request.bodyUsed) {
        const reader = request.body.getReader();
        while (!(await reader.read()).done) {
        }
      }
    } catch (e) {
      console.error("Failed to drain the unused request body.", e);
    }
  }
}, "drainBody");
var middleware_ensure_req_body_drained_default = drainBody;

// ../../../tmp/relaytest/node_modules/wrangler/templates/middleware/middleware-miniflare3-json-error.ts
function reduceError(e) {
  return {
    name: e?.name,
    message: e?.message ?? String(e),
    stack: e?.stack,
    cause: e?.cause === void 0 ? void 0 : reduceError(e.cause)
  };
}
__name(reduceError, "reduceError");
var jsonError = /* @__PURE__ */ __name(async (request, env, _ctx, middlewareCtx) => {
  try {
    return await middlewareCtx.next(request, env);
  } catch (e) {
    const error = reduceError(e);
    const body = JSON.stringify(error);
    const headers = {
      "Content-Type": "application/json",
      "MF-Experimental-Error-Stack": "true"
    };
    const encoded = encodeURIComponent(body);
    if (encoded.length <= 8192) {
      headers["MF-Experimental-Error-Stack-Payload"] = encoded;
    }
    return new Response(body, { status: 500, headers });
  }
}, "jsonError");
var middleware_miniflare3_json_error_default = jsonError;

// .wrangler/tmp/bundle-AXgn62/middleware-insertion-facade.js
var __INTERNAL_WRANGLER_MIDDLEWARE__ = [
  middleware_ensure_req_body_drained_default,
  middleware_miniflare3_json_error_default
];
var middleware_insertion_facade_default = worker_default;

// ../../../tmp/relaytest/node_modules/wrangler/templates/middleware/common.ts
var __facade_middleware__ = [];
function __facade_register__(...args) {
  __facade_middleware__.push(...args.flat());
}
__name(__facade_register__, "__facade_register__");
function __facade_invokeChain__(request, env, ctx, dispatch, middlewareChain) {
  const [head, ...tail] = middlewareChain;
  const middlewareCtx = {
    dispatch,
    next(newRequest, newEnv) {
      return __facade_invokeChain__(newRequest, newEnv, ctx, dispatch, tail);
    }
  };
  return head(request, env, ctx, middlewareCtx);
}
__name(__facade_invokeChain__, "__facade_invokeChain__");
function __facade_invoke__(request, env, ctx, dispatch, finalMiddleware) {
  return __facade_invokeChain__(request, env, ctx, dispatch, [
    ...__facade_middleware__,
    finalMiddleware
  ]);
}
__name(__facade_invoke__, "__facade_invoke__");

// .wrangler/tmp/bundle-AXgn62/middleware-loader.entry.ts
var __Facade_ScheduledController__ = class ___Facade_ScheduledController__ {
  constructor(scheduledTime, cron, noRetry) {
    this.scheduledTime = scheduledTime;
    this.cron = cron;
    this.#noRetry = noRetry;
  }
  scheduledTime;
  cron;
  static {
    __name(this, "__Facade_ScheduledController__");
  }
  #noRetry;
  noRetry() {
    if (!(this instanceof ___Facade_ScheduledController__)) {
      throw new TypeError("Illegal invocation");
    }
    this.#noRetry();
  }
};
function wrapExportedHandler(worker) {
  if (__INTERNAL_WRANGLER_MIDDLEWARE__ === void 0 || __INTERNAL_WRANGLER_MIDDLEWARE__.length === 0) {
    return worker;
  }
  for (const middleware of __INTERNAL_WRANGLER_MIDDLEWARE__) {
    __facade_register__(middleware);
  }
  const fetchDispatcher = /* @__PURE__ */ __name(function(request, env, ctx) {
    if (worker.fetch === void 0) {
      throw new Error("Handler does not export a fetch() function.");
    }
    return worker.fetch(request, env, ctx);
  }, "fetchDispatcher");
  return {
    ...worker,
    fetch(request, env, ctx) {
      const dispatcher = /* @__PURE__ */ __name(function(type, init) {
        if (type === "scheduled" && worker.scheduled !== void 0) {
          const controller = new __Facade_ScheduledController__(
            Date.now(),
            init.cron ?? "",
            () => {
            }
          );
          return worker.scheduled(controller, env, ctx);
        }
      }, "dispatcher");
      return __facade_invoke__(request, env, ctx, dispatcher, fetchDispatcher);
    }
  };
}
__name(wrapExportedHandler, "wrapExportedHandler");
function wrapWorkerEntrypoint(klass) {
  if (__INTERNAL_WRANGLER_MIDDLEWARE__ === void 0 || __INTERNAL_WRANGLER_MIDDLEWARE__.length === 0) {
    return klass;
  }
  for (const middleware of __INTERNAL_WRANGLER_MIDDLEWARE__) {
    __facade_register__(middleware);
  }
  return class extends klass {
    #fetchDispatcher = /* @__PURE__ */ __name((request, env, ctx) => {
      this.env = env;
      this.ctx = ctx;
      if (super.fetch === void 0) {
        throw new Error("Entrypoint class does not define a fetch() function.");
      }
      return super.fetch(request);
    }, "#fetchDispatcher");
    #dispatcher = /* @__PURE__ */ __name((type, init) => {
      if (type === "scheduled" && super.scheduled !== void 0) {
        const controller = new __Facade_ScheduledController__(
          Date.now(),
          init.cron ?? "",
          () => {
          }
        );
        return super.scheduled(controller);
      }
    }, "#dispatcher");
    fetch(request) {
      return __facade_invoke__(
        request,
        this.env,
        this.ctx,
        this.#dispatcher,
        this.#fetchDispatcher
      );
    }
  };
}
__name(wrapWorkerEntrypoint, "wrapWorkerEntrypoint");
var WRAPPED_ENTRY;
if (typeof middleware_insertion_facade_default === "object") {
  WRAPPED_ENTRY = wrapExportedHandler(middleware_insertion_facade_default);
} else if (typeof middleware_insertion_facade_default === "function") {
  WRAPPED_ENTRY = wrapWorkerEntrypoint(middleware_insertion_facade_default);
}
var middleware_loader_entry_default = WRAPPED_ENTRY;
export {
  Inbox,
  __INTERNAL_WRANGLER_MIDDLEWARE__,
  middleware_loader_entry_default as default
};
//# sourceMappingURL=worker.js.map
