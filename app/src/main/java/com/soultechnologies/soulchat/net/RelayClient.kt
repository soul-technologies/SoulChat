package com.soultechnologies.soulchat.net

import android.os.Handler
import android.os.Looper
import com.soultechnologies.soulchat.core.Crypto
import com.soultechnologies.soulchat.core.Identity
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The socket to the relay. Sign in with a signature over the relay's challenge; nothing else.
 * The relay only ever sees ciphertext envelopes addressed by ID.
 */
class RelayClient(
    private val url: String,
    private val identity: Identity,
    private val listener: Listener
) {

    interface Listener {
        fun onState(state: State)
        fun onEnvelope(fromId: String, env: JSONObject)
        fun onPresence(peerId: String, online: Boolean)
        fun onOnlinePeers(ids: List<String>)
        fun onSent(envId: String)
        fun onKeys(peer: String, bundle: JSONObject)
        fun onKeysLow()
    }

    enum class State { OFFLINE, CONNECTING, ONLINE }

    private val http = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val main = Handler(Looper.getMainLooper())
    private var ws: WebSocket? = null
    private var retry = 0
    private var stopped = false
    private var state = State.OFFLINE

    fun start() {
        stopped = false
        connect()
    }

    fun stop() {
        stopped = true
        runCatching { ws?.close(1000, "bye") }
        ws = null
        setState(State.OFFLINE)
    }

    private fun connect() {
        setState(State.CONNECTING)
        val req = Request.Builder().url(url).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                retry = 0
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handle(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                setState(State.OFFLINE)
                scheduleRetry()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                setState(State.OFFLINE)
                scheduleRetry()
            }
        })
    }

    private fun scheduleRetry() {
        if (stopped) return
        retry = minOf(retry + 1, 6)
        val delay = (1000L * (1 shl (retry - 1))).coerceAtMost(30_000L)
        main.postDelayed({ if (!stopped) connect() }, delay)
    }

    private fun handle(text: String) {
        try {
            val o = JSONObject(text)
            when (o.optString("t")) {
                "challenge" -> {
                    val nonce = Crypto.unb64(o.getString("n"))
                    val sig = identity.sign(nonce)
                    send(JSONObject().apply {
                        put("t", "auth")
                        put("id", identity.id)
                        put("sig", Crypto.b64(sig))
                    })
                }
                "ready" -> setState(State.ONLINE)
                "env" -> {
                    val from = o.getString("from")
                    val env = o.getJSONObject("e")
                    listener.onEnvelope(from, env)
                    send(JSONObject().apply {
                        put("t", "got")
                        put("ids", org.json.JSONArray().put(env.optString("id")))
                    })
                }
                "presence" -> listener.onPresence(o.getString("id"), o.optBoolean("online"))
                "peers" -> {
                    val arr = o.optJSONArray("online") ?: return
                    val ids = ArrayList<String>()
                    for (i in 0 until arr.length()) ids.add(arr.getString(i))
                    listener.onOnlinePeers(ids)
                }
                "sent" -> listener.onSent(o.optString("id"))
                "keys" -> {
                    val id = o.optString("id")
                    val b = o.optJSONObject("b")
                    if (b != null && id.isNotEmpty()) listener.onKeys(id, b)
                }
                "keys-low" -> listener.onKeysLow()
                "error" -> {
                    // the relay refused something (rate limit, bad frame). Drop the socket and
                    // come back on a timer; staying "offline" on a live socket stops all sending.
                    setState(State.OFFLINE)
                    runCatching { ws?.close(1000, "error") }
                    ws = null
                    scheduleRetry()
                }
            }
        } catch (e: Exception) {
            // a malformed frame is ignored; the socket stays up
        }
    }

    fun sendEnvelope(toId: String, env: JSONObject): Boolean {
        val sock = ws ?: return false
        val frame = JSONObject().apply {
            put("t", "send")
            put("to", toId)
            put("e", env)
        }
        return sock.send(frame.toString())
    }

    fun publishKeys(bundle: JSONObject) {
        send(JSONObject().apply { put("t", "keys"); put("b", bundle) })
    }

    fun requestKeys(peer: String) {
        send(JSONObject().apply { put("t", "keys-get"); put("id", peer) })
    }

    private fun send(o: JSONObject) {
        ws?.send(o.toString())
    }

    private fun setState(s: State) {
        if (state == s) return
        state = s
        main.post { listener.onState(s) }
    }

    fun currentState(): State = state
}
