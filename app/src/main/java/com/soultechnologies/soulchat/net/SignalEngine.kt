package com.soultechnologies.soulchat.net

import android.content.SharedPreferences
import com.soultechnologies.soulchat.core.Crypto
import org.json.JSONArray
import org.json.JSONObject
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.kem.KEMPublicKey
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord

/**
 * One account's libsignal engine: prekeys, sessions, sealing and opening.
 * A class, not a singleton, so two independent accounts can exist in one process.
 */
class SignalEngine(val store: SignalStore, private val prefs: SharedPreferences) {

    companion object {
        const val PREKEY_BATCH = 20
        const val DEVICE = 1
    }

    private var nextPreKeyId = prefs.getInt("nextPreKeyId", 1)

    fun ensureKeys() {
        val now = System.currentTimeMillis()
        if (store.loadSignedPreKeys().isEmpty()) {
            val pair = ECKeyPair.generate()
            val sig = store.identity.privateKey.calculateSignature(pair.publicKey.serialize())
            store.storeSignedPreKey(1, SignedPreKeyRecord(1, now, pair, sig))
            val kem = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
            val kemSig = store.identity.privateKey.calculateSignature(kem.publicKey.serialize())
            store.storeKyberPreKey(1, KyberPreKeyRecord(1, now, kem, kemSig))
        }
        var available = 0
        var id = 1
        while (id < nextPreKeyId) {
            if (store.containsPreKey(id)) available++
            id++
        }
        while (available < PREKEY_BATCH) {
            val nid = nextPreKeyId++
            store.storePreKey(nid, PreKeyRecord(nid, ECKeyPair.generate()))
            available++
        }
        prefs.edit().putInt("nextPreKeyId", nextPreKeyId).apply()
    }

    fun bundle(): JSONObject {
        val signed = store.loadSignedPreKeys().maxByOrNull { it.id } ?: throw IllegalStateException("no signed prekey")
        val kyber = store.loadKyberPreKeys().maxByOrNull { it.id } ?: throw IllegalStateException("no kyber prekey")
        val preKeys = JSONArray()
        var id = 1
        var added = 0
        while (added < PREKEY_BATCH && id < nextPreKeyId) {
            if (store.containsPreKey(id)) {
                val rec = store.loadPreKey(id)
                preKeys.put(JSONObject().apply {
                    put("id", id)
                    put("pub", Crypto.b64(rec.keyPair.publicKey.serialize()))
                })
                added++
            }
            id++
        }
        return JSONObject().apply {
            put("reg", store.registrationId)
            put("dev", DEVICE)
            put("id", Crypto.b64(store.identity.publicKey.serialize()))
            put("spk", JSONObject().apply {
                put("id", signed.id)
                put("pub", Crypto.b64(signed.keyPair.publicKey.serialize()))
                put("sig", Crypto.b64(signed.signature))
            })
            put("kpk", JSONObject().apply {
                put("id", kyber.id)
                put("pub", Crypto.b64(kyber.keyPair.publicKey.serialize()))
                put("sig", Crypto.b64(kyber.signature))
            })
            put("pk", preKeys)
        }
    }

    fun processBundle(peer: String, b: JSONObject): Boolean = try {
        val spk = b.getJSONObject("spk")
        val kpk = b.getJSONObject("kpk")
        val pkList = b.optJSONArray("pk")
        val one = if (pkList != null && pkList.length() > 0) pkList.getJSONObject(0) else null
        val bundle = PreKeyBundle(
            b.getInt("reg"),
            b.getInt("dev"),
            if (one != null) one.getInt("id") else PreKeyBundle.NULL_PRE_KEY_ID,
            one?.let { ECPublicKey(Crypto.unb64(it.getString("pub"))) },
            spk.getInt("id"),
            ECPublicKey(Crypto.unb64(spk.getString("pub"))),
            Crypto.unb64(spk.getString("sig")),
            IdentityKey(Crypto.unb64(b.getString("id"))),
            kpk.getInt("id"),
            KEMPublicKey(Crypto.unb64(kpk.getString("pub"))),
            Crypto.unb64(kpk.getString("sig"))
        )
        SessionBuilder(store, store, store, store, addr(peer)).process(bundle)
        true
    } catch (e: Exception) {
        false
    }

    fun hasSession(peer: String): Boolean = store.containsSession(addr(peer))

    fun encrypt(peer: String, plain: ByteArray): JSONObject? = try {
        val msg = SessionCipher(store, store, store, store, store, addr(peer)).encrypt(plain)
        JSONObject().apply {
            put("v", 2)
            put("t", msg.type)
            put("b", Crypto.b64(msg.serialize()))
        }
    } catch (e: Exception) {
        null
    }

    fun decrypt(peer: String, env: JSONObject): ByteArray? = try {
        val body = Crypto.unb64(env.getString("b"))
        val cipher = SessionCipher(store, store, store, store, store, addr(peer))
        if (env.getInt("t") == CiphertextMessage.PREKEY_TYPE) cipher.decrypt(PreKeySignalMessage(body))
        else cipher.decrypt(SignalMessage(body))
    } catch (e: Exception) {
        null
    }

    fun identityId(): String = Crypto.b64(store.identity.publicKey.serialize())

    private fun addr(peer: String) = SignalProtocolAddress(peer, DEVICE)
}
