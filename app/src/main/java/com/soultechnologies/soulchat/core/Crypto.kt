package com.soultechnologies.soulchat.core

import android.util.Base64
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Small, boring crypto toolbox: Ed25519 signatures, X25519 agreement, HKDF-SHA256, ChaCha20-Poly1305. */
object Crypto {

    private val rng = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    fun unb64(s: String): ByteArray = Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    fun b64Std(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)

    fun sha256(b: ByteArray): ByteArray {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return md.digest(b)
    }

    // ---- Ed25519 ----
    fun edPublic(seed32: ByteArray): ByteArray =
        Ed25519PrivateKeyParameters(seed32, 0).generatePublicKey().encoded

    fun edSign(seed32: ByteArray, msg: ByteArray): ByteArray {
        val s = Ed25519Signer()
        s.init(true, Ed25519PrivateKeyParameters(seed32, 0))
        s.update(msg, 0, msg.size)
        return s.generateSignature()
    }

    fun edVerify(pub32: ByteArray, msg: ByteArray, sig: ByteArray): Boolean = try {
        val s = Ed25519Signer()
        s.init(false, Ed25519PublicKeyParameters(pub32, 0))
        s.update(msg, 0, msg.size)
        s.verifySignature(sig)
    } catch (e: Exception) {
        false
    }

    // ---- X25519 ----
    fun xPublic(seed32: ByteArray): ByteArray =
        X25519PrivateKeyParameters(seed32, 0).generatePublicKey().encoded

    fun xShared(seed32: ByteArray, peerPub32: ByteArray): ByteArray {
        val priv = X25519PrivateKeyParameters(seed32, 0)
        val out = ByteArray(32)
        priv.generateSecret(X25519PublicKeyParameters(peerPub32, 0), out, 0)
        return out
    }

    // ---- HKDF-SHA256 ----
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int = 32): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArray(len)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < len) {
            mac.reset()
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val n = minOf(t.size, len - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            counter++
        }
        return out
    }

    // ---- ChaCha20-Poly1305 ----
    fun seal(key32: ByteArray, nonce12: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val c = ChaCha20Poly1305()
        c.init(true, AEADParameters(KeyParameter(key32), 128, nonce12, aad))
        val out = ByteArray(c.getOutputSize(plain.size))
        val n = c.processBytes(plain, 0, plain.size, out, 0)
        c.doFinal(out, n)
        return out
    }

    fun open(key32: ByteArray, nonce12: ByteArray, cipher: ByteArray, aad: ByteArray): ByteArray? = try {
        val c = ChaCha20Poly1305()
        c.init(false, AEADParameters(KeyParameter(key32), 128, nonce12, aad))
        val out = ByteArray(c.getOutputSize(cipher.size))
        val n = c.processBytes(cipher, 0, cipher.size, out, 0)
        c.doFinal(out, n)
        out
    } catch (e: Exception) {
        null
    }
}
