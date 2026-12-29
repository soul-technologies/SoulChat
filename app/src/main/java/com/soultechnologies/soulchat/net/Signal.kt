package com.soultechnologies.soulchat.net

import android.content.Context
import org.json.JSONObject

/** The app's single engine, wired to the phone's own account. */
object Signal {

    lateinit var engine: SignalEngine
        private set

    fun init(ctx: Context) {
        val store = SignalStore(ctx)
        engine = SignalEngine(store, ctx.getSharedPreferences("signal-store", Context.MODE_PRIVATE))
        engine.ensureKeys()
    }

    fun ready(): Boolean = this::engine.isInitialized

    fun bundle(): JSONObject = if (ready()) engine.bundle() else JSONObject()

    fun processBundle(peer: String, b: JSONObject): Boolean = ready() && engine.processBundle(peer, b)

    fun hasSession(peer: String): Boolean = ready() && engine.hasSession(peer)

    fun encrypt(peer: String, plain: ByteArray): JSONObject? = if (ready()) engine.encrypt(peer, plain) else null

    fun decrypt(peer: String, env: JSONObject): ByteArray? = if (ready()) engine.decrypt(peer, env) else null
}
