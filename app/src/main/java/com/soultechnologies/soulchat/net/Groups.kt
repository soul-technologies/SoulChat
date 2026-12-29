package com.soultechnologies.soulchat.net

import com.soultechnologies.soulchat.core.Crypto
import com.soultechnologies.soulchat.core.Identity
import org.json.JSONArray
import org.json.JSONObject

/**
 * Groups, as decided in docs/GROUPS.md: a random id and a signed membership ledger.
 *
 * There is no group key. A group message is sealed once per member with the ordinary one-to-one
 * envelope, so the relay learns nothing about groups and removing someone stops their copies.
 */
object Groups {

    const val PREFIX = "g:"

    fun newId(): String = PREFIX + Crypto.b64(Crypto.random(16))

    fun isGroup(peer: String): Boolean = peer.startsWith(PREFIX)

    /** A record, signed by an admin. `prev` is the hash of the record before it, empty for the first. */
    fun record(
        gid: String,
        admin: Identity,
        name: String,
        members: List<String>,
        prev: String,
        kind: String = "create",
        at: Long = System.currentTimeMillis()
    ): JSONObject {
        val body = JSONObject().apply {
            put("t", kind)
            put("gid", gid)
            put("by", admin.id)
            put("name", name)
            put("members", JSONArray(members))
            put("prev", prev)
            put("at", at)
        }
        val sig = admin.sign(canon(body))
        return JSONObject().apply {
            put("rec", body)
            put("sig", Crypto.b64(sig))
        }
    }

    /** The bytes an admin signs: fixed field order, so a record verifies wherever it is read. */
    private fun canon(rec: JSONObject): ByteArray {
        val arr = rec.getJSONArray("members")
        val members = (0 until arr.length()).joinToString(",") { arr.getString(it) }
        return listOf(
            rec.getString("t"),
            rec.getString("gid"),
            rec.getString("by"),
            rec.getString("name"),
            members,
            rec.getString("prev"),
            rec.getLong("at").toString()
        ).joinToString("|").toByteArray(Charsets.UTF_8)
    }

    fun hash(record: JSONObject): String = Crypto.b64(Crypto.sha256(canon(record.getJSONObject("rec"))))

    /** Signature valid, and the signer is the admin named inside the record. */
    fun verify(record: JSONObject): Boolean = try {
        val rec = record.getJSONObject("rec")
        Crypto.edVerify(Identity.idBytes(rec.getString("by")), canon(rec), Crypto.unb64(record.getString("sig")))
    } catch (e: Exception) {
        false
    }

    fun members(rec: JSONObject): List<String> {
        val arr = rec.getJSONArray("members")
        return (0 until arr.length()).map { arr.getString(it) }
    }
}
