package com.soultechnologies.soulchat.util

import android.content.Context
import com.soultechnologies.soulchat.Hub
import com.soultechnologies.soulchat.core.Bip39
import com.soultechnologies.soulchat.core.Crypto
import com.soultechnologies.soulchat.core.LocalCipher
import com.soultechnologies.soulchat.data.MediaMeta
import com.soultechnologies.soulchat.data.Message
import org.json.JSONArray
import org.json.JSONObject

/**
 * One encrypted file holds the account: contacts, messages and media.
 * The key comes from the 12 recovery words, so only whoever holds them can open it.
 * Where it is kept is the owner's choice: the phone's own storage, or anywhere he copies it.
 */
object Backup {

    private val MAGIC = byteArrayOf('S'.code.toByte(), 'C'.code.toByte(), 'B'.code.toByte(), '1'.code.toByte())

    private fun key(): ByteArray {
        val mnemonic = Hub.mnemonic()
        require(mnemonic.isNotEmpty()) { "no account" }
        val seed = Bip39.seed(mnemonic)
        return Crypto.hkdf(seed, "soulchat-backup-v1".toByteArray(), "backup".toByteArray(), 32)
    }

    fun export(ctx: Context): ByteArray {
        val root = JSONObject()
        root.put("v", 1)
        root.put("id", Hub.myId())
        root.put("name", Hub.prefs.name)
        root.put("at", System.currentTimeMillis())

        val contacts = JSONArray()
        for (c in Hub.db.contactsFull()) {
            contacts.put(JSONObject().apply {
                put("id", c.first); put("name", c.second); put("x", c.third ?: "")
            })
        }
        root.put("contacts", contacts)

        val messages = JSONArray()
        for (m in Hub.db.allMessages()) {
            val o = JSONObject().apply {
                put("mid", m.mid); put("peer", m.peer); put("dir", m.dir); put("kind", m.kind)
                put("body", m.body); put("ts", m.ts); put("state", m.state); put("deleted", m.deleted)
                if (m.reply != null) put("reply", m.reply)
            }
            val media = m.media
            if (media != null) {
                val bytes = Hub.readMedia(m)
                if (bytes != null) {
                    o.put("mime", media.mime)
                    o.put("dur", media.dur)
                    o.put("data", Crypto.b64(bytes))
                }
            }
            messages.put(o)
        }
        root.put("messages", messages)

        val nonce = Crypto.random(12)
        val ct = Crypto.seal(key(), nonce, root.toString().toByteArray(Charsets.UTF_8), MAGIC)
        return MAGIC + nonce + ct
    }

    /** Returns how many messages were restored, or -1 when the file is not ours or cannot be opened. */
    fun restore(ctx: Context, blob: ByteArray): Int {
        if (blob.size < 32) return -1
        val magic = blob.copyOfRange(0, 4)
        if (!magic.contentEquals(MAGIC)) return -1
        val nonce = blob.copyOfRange(4, 16)
        val ct = blob.copyOfRange(16, blob.size)
        val plain = Crypto.open(key(), nonce, ct, MAGIC) ?: return -1
        val root = JSONObject(String(plain, Charsets.UTF_8))
        if (root.optString("id") != Hub.myId()) return -1

        val contacts = root.optJSONArray("contacts") ?: JSONArray()
        for (i in 0 until contacts.length()) {
            val c = contacts.getJSONObject(i)
            Hub.db.upsertContact(c.getString("id"), c.optString("name"), c.optString("x").takeIf { it.isNotEmpty() })
        }
        var n = 0
        val messages = root.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until messages.length()) {
            val o = messages.getJSONObject(i)
            val mid = o.getString("mid")
            if (Hub.db.message(mid) != null) continue
            var media: MediaMeta? = null
            if (o.has("data")) {
                val bytes = Crypto.unb64(o.getString("data"))
                val path = Hub.mediaPath(mid)
                runCatching { path.writeBytes(LocalCipher.encrypt(bytes)) }
                media = MediaMeta(path.absolutePath, o.optString("mime"), o.optInt("dur"), bytes.size.toLong())
            }
            Hub.db.insert(
                Message(
                    mid, o.getString("peer"), o.optInt("dir"), o.optString("kind"), o.optString("body"),
                    media, o.optLong("ts"), o.optInt("state"), o.optString("reply").takeIf { it.isNotEmpty() },
                    o.optBoolean("deleted")
                )
            )
            n++
        }
        Hub.bump()
        return n
    }
}
