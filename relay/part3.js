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
