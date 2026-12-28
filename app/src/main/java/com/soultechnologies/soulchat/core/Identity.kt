package com.soultechnologies.soulchat.core

/** The account: a 12-word phrase, an Ed25519 signing key and an X25519 agreement key, all made on the phone. */
class Identity(val mnemonic: List<String>) {

    private val seed: ByteArray = Bip39.seed(mnemonic)

    val edSeed: ByteArray = Crypto.hkdf(seed, "soulchat-identity".toByteArray(), "ed25519".toByteArray(), 32)
    val xSeed: ByteArray = Crypto.hkdf(seed, "soulchat-identity".toByteArray(), "x25519".toByteArray(), 32)

    val edPub: ByteArray = Crypto.edPublic(edSeed)
    val xPub: ByteArray = Crypto.xPublic(xSeed)

    /** The public SoulChat ID: the Ed25519 public key, nothing else. */
    val id: String = Crypto.b64(edPub)

    fun sign(msg: ByteArray): ByteArray = Crypto.edSign(edSeed, msg)

    companion object {
        fun idBytes(id: String): ByteArray = Crypto.unb64(id)
        fun isValidId(id: String): Boolean = try {
            Crypto.unb64(id).size == 32
        } catch (e: Exception) {
            false
        }
    }
}
