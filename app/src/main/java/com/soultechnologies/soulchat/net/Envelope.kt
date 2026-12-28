package com.soultechnologies.soulchat.net

import com.soultechnologies.soulchat.core.Crypto
import com.soultechnologies.soulchat.core.Identity
import org.json.JSONObject

/**
 * One sealed message. The relay sees an opaque blob: who it is for, and nothing it can open.
 *
 * Layout: { v, id, x, eph, n, ct, sig }
 *  - x    sender's long-term X25519 public key (bound by the signature)
 *  - eph  fresh X25519 public key for this message only
 *  - ct   ChaCha20-Poly1305 over the payload, key = HKDF( DH(eph, peerX) || DH(myX, peerX) )
 *  - sig  Ed25519 by the sender's identity key over (id | x | eph | n | ct)
 */
object Envelope {

    fun seal(me: Identity, peerId: String, peerX: ByteArray, payload: JSONObject): JSONObject {
        val envId = Crypto.b64(Crypto.random(16))
        val ephSeed = Crypto.random(32)
        val ephPub = Crypto.xPublic(ephSeed)
        val nonce = Crypto.random(12)

        val shared = Crypto.xShared(ephSeed, peerX) + Crypto.xShared(me.xSeed, peerX)
        val key = Crypto.hkdf(shared, nonce, "soulchat-msg-v1".toByteArray(), 32)

        val aad = (me.id + "|" + peerId + "|" + envId).toByteArray()
        val ct = Crypto.seal(key, nonce, payload.toString().toByteArray(Charsets.UTF_8), aad)

        val signed = me.id.toByteArray() + me.xPub + ephPub + nonce + ct
        val sig = me.sign(signed)

        return JSONObject().apply {
            put("v", 1)
            put("id", envId)
            put("x", Crypto.b64(me.xPub))
            put("eph", Crypto.b64(ephPub))
            put("n", Crypto.b64(nonce))
            put("ct", Crypto.b64(ct))
            put("sig", Crypto.b64(sig))
        }
    }

    /** Returns the payload, or null when anything about the envelope does not check out. */
    fun open(me: Identity, fromId: String, env: JSONObject): JSONObject? {
        return try {
            val envId = env.getString("id")
            val x = Crypto.unb64(env.getString("x"))
            val eph = Crypto.unb64(env.getString("eph"))
            val nonce = Crypto.unb64(env.getString("n"))
            val ct = Crypto.unb64(env.getString("ct"))
            val sig = Crypto.unb64(env.getString("sig"))

            val signed = fromId.toByteArray() + x + eph + nonce + ct
            if (!Crypto.edVerify(Identity.idBytes(fromId), signed, sig)) return null
            if (x.size != 32 || eph.size != 32 || nonce.size != 12) return null

            val shared = Crypto.xShared(me.xSeed, eph) + Crypto.xShared(me.xSeed, x)
            val key = Crypto.hkdf(shared, nonce, "soulchat-msg-v1".toByteArray(), 32)
            val aad = (fromId + "|" + me.id + "|" + envId).toByteArray()
            val plain = Crypto.open(key, nonce, ct, aad) ?: return null
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }
}
