package com.soultechnologies.soulchat.core

import android.content.Context
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** BIP-39 in English: 12 words for 128 bits of entropy. Same words, same account, forever. */
object Bip39 {

    private var words: List<String> = emptyList()

    fun load(ctx: Context) {
        if (words.isNotEmpty()) return
        words = ctx.resources.openRawResource(com.soultechnologies.soulchat.R.raw.bip39_en)
            .bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun wordList(): List<String> = words

    fun newMnemonic(): List<String> {
        val entropy = Crypto.random(16)
        return entropyToWords(entropy)
    }

    fun entropyToWords(entropy: ByteArray): List<String> {
        val hash = Crypto.sha256(entropy)
        val bits = StringBuilder()
        for (b in entropy) bits.append(String.format("%8s", Integer.toBinaryString(b.toInt() and 0xff)).replace(' ', '0'))
        val cs = StringBuilder()
        for (i in 0 until 4) cs.append(if ((hash[0].toInt() shr (7 - i)) and 1 == 1) '1' else '0')
        bits.append(cs)
        val out = ArrayList<String>(12)
        for (i in 0 until bits.length / 11) {
            val idx = Integer.parseInt(bits.substring(i * 11, i * 11 + 11), 2)
            out.add(words[idx])
        }
        return out
    }

    fun isValid(mnemonic: List<String>): Boolean {
        if (mnemonic.size != 12) return false
        val bits = StringBuilder()
        for (w in mnemonic) {
            val i = words.indexOf(w.lowercase())
            if (i < 0) return false
            bits.append(String.format("%11s", Integer.toBinaryString(i)).replace(' ', '0'))
        }
        val entBits = bits.substring(0, 128)
        val csBits = bits.substring(128)
        val entropy = ByteArray(16)
        for (i in 0 until 16) entropy[i] = Integer.parseInt(entBits.substring(i * 8, i * 8 + 8), 2).toByte()
        val hash = Crypto.sha256(entropy)
        val expect = StringBuilder()
        for (i in 0 until 4) expect.append(if ((hash[0].toInt() shr (7 - i)) and 1 == 1) '1' else '0')
        return expect.toString() == csBits
    }

    /** 64-byte seed, PBKDF2-HMAC-SHA512, 2048 rounds, empty passphrase. */
    fun seed(mnemonic: List<String>): ByteArray {
        val phrase = mnemonic.joinToString(" ") { it.lowercase() }
        val spec = PBEKeySpec(phrase.toCharArray(), "mnemonic".toByteArray(Charsets.UTF_8), 2048, 512)
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
        return f.generateSecret(spec).encoded
    }
}
