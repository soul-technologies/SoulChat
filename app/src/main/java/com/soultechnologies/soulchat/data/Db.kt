package com.soultechnologies.soulchat.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.soultechnologies.soulchat.core.LocalCipher
import org.json.JSONObject

/** Local store. Message text and media metadata are sealed with the phone's keystore key before they land here. */
class Db(ctx: Context) : SQLiteOpenHelper(ctx, "soulchat.db", null, 7) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE contacts(id TEXT PRIMARY KEY, name TEXT NOT NULL, added_at INTEGER NOT NULL, x TEXT, status TEXT, avatar TEXT)")
        db.execSQL(
            "CREATE TABLE messages(mid TEXT PRIMARY KEY, peer TEXT NOT NULL, dir INTEGER NOT NULL, " +
                "kind TEXT NOT NULL, body TEXT, media TEXT, ts INTEGER NOT NULL, state INTEGER NOT NULL, " +
                "reply TEXT, deleted INTEGER NOT NULL DEFAULT 0, expires INTEGER NOT NULL DEFAULT 0, sender TEXT)"
        )
        db.execSQL("CREATE INDEX idx_messages_peer ON messages(peer, ts)")
        db.execSQL(REACTIONS)
        db.execSQL(GROUPS)
        db.execSQL(SCHEDULED)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        runCatching { ensureColumns(db) }
        if (oldVersion < 2) db.execSQL(REACTIONS)
        if (oldVersion < 3) db.execSQL("ALTER TABLE messages ADD COLUMN expires INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 6) db.execSQL(SCHEDULED)
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE contacts ADD COLUMN status TEXT")
            db.execSQL("ALTER TABLE contacts ADD COLUMN avatar TEXT")
        }
        if (oldVersion < 4) {
            db.execSQL(GROUPS)
            db.execSQL("ALTER TABLE messages ADD COLUMN sender TEXT")
        }
    }

    /**
     * A database made by an earlier build is missing columns that later code writes to
     * (messages.sender, contacts.status/avatar). Adding them here keeps every install working
     * without a version bump, and makes a write fail loudly only if the repair itself failed.
     */
    private fun ensureColumns(db: SQLiteDatabase) {
        val messages = HashSet<String>()
        db.rawQuery("PRAGMA table_info(messages)", null).use { c -> while (c.moveToNext()) messages.add(c.getString(1)) }
        if (!messages.contains("sender")) db.execSQL("ALTER TABLE messages ADD COLUMN sender TEXT")
        val contacts = HashSet<String>()
        db.rawQuery("PRAGMA table_info(contacts)", null).use { c -> while (c.moveToNext()) contacts.add(c.getString(1)) }
        if (!contacts.contains("status")) db.execSQL("ALTER TABLE contacts ADD COLUMN status TEXT")
        if (!contacts.contains("avatar")) db.execSQL("ALTER TABLE contacts ADD COLUMN avatar TEXT")
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        runCatching { ensureColumns(db) }
    }

    /** One reaction per side per message: his, and the other person's. */
    /** Groups: id, name, the admin who signed the last record, the members, and the ledger head. */
    private val GROUPS = "CREATE TABLE IF NOT EXISTS groups(id TEXT PRIMARY KEY, name TEXT NOT NULL, admin TEXT NOT NULL, members TEXT NOT NULL, head TEXT NOT NULL, record TEXT NOT NULL, at INTEGER NOT NULL)"

    /** Messages he asked to send later. They wait on this phone until their moment. */
    private val SCHEDULED = "CREATE TABLE IF NOT EXISTS scheduled(mid TEXT PRIMARY KEY, peer TEXT NOT NULL, body TEXT NOT NULL, at INTEGER NOT NULL)"

    private val REACTIONS = "CREATE TABLE IF NOT EXISTS reactions(mid TEXT NOT NULL, mine INTEGER NOT NULL, emoji TEXT NOT NULL, PRIMARY KEY(mid, mine))"

    // ---- contacts ----
    fun upsertContact(id: String, name: String, x: String?) {
        val existing = contact(id)
        if (existing != null) {
            writableDatabase.execSQL(
                "UPDATE contacts SET name = ?" + (if (x != null) ", x = ?" else "") + " WHERE id = ?",
                if (x != null) arrayOf(name, x, id) else arrayOf(name, id)
            )
            return
        }
        val cv = ContentValues().apply {
            put("id", id)
            put("name", name)
            put("added_at", System.currentTimeMillis())
            if (x != null) put("x", x)
        }
        writableDatabase.insertWithOnConflict("contacts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun contactX(id: String): String? = readableDatabase.rawQuery(
        "SELECT x FROM contacts WHERE id = ?", arrayOf(id)
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    fun setContactX(id: String, x: String) {
        writableDatabase.execSQL("UPDATE contacts SET x = ? WHERE id = ?", arrayOf(x, id))
    }

    fun contactsFull(): List<Triple<String, String, String?>> {
        val out = ArrayList<Triple<String, String, String?>>()
        readableDatabase.rawQuery("SELECT id, name, x FROM contacts", null).use { c ->
            while (c.moveToNext()) out.add(Triple(c.getString(0), c.getString(1), c.getString(2)))
        }
        return out
    }

    fun allMessages(): List<Message> = query("1 = 1", emptyArray())

    fun allContactsX(): Map<String, String> {
        val out = HashMap<String, String>()
        readableDatabase.rawQuery("SELECT id, x FROM contacts WHERE x IS NOT NULL", null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
        }
        return out
    }

    fun contact(id: String): Contact? = readableDatabase.rawQuery(
        "SELECT id, name, added_at FROM contacts WHERE id = ?", arrayOf(id)
    ).use { if (it.moveToFirst()) Contact(it.getString(0), it.getString(1), it.getLong(2)) else null }

    /**
     * One row per contact with its newest message, in a single statement.
     * The previous version asked for every message of every contact and decrypted all of them.
     */
    fun contacts(): List<Contact> {
        val sql = "SELECT c.id, c.name, c.added_at, m.body, m.ts, m.kind FROM contacts c " +
            "LEFT JOIN messages m ON m.mid = (SELECT m2.mid FROM messages m2 WHERE m2.peer = c.id ORDER BY m2.ts DESC LIMIT 1) " +
            "ORDER BY COALESCE(m.ts, c.added_at) DESC"
        val out = ArrayList<Contact>()
        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val body = if (c.isNull(3)) "" else c.getString(3)?.let { LocalCipher.decryptString(it) } ?: ""
                out.add(
                    Contact(
                        c.getString(0), c.getString(1), c.getLong(2),
                        lastText = body,
                        lastTs = if (c.isNull(4)) 0 else c.getLong(4),
                        lastKind = if (c.isNull(5)) "text" else c.getString(5)
                    )
                )
            }
        }
        return out
    }

    // ---- messages ----
    fun insert(m: Message) {
        val cv = ContentValues().apply {
            put("mid", m.mid)
            put("peer", m.peer)
            put("dir", m.dir)
            put("kind", m.kind)
            put("body", if (m.body.isEmpty()) "" else LocalCipher.encryptString(m.body))
            put("media", m.media?.let { LocalCipher.encryptString(mediaJson(it)) })
            put("ts", m.ts)
            put("state", m.state)
            put("reply", m.reply)
            put("deleted", if (m.deleted) 1 else 0)
            put("expires", m.expires)
            put("sender", m.sender)
        }
        writableDatabase.insertWithOnConflict("messages", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun setState(mid: String, state: Int) {
        writableDatabase.execSQL("UPDATE messages SET state = ? WHERE mid = ? AND state < ?", arrayOf(state, mid, state))
    }

    fun markDeleted(mid: String) {
        writableDatabase.execSQL("UPDATE messages SET deleted = 1, body = '', media = NULL WHERE mid = ?", arrayOf(mid))
    }

    /** Messages whose disappearing time has come: gone from this phone, media file and all. */
    fun deleteExpired(now: Long): Int {
        val victims = query("expires > 0 AND expires <= ?", arrayOf(now.toString()))
        for (m in victims) {
            m.media?.let { meta -> runCatching { java.io.File(meta.path).delete() } }
            deleteLocal(m.mid)
        }
        return victims.size
    }

    /** Physically removes messages older than the cut-off, and their media files. Returns how many went. */
    fun deleteOlderThan(before: Long): Int {
        val victims = query("ts < ?", arrayOf(before.toString()))
        for (m in victims) {
            m.media?.let { meta -> runCatching { java.io.File(meta.path).delete() } }
            deleteLocal(m.mid)
        }
        return victims.size
    }

    fun upsertGroup(g: Group) {
        val cv = ContentValues().apply {
            put("id", g.id); put("name", g.name); put("admin", g.admin)
            put("members", g.members.joinToString(",")); put("head", g.head)
            put("record", g.record); put("at", g.at)
        }
        writableDatabase.insertWithOnConflict("groups", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun group(id: String): Group? {
        readableDatabase.rawQuery("SELECT id, name, admin, members, head, record, at FROM groups WHERE id = ?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return null
            return Group(
                c.getString(0), c.getString(1), c.getString(2),
                c.getString(3).split(",").filter { it.isNotEmpty() },
                c.getString(4), c.getString(5), c.getLong(6)
            )
        }
    }

    fun groups(): List<Group> {
        val out = ArrayList<Group>()
        readableDatabase.rawQuery("SELECT id, name, admin, members, head, record, at FROM groups ORDER BY at", null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Group(
                        c.getString(0), c.getString(1), c.getString(2),
                        c.getString(3).split(",").filter { it.isNotEmpty() },
                        c.getString(4), c.getString(5), c.getLong(6)
                    )
                )
            }
        }
        return out
    }

    /** What a contact shares about themselves: a short status and a small picture, both sealed at rest. */
    fun setProfile(id: String, status: String, avatarB64: String) {
        writableDatabase.execSQL(
            "UPDATE contacts SET status = ?, avatar = ? WHERE id = ?",
            arrayOf(if (status.isEmpty()) null else LocalCipher.encryptString(status),
                if (avatarB64.isEmpty()) null else LocalCipher.encryptString(avatarB64), id)
        )
    }

    fun profile(id: String): Pair<String, String> {
        readableDatabase.rawQuery("SELECT status, avatar FROM contacts WHERE id = ?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return "" to ""
            val st = c.getString(0)?.takeIf { it.isNotEmpty() }?.let { LocalCipher.decryptString(it) } ?: ""
            val av = c.getString(1)?.takeIf { it.isNotEmpty() }?.let { LocalCipher.decryptString(it) } ?: ""
            return st to av
        }
    }

    fun addScheduled(mid: String, peer: String, body: String, at: Long) {
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO scheduled(mid, peer, body, at) VALUES(?,?,?,?)",
            arrayOf(mid, peer, LocalCipher.encryptString(body), at)
        )
    }

    fun dueScheduled(now: Long): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        readableDatabase.rawQuery("SELECT mid, peer, body FROM scheduled WHERE at <= ? ORDER BY at", arrayOf(now.toString())).use { c ->
            while (c.moveToNext()) {
                val body = c.getString(2)?.let { LocalCipher.decryptString(it) } ?: ""
                out.add(Triple(c.getString(0), c.getString(1), body))
            }
        }
        return out
    }

    fun deleteScheduled(mid: String) {
        writableDatabase.delete("scheduled", "mid = ?", arrayOf(mid))
    }

    fun scheduled(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM scheduled", null).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun setReaction(mid: String, mine: Boolean, emoji: String) {
        if (emoji.isEmpty()) writableDatabase.delete("reactions", "mid = ? AND mine = ?", arrayOf(mid, if (mine) "1" else "0"))
        else writableDatabase.execSQL(
            "INSERT OR REPLACE INTO reactions(mid, mine, emoji) VALUES(?,?,?)",
            arrayOf(mid, if (mine) 1 else 0, emoji)
        )
    }

    /** The reaction on one message: the emoji and who left it (true = his own). */
    fun reaction(mid: String): Pair<String, Boolean>? {
        val c = readableDatabase.rawQuery("SELECT emoji, mine FROM reactions WHERE mid = ?", arrayOf(mid))
        c.use { if (!it.moveToFirst()) return null; return it.getString(0) to (it.getInt(1) == 1) }
    }

    /** Every reaction this phone holds, for the backup. */
    fun allReactions(): List<Triple<String, Boolean, String>> {
        val out = ArrayList<Triple<String, Boolean, String>>()
        readableDatabase.rawQuery("SELECT mid, mine, emoji FROM reactions", null).use { c ->
            while (c.moveToNext()) out.add(Triple(c.getString(0), c.getInt(1) == 1, c.getString(2)))
        }
        return out
    }

    /** Every scheduled message still waiting, for the backup. */
    fun allScheduled(): List<Triple<String, String, Long>> {
        val out = ArrayList<Triple<String, String, Long>>()
        readableDatabase.rawQuery("SELECT mid, peer, at FROM scheduled", null).use { c ->
            while (c.moveToNext()) out.add(Triple(c.getString(0), c.getString(1), c.getLong(2)))
        }
        return out
    }

    fun scheduledBody(mid: String): String = readableDatabase.rawQuery(
        "SELECT body FROM scheduled WHERE mid = ?", arrayOf(mid)
    ).use { if (it.moveToFirst()) it.getString(0)?.let { s -> LocalCipher.decryptString(s) } ?: "" else "" }

    fun deleteLocal(mid: String) {
        writableDatabase.delete("messages", "mid = ?", arrayOf(mid))
    }

    fun pending(): List<Message> = query("dir = 1 AND state = 0", emptyArray())

    fun message(mid: String): Message? = query("mid = ?", arrayOf(mid)).firstOrNull()

    fun messages(peer: String): List<Message> = query("peer = ?", arrayOf(peer)).sortedBy { it.ts }

    fun lastMessage(peer: String): Message? = query("peer = ?", arrayOf(peer)).maxByOrNull { it.ts }

    private fun query(where: String, args: Array<String>): List<Message> {
        val out = ArrayList<Message>()
        readableDatabase.rawQuery(
            "SELECT mid, peer, dir, kind, body, media, ts, state, reply, deleted, expires, sender FROM messages WHERE $where ORDER BY ts",
            args
        ).use { c ->
            while (c.moveToNext()) {
                val body = c.getString(4)?.takeIf { it.isNotEmpty() }?.let { LocalCipher.decryptString(it) } ?: ""
                val mediaRaw = c.getString(5)?.takeIf { it.isNotEmpty() }?.let { LocalCipher.decryptString(it) }
                out.add(
                    Message(
                        mid = c.getString(0),
                        peer = c.getString(1),
                        dir = c.getInt(2),
                        kind = c.getString(3),
                        body = body,
                        media = mediaRaw?.let { mediaFromJson(it) },
                        ts = c.getLong(6),
                        state = c.getInt(7),
                        reply = c.getString(8),
                        deleted = c.getInt(9) == 1,
                        expires = c.getLong(10),
                        sender = c.getString(11)
                    )
                )
            }
        }
        return out
    }

    private fun mediaJson(m: MediaMeta): String = JSONObject().apply {
        put("p", m.path); put("m", m.mime); put("d", m.dur); put("s", m.size)
    }.toString()

    private fun mediaFromJson(s: String): MediaMeta? = try {
        val o = JSONObject(s)
        MediaMeta(o.getString("p"), o.getString("m"), o.optInt("d"), o.optLong("s"))
    } catch (e: Exception) {
        null
    }
}
