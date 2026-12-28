package com.soultechnologies.soulchat.net

import android.content.Context
import com.soultechnologies.soulchat.core.Bip39
import com.soultechnologies.soulchat.core.Crypto
import com.soultechnologies.soulchat.core.LocalCipher
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.state.IdentityKeyStore
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.KyberPreKeyStore
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyStore
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SessionStore
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyStore
import java.util.Base64

/**
 * libsignal's stores, kept on this phone and sealed with the keystore key.
 *
 * The identity is derived from the 12 recovery words, so the words still bring the account back on a
 * new phone. Sessions and prekeys are made here and never leave except as the public bundle.
 */
class SignalStore(
    private val ctx: Context,
    private val prefsName: String = "signal-store",
    private val mnemonic: () -> List<String> = { defaultMnemonic(ctx) }
) : IdentityKeyStore, PreKeyStore, SignedPreKeyStore, SessionStore, KyberPreKeyStore {

    private val sp = ctx.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private fun put(key: String, bytes: ByteArray) {
        sp.edit().putString(key, Base64.getEncoder().encodeToString(LocalCipher.encrypt(bytes))).apply()
    }

    private fun get(key: String): ByteArray? {
        val s = sp.getString(key, null) ?: return null
        return LocalCipher.decrypt(Base64.getDecoder().decode(s))
    }

    private fun drop(key: String) { sp.edit().remove(key).apply() }

    private fun mnemonicSeed(): ByteArray = Bip39.seed(mnemonic())

    val identity: IdentityKeyPair by lazy {
        val seed = mnemonicSeed()
        val privBytes = Crypto.hkdf(seed, "soulchat-signal-v1".toByteArray(), "identity".toByteArray(), 32)
        val priv = ECPrivateKey(privBytes)
        val pub = publicOf(priv)
        IdentityKeyPair(IdentityKey(pub), priv)
    }

    companion object {
        fun defaultMnemonic(ctx: Context): List<String> {
            val sealed = ctx.getSharedPreferences("soulchat", Context.MODE_PRIVATE).getString("mnemonic", null)
                ?: throw IllegalStateException("no account")
            val phrase = LocalCipher.decryptString(sealed) ?: throw IllegalStateException("no account")
            return phrase.split(" ")
        }
    }

    val registrationId: Int by lazy {
        val b = Crypto.hkdf(mnemonicSeed(), "soulchat-signal-v1".toByteArray(), "registration".toByteArray(), 4)
        (((b[0].toInt() and 0x3f) shl 8) or (b[1].toInt() and 0xff)) + 1
    }

    /**
     * libsignal exposes the public half of a private key as `publicKey()`, which the Kotlin metadata
     * hides from callers, so it is reached reflectively. One call, once per install.
     */
    private fun publicOf(priv: ECPrivateKey): ECPublicKey =
        ECPrivateKey::class.java.getMethod("publicKey").invoke(priv) as ECPublicKey

    override fun getIdentityKeyPair(): IdentityKeyPair = identity

    override fun getLocalRegistrationId(): Int = registrationId

    override fun saveIdentity(address: SignalProtocolAddress, identityKey: IdentityKey): IdentityKeyStore.IdentityChange {
        val previous = getIdentity(address)
        put("id:${address.name}", identityKey.serialize())
        return if (previous != null && previous != identityKey)
            IdentityKeyStore.IdentityChange.REPLACED_EXISTING
        else IdentityKeyStore.IdentityChange.NEW_OR_UNCHANGED
    }

    override fun isTrustedIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
        direction: IdentityKeyStore.Direction
    ): Boolean {
        val known = getIdentity(address) ?: return true
        return known == identityKey
    }

    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? =
        get("id:${address.name}")?.let { runCatching { IdentityKey(it) }.getOrNull() }

    override fun loadPreKey(preKeyId: Int): PreKeyRecord =
        get("pk:$preKeyId")?.let { PreKeyRecord(it) } ?: throw InvalidKeyIdException("no prekey $preKeyId")

    override fun storePreKey(preKeyId: Int, record: PreKeyRecord) = put("pk:$preKeyId", record.serialize())

    override fun containsPreKey(preKeyId: Int): Boolean = sp.contains("pk:$preKeyId")

    override fun removePreKey(preKeyId: Int) = drop("pk:$preKeyId")

    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord =
        get("spk:$signedPreKeyId")?.let { SignedPreKeyRecord(it) }
            ?: throw InvalidKeyIdException("no signed prekey $signedPreKeyId")

    override fun loadSignedPreKeys(): List<SignedPreKeyRecord> =
        sp.all.keys.filter { it.startsWith("spk:") }.mapNotNull { k ->
            get(k)?.let { runCatching { SignedPreKeyRecord(it) }.getOrNull() }
        }

    override fun storeSignedPreKey(signedPreKeyId: Int, record: SignedPreKeyRecord) =
        put("spk:$signedPreKeyId", record.serialize())

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean = sp.contains("spk:$signedPreKeyId")

    override fun removeSignedPreKey(signedPreKeyId: Int) = drop("spk:$signedPreKeyId")

    override fun loadKyberPreKey(kyberPreKeyId: Int): KyberPreKeyRecord =
        get("kpk:$kyberPreKeyId")?.let { KyberPreKeyRecord(it) }
            ?: throw InvalidKeyIdException("no kyber prekey $kyberPreKeyId")

    override fun loadKyberPreKeys(): List<KyberPreKeyRecord> =
        sp.all.keys.filter { it.startsWith("kpk:") }.mapNotNull { k ->
            get(k)?.let { runCatching { KyberPreKeyRecord(it) }.getOrNull() }
        }

    override fun storeKyberPreKey(kyberPreKeyId: Int, record: KyberPreKeyRecord) =
        put("kpk:$kyberPreKeyId", record.serialize())

    override fun containsKyberPreKey(kyberPreKeyId: Int): Boolean = sp.contains("kpk:$kyberPreKeyId")

    override fun markKyberPreKeyUsed(kyberPreKeyId: Int, baseKeyId: Int, baseKey: ECPublicKey) {
        // one-time keys stay until they age out, as in Signal's own client
    }

    override fun loadSession(address: SignalProtocolAddress): SessionRecord =
        get("ses:${address.name}:${address.deviceId}")?.let { SessionRecord(it) } ?: SessionRecord()

    override fun loadExistingSessions(addresses: List<SignalProtocolAddress>): List<SessionRecord> =
        addresses.map { a ->
            get("ses:${a.name}:${a.deviceId}")?.let { SessionRecord(it) }
                ?: throw NoSessionException("no session for ${a.name}")
        }

    override fun getSubDeviceSessions(name: String): List<Int> =
        sp.all.keys.filter { it.startsWith("ses:$name:") }.mapNotNull { it.substringAfterLast(':').toIntOrNull() }

    override fun storeSession(address: SignalProtocolAddress, record: SessionRecord) =
        put("ses:${address.name}:${address.deviceId}", record.serialize())

    override fun containsSession(address: SignalProtocolAddress): Boolean =
        sp.contains("ses:${address.name}:${address.deviceId}")

    override fun deleteSession(address: SignalProtocolAddress) = drop("ses:${address.name}:${address.deviceId}")

    override fun deleteAllSessions(name: String) {
        sp.all.keys.filter { it.startsWith("ses:$name:") }.forEach { drop(it) }
    }
}
