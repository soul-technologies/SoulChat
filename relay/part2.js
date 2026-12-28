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