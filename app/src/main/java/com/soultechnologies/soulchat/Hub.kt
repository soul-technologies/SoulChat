package com.soultechnologies.soulchat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.soultechnologies.soulchat.core.Bip39
import com.soultechnologies.soulchat.core.Crypto
import com.soultechnologies.soulchat.core.Identity
import com.soultechnologies.soulchat.core.LocalCipher
import com.soultechnologies.soulchat.data.Contact
import com.soultechnologies.soulchat.data.Db
import com.soultechnologies.soulchat.data.Group
import com.soultechnologies.soulchat.data.MediaMeta
import com.soultechnologies.soulchat.data.Message
import com.soultechnologies.soulchat.data.Prefs
import com.soultechnologies.soulchat.net.Groups
import com.soultechnologies.soulchat.net.Signal
import com.soultechnologies.soulchat.net.Notify
import com.soultechnologies.soulchat.net.RelayClient
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The whole app in one place: identity, store, socket and the rules for a message.
 * Everything the relay carries is sealed here before it leaves, and opened only here.
 */
object Hub {

    private const val CHUNK = 90_000
    private const val MAX_MEDIA = 12 * 1024 * 1024

    lateinit var app: Context
        private set
    lateinit var prefs: Prefs
        private set
    lateinit var db: Db
        private set

    var identity: Identity? = null
        private set

    val rev = MutableStateFlow(0L)
    val conn = MutableStateFlow(RelayClient.State.OFFLINE)
    val online = MutableStateFlow<Set<String>>(emptySet())
    val typingPeers = MutableStateFlow<Set<String>>(emptySet())
    val foreground = AtomicBoolean(false)

    private val io = Executors.newSingleThreadExecutor()
    private var ticker: java.util.concurrent.ScheduledExecutorService? = null
    private var relay: RelayClient? = null
    private val peerX = HashMap<String, ByteArray>()
    private val waiting = HashMap<String, MutableList<JSONObject>>()
    private val incoming = HashMap<String, Pair<Long, MutableMap<Int, ByteArray>>>()
    private val typingTimers = HashMap<String, Runnable>()
    private var lastTypingSent = 0L
    @Volatile private var signalStarted = false

    fun init(ctx: Context) {
        app = ctx.applicationContext
        if (ticker == null) {
            ticker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
            ticker?.scheduleWithFixedDelay({ runCatching { runScheduled() } }, 30, 30, java.util.concurrent.TimeUnit.SECONDS)
        }
        prefs = Prefs(app)
        db = Db(app)
        Bip39.load(app)
        identity = runCatching { prefs.identity() }.getOrNull()
        startSignal()
        identity?.let {
            db.allContactsX().forEach { (id, x) -> runCatching { peerX[id] = Crypto.unb64(x) } }
        }
    }

    val hasAccount: Boolean get() = identity != null

    /**
     * First launch makes an EC and a Kyber-1024 key pair, which is far too slow for the drawing
     * thread. Runs once, and again after an account is created in this process.
     */
    private fun startSignal() {
        if (identity == null || signalStarted) return
        signalStarted = true
        io.execute {
            runCatching { Signal.init(app) }
            runCatching { publishKeys() }
            runCatching { flushPending() }
        }
    }

    // ---------- account ----------

    fun createAccount(name: String): List<String> {
        val words = Bip39.newMnemonic()
        identity = Identity(words)
        prefs.saveIdentity(identity!!)
        prefs.name = name
        startSignal()
        bump()
        return words
    }

    fun restoreAccount(words: List<String>, name: String): Boolean {
        if (!Bip39.isValid(words)) return false
        identity = Identity(words)
        prefs.saveIdentity(identity!!)
        if (name.isNotEmpty()) prefs.name = name
        startSignal()
        bump()
        return true
    }

    fun mnemonic(): List<String> = identity?.mnemonic ?: emptyList()

    fun myId(): String = identity?.id ?: ""

    fun myX(): ByteArray = identity?.xPub ?: ByteArray(0)

    fun inviteLink(): String {
        val me = identity ?: return ""
        val name = java.net.URLEncoder.encode(prefs.name, "UTF-8")
        return "soulchat://add?id=${me.id}&x=${Crypto.b64(me.xPub)}&n=$name"
    }

    fun addContactFromLink(link: String): Boolean {
        val parsed = parseInvite(link) ?: return false
        val (id, x, name) = parsed
        if (!Identity.isValidId(id)) return false
        if (id == myId()) return false
        db.upsertContact(id, name.ifBlank { id.take(8) }, Crypto.b64(x))
        peerX[id] = x
        bump()
        return true
    }

    fun parseInvite(link: String): Triple<String, ByteArray, String>? {
        return try {
            val trimmed = link.trim()
            val q = trimmed.substringAfter("?", trimmed)
            val params = HashMap<String, String>()
            for (part in q.split("&")) {
                val k = part.substringBefore("=", "")
                val v = part.substringAfter("=", "")
                if (k.isNotEmpty()) params[k] = java.net.URLDecoder.decode(v, "UTF-8")
            }
            val id = params["id"] ?: return null
            val x = Crypto.unb64(params["x"] ?: return null)
            if (x.size != 32) return null
            Triple(id, x, params["n"] ?: "")
        } catch (e: Exception) {
            null
        }
    }

    // ---------- socket ----------

    fun startRelay() {
        if (identity == null) return
        if (relay != null) return
        val r = RelayClient(prefs.relayUrl, identity!!, object : RelayClient.Listener {
            override fun onState(state: RelayClient.State) {
                conn.value = state
                if (state == RelayClient.State.ONLINE) {
                    publishKeys()
                    flushPending()
                }
            }

            override fun onEnvelope(fromId: String, env: JSONObject) {
                io.execute { handleEnvelope(fromId, env) }
            }

            override fun onPresence(peerId: String, onlineNow: Boolean) {
                online.value = if (onlineNow) online.value + peerId else online.value - peerId
            }

            override fun onOnlinePeers(ids: List<String>) {
                online.value = ids.toSet()
            }

            override fun onSent(envId: String) {}

            override fun onKeys(peer: String, bundle: JSONObject) {
                io.execute {
                    if (Signal.processBundle(peer, bundle)) {
                        flushWaiting(peer)
                        flushPending()
                    }
                }
            }

            override fun onKeysLow() {
                io.execute { publishKeys() }
            }
        })
        relay = r
        r.start()
    }

    fun stopRelay() {
        relay?.stop()
        relay = null
        conn.value = RelayClient.State.OFFLINE
    }

    fun setRelayUrl(url: String) {
        prefs.relayUrl = url
        stopRelay()
        startRelay()
    }

    // ---------- sending ----------

    private fun sendEnvelope(peer: String, payload: JSONObject): Boolean {
        if (identity == null) return false
        val env = Signal.encrypt(peer, payload.toString().toByteArray(Charsets.UTF_8))
        if (env == null) {
            // no session yet: ask the relay for their bundle and hold the message until it arrives
            synchronized(waiting) { waiting.getOrPut(peer) { ArrayList() }.add(payload) }
            relay?.requestKeys(peer)
            return false
        }
        return relay?.sendEnvelope(peer, env) ?: false
    }

    /** Runs only when he has turned automatic deletion on and chosen a period. Returns how many went. */
    fun runAutoDelete(): Int {
        val p = prefs
        if (!p.autoDeleteOn) return 0
        val hours = p.autoDeleteHours.coerceAtLeast(1)
        val cut = System.currentTimeMillis() - hours * 3_600_000L
        val n = db.deleteOlderThan(cut)
        if (n > 0) bump()
        return n
    }

    // ---------- groups ----------

    fun groups(): List<Group> = db.groups()

    fun group(id: String): Group? = db.group(id)

    /** Makes the group, signs the first ledger record, and hands every member their own copy of it. */
    fun createGroup(name: String, memberIds: List<String>): String? {
        val me = identity ?: return null
        val gid = Groups.newId()
        val members = (listOf(me.id) + memberIds).distinct()
        val label = name.trim().ifBlank { "مجموعة" }
        val record = Groups.record(gid, me, label, members, "")
        db.upsertGroup(Group(gid, label, me.id, members, Groups.hash(record), record.toString(), System.currentTimeMillis()))
        val payload = JSONObject(record.toString()).put("k", "grp")
        io.execute { for (m in members) if (m != me.id) sendEnvelope(m, payload) }
        bump()
        return gid
    }

    /** The link that lets someone ask to join: the group, its name and the signed head of its ledger. */
    fun groupInviteLink(gid: String): String? {
        val g = db.group(gid) ?: return null
        val record = runCatching { JSONObject(g.record) }.getOrNull() ?: return null
        val blob = JSONObject().apply {
            put("gid", g.id)
            put("n", g.name)
            put("rec", record.getJSONObject("rec"))
            put("sig", record.getString("sig"))
        }
        return "soulchat://group?g=" + java.net.URLEncoder.encode(Crypto.b64Std(blob.toString().toByteArray()), "UTF-8")
    }

    /** Someone else's group link: verify it, keep the group locally, and ask the admin to add this phone. */
    fun addGroupFromLink(link: String): String? {
        val me = identity ?: return null
        val raw = link.trim().substringAfter("g=", "")
        if (raw.isEmpty()) return null
        val blob = runCatching { JSONObject(String(android.util.Base64.decode(raw, android.util.Base64.DEFAULT))) }.getOrNull() ?: return null
        val record = JSONObject().apply {
            put("rec", blob.getJSONObject("rec"))
            put("sig", blob.getString("sig"))
        }
        if (!Groups.verify(record)) return null
        val rec = record.getJSONObject("rec")
        val gid = rec.getString("gid")
        if (Groups.members(rec).contains(me.id)) return null
        db.upsertGroup(
            Group(gid, blob.optString("n", rec.getString("name")), rec.getString("by"), Groups.members(rec), Groups.hash(record), record.toString(), rec.getLong("at"))
        )
        val payload = JSONObject().apply {
            put("k", "grpjoin")
            put("gid", gid)
            put("me", me.id)
            put("n", prefs.name)
        }
        io.execute { sendEnvelope(rec.getString("by"), payload) }
        bump()
        return gid
    }

    /** Admin only: append a signed record that adds someone, then hand every member the new ledger. */
    fun addGroupMember(gid: String, id: String): Boolean {
        val me = identity ?: return false
        val g = db.group(gid) ?: return false
        if (g.admin != me.id || g.members.contains(id)) return false
        val members = g.members + id
        val record = Groups.record(gid, me, g.name, members, g.head, "add")
        return storeAndSpread(g, record, members)
    }

    /** Admin only: remove someone. Their copies simply stop; the ledger records it. */
    fun removeGroupMember(gid: String, id: String): Boolean {
        val me = identity ?: return false
        val g = db.group(gid) ?: return false
        if (g.admin != me.id || !g.members.contains(id) || id == me.id) return false
        val members = g.members - id
        if (members.isEmpty()) return false
        val record = Groups.record(gid, me, g.name, members, g.head, "remove")
        return storeAndSpread(g, record, members)
    }

    private fun storeAndSpread(g: Group, record: JSONObject, members: List<String>): Boolean {
        db.upsertGroup(g.copy(members = members, head = Groups.hash(record), record = record.toString(), at = System.currentTimeMillis()))
        val payload = JSONObject(record.toString()).put("k", "grp")
        io.execute { for (m in members) if (m != myId()) sendEnvelope(m, payload) }
        bump()
        return true
    }

    private fun sendToGroup(gid: String, payload: JSONObject): Boolean {
        val g = db.group(gid) ?: return false
        var ok = true
        for (m in g.members) {
            if (m == myId()) continue
            if (db.contact(m) == null) continue
            if (!sendEnvelope(m, payload)) ok = false
        }
        return ok
    }

    /** How long messages in this chat last, 0 = they stay. His choice per chat. */
    fun disappearingHours(peer: String): Int = prefs.disappearingHours(peer)

    fun setDisappearingHours(peer: String, hours: Int) {
        prefs.setDisappearingHours(peer, hours)
        bump()
    }

    /** Messages whose time is up, gone from this phone. Returns how many went. */
    fun sweepExpired(): Int {
        val n = db.deleteExpired(System.currentTimeMillis())
        if (n > 0) bump()
        return n
    }

    private fun expiryFor(peer: String, ts: Long): Long {
        val h = prefs.disappearingHours(peer)
        return if (h <= 0) 0 else ts + h * 3_600_000L
    }

    /** One reaction per message per side; sending the same emoji again takes it back. */
    fun sendReaction(peer: String, mid: String, emoji: String) {
        val current = db.reaction(mid)
        val next = if (current != null && current.second && current.first == emoji) "" else emoji
        db.setReaction(mid, true, next)
        bump()
        io.execute { sendEnvelope(peer, JSONObject().put("k", "react").put("mid", mid).put("e", next)) }
    }

    fun reaction(mid: String): Pair<String, Boolean>? = db.reaction(mid)

    /** Hands a message on to other chats, sealed fresh for each of them. */
    fun forward(mid: String, to: List<String>) {
        val m = db.message(mid) ?: return
        for (target in to) {
            when (m.kind) {
                "text" -> sendText(target, m.body, null)
                else -> {
                    val bytes = readMedia(m) ?: continue
                    sendMedia(target, bytes, m.kind, m.media?.mime ?: "application/octet-stream", m.media?.dur ?: 0)
                }
            }
        }
    }

    // ---------- live location ----------

    private var livePeer: String? = null
    private var liveMid: String? = null
    private var liveUntil: Long = 0
    private var liveTask: java.util.concurrent.ScheduledFuture<*>? = null

    /** Shares where he is for as long as he chose. Every update is its own sealed envelope. */
    fun startLiveLocation(peer: String, minutes: Int) {
        stopLiveLocation()
        val mid = Crypto.b64(Crypto.random(12))
        livePeer = peer
        liveMid = mid
        liveUntil = System.currentTimeMillis() + minutes * 60_000L
        pushLocation()
        liveTask = ticker?.scheduleWithFixedDelay({ runCatching { pushLocation() } }, 60, 60, java.util.concurrent.TimeUnit.SECONDS)
    }

    fun stopLiveLocation() {
        liveTask?.cancel(false)
        liveTask = null
        val mid = liveMid ?: return
        val peer = livePeer ?: return
        livePeer = null
        liveMid = null
        liveUntil = 0
        io.execute {
            val payload = JSONObject().apply { put("k", "loc"); put("mid", mid); put("stop", true) }
            if (Groups.isGroup(peer)) sendToGroup(peer, payload) else sendEnvelope(peer, payload)
        }
    }

    fun sharingLocationWith(): String? = livePeer

    private fun pushLocation() {
        val peer = livePeer ?: return
        val mid = liveMid ?: return
        if (System.currentTimeMillis() > liveUntil) { stopLiveLocation(); return }
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager ?: return
        val loc = runCatching {
            lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
        }.getOrNull() ?: return
        val body = JSONObject().apply {
            put("lat", loc.latitude); put("lon", loc.longitude); put("until", liveUntil)
        }.toString()
        val existing = db.message(mid)
        if (existing == null) {
            db.insert(Message(mid, peer, Message.OUT, "loc", body, null, System.currentTimeMillis(), Message.PENDING, null, false, 0))
        } else {
            db.insert(existing.copy(body = body))
        }
        bump()
        io.execute {
            val payload = JSONObject().apply {
                put("k", "loc"); put("mid", mid); put("lat", loc.latitude); put("lon", loc.longitude); put("until", liveUntil)
                if (Groups.isGroup(peer)) put("gid", peer)
            }
            val ok = if (Groups.isGroup(peer)) sendToGroup(peer, payload) else sendEnvelope(peer, payload)
            db.setState(mid, if (ok) Message.SENT else Message.PENDING)
            bump()
        }
    }

    // ---------- contact cards ----------

    /** Sends someone's card: name, id and their key, so the other side can add them without a QR. */
    fun sendContactCard(peer: String, contactId: String) {
        val c = db.contact(contactId) ?: return
        val x = db.contactX(contactId) ?: ""
        val mid = Crypto.b64(Crypto.random(12))
        val body = JSONObject().apply {
            put("n", c.name); put("id", contactId); put("x", x)
        }.toString()
        val now = System.currentTimeMillis()
        db.insert(Message(mid, peer, Message.OUT, "contact", body, null, now, Message.PENDING, null, false, expiryFor(peer, now)))
        bump()
        io.execute {
            val payload = JSONObject().apply {
                put("k", "contact"); put("mid", mid); put("n", c.name); put("id", contactId); put("x", x)
                if (Groups.isGroup(peer)) put("gid", peer)
            }
            val ok = if (Groups.isGroup(peer)) sendToGroup(peer, payload) else sendEnvelope(peer, payload)
            db.setState(mid, if (ok) Message.SENT else Message.PENDING)
            bump()
        }
    }

    /** Takes a card he was sent and adds that person. */
    fun addFromCard(body: String): Boolean {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return false
        val id = o.optString("id")
        if (!Identity.isValidId(id) || id == myId()) return false
        val x = o.optString("x")
        db.upsertContact(id, o.optString("n").ifBlank { id.take(8) }, x.ifBlank { null })
        if (x.isNotEmpty()) runCatching { peerX[id] = Crypto.unb64(x) }
        bump()
        return true
    }

    // ---------- scheduled messages ----------

    /** He picks the moment; the message waits on this phone until then. */
    fun scheduleText(peer: String, text: String, at: Long) {
        val body = text.trim()
        if (body.isEmpty() || at <= System.currentTimeMillis()) return
        db.addScheduled(Crypto.b64(Crypto.random(12)), peer, body, at)
        bump()
    }

    /** Sends whatever is due. Called on a short tick while the app is running. */
    fun runScheduled(): Int {
        // retry anything still pending while we are connected; the receiver ignores a repeat of
        // the same message id, so a second attempt is safe
        if (conn.value == RelayClient.State.ONLINE) flushPending()
        // a transfer whose pieces stopped coming is dropped instead of sitting in memory forever.
        // The map belongs to the io thread, so the sweep runs there too.
        io.execute {
            val now = System.currentTimeMillis()
            for (mid in incoming.filterValues { (at, _) -> now - at > 120_000 }.keys.toList()) incoming.remove(mid)
        }
        val due = db.dueScheduled(System.currentTimeMillis())
        for ((mid, peer, body) in due) {
            db.deleteScheduled(mid)
            sendText(peer, body)
        }
        if (due.isNotEmpty()) bump()
        return due.size
    }

    // ---------- profile: a short status and a small picture, shared with contacts ----------

    fun myStatus(): String = prefs.status
    fun myAvatar(): String = prefs.avatarB64

    fun saveProfile(status: String, avatarB64: String) {
        prefs.status = status
        prefs.avatarB64 = avatarB64
        bump()
        broadcastProfile()
    }

    fun broadcastProfile() {
        val me = identity ?: return
        val payload = JSONObject().apply {
            put("k", "profile")
            put("n", prefs.name)
            put("s", prefs.status)
            put("a", prefs.avatarB64)
        }
        io.execute { for (c in db.contacts()) sendEnvelope(c.id, payload) }
        if (me.id.isEmpty()) return
    }

    fun contactStatus(id: String): String = db.profile(id).first
    fun contactAvatar(id: String): String = db.profile(id).second

    // ---------- polls ----------

    fun sendPoll(peer: String, question: String, options: List<String>) {
        val q = question.trim()
        val opts = options.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (q.isEmpty() || opts.size < 2) return
        val mid = Crypto.b64(Crypto.random(12))
        val body = JSONObject().apply {
            put("q", q)
            put("o", org.json.JSONArray(opts))
            put("v", JSONObject())
        }.toString()
        val now = System.currentTimeMillis()
        db.insert(Message(mid, peer, Message.OUT, "poll", body, null, now, Message.PENDING, null, false, expiryFor(peer, now)))
        bump()
        io.execute {
            val payload = JSONObject().apply {
                put("k", "poll")
                put("mid", mid)
                put("q", q)
                put("o", org.json.JSONArray(opts))
                if (Groups.isGroup(peer)) put("gid", peer)
            }
            val ok = if (Groups.isGroup(peer)) sendToGroup(peer, payload) else sendEnvelope(peer, payload)
            db.setState(mid, if (ok) Message.SENT else Message.PENDING)
            bump()
        }
    }

    /** One vote each, changeable: voting again moves his mark. */
    fun vote(mid: String, option: Int) {
        val m = db.message(mid) ?: return
        val body = runCatching { JSONObject(m.body) }.getOrNull() ?: return
        val votes = body.optJSONObject("v") ?: JSONObject().also { body.put("v", it) }
        val me = myId()
        val keys = votes.keys().asSequence().toList()
        for (k in keys) {
            val arr = votes.optJSONArray(k) ?: continue
            val kept = (0 until arr.length()).map { arr.getString(it) }.filter { it != me }
            votes.put(k, org.json.JSONArray(kept))
        }
        val key = option.toString()
        val arr = votes.optJSONArray(key) ?: org.json.JSONArray().also { votes.put(key, it) }
        votes.put(key, org.json.JSONArray((0 until arr.length()).map { arr.getString(it) } + me))
        db.insert(m.copy(body = body.toString()))
        bump()
        io.execute {
            val payload = JSONObject().apply {
                put("k", "vote")
                put("mid", mid)
                put("opt", option)
                if (Groups.isGroup(m.peer)) put("gid", m.peer)
            }
            if (Groups.isGroup(m.peer)) sendToGroup(m.peer, payload) else sendEnvelope(m.peer, payload)
        }
    }

    private fun applyVote(mid: String, voter: String, option: Int) {
        val m = db.message(mid) ?: return
        val body = runCatching { JSONObject(m.body) }.getOrNull() ?: return
        val votes = body.optJSONObject("v") ?: JSONObject().also { body.put("v", it) }
        for (k in votes.keys().asSequence().toList()) {
            val arr = votes.optJSONArray(k) ?: continue
            votes.put(k, org.json.JSONArray((0 until arr.length()).map { arr.getString(it) }.filter { it != voter }))
        }
        val key = option.toString()
        val arr = votes.optJSONArray(key) ?: org.json.JSONArray().also { votes.put(key, it) }
        votes.put(key, org.json.JSONArray((0 until arr.length()).map { arr.getString(it) } + voter))
        db.insert(m.copy(body = body.toString()))
        bump()
    }

    fun forwardMany(mids: List<String>, to: List<String>) {
        for (mid in mids) forward(mid, to)
    }

    fun deleteLocalMany(mids: List<String>) {
        for (mid in mids) deleteLocal(mid)
        bump()
    }

    /** Text search across every message this phone holds. Bodies are sealed on disk, so this decrypts them in memory. */
    fun search(query: String): List<Triple<String, String, Long>> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return db.allMessages()
            .filter { !it.deleted && it.body.contains(q, ignoreCase = true) }
            .sortedByDescending { it.ts }
            .take(60)
            .map { Triple(it.peer, it.body, it.ts) }
    }

    fun muteUntil(peer: String): Long = prefs.muteUntil(peer)
    fun setMute(peer: String, until: Long) { prefs.setMuteUntil(peer, until); bump() }
    fun isMuted(peer: String): Boolean = prefs.isMuted(peer)
    fun pinned(peer: String): Boolean = prefs.pinned(peer)
    fun setPinned(peer: String, v: Boolean) { prefs.setPinned(peer, v); bump() }
    fun archived(peer: String): Boolean = prefs.archived(peer)
    fun setArchived(peer: String, v: Boolean) { prefs.setArchived(peer, v); bump() }

    fun publishKeys() {
        val r = relay ?: return
        runCatching { r.publishKeys(Signal.bundle()) }
    }

    private fun flushWaiting(peer: String) {
        val queued = synchronized(waiting) { waiting.remove(peer) } ?: return
        for (payload in queued) {
            val env = Signal.encrypt(peer, payload.toString().toByteArray(Charsets.UTF_8)) ?: continue
            relay?.sendEnvelope(peer, env)
        }
    }

    fun sendText(peer: String, text: String, reply: String? = null) {
        val body = text.trim()
        if (body.isEmpty()) return
        val mid = Crypto.b64(Crypto.random(12))
        val now = System.currentTimeMillis()
        val exp = expiryFor(peer, now)
        val m = Message(mid, peer, Message.OUT, "text", body, null, now, Message.PENDING, reply, false, exp)
        db.insert(m)
        bump()
        io.execute {
            val payload = JSONObject().apply {
                put("k", "text")
                put("mid", mid)
                put("b", body)
                if (reply != null) put("r", reply)
                if (exp > 0) put("x", exp)
                if (Groups.isGroup(peer)) put("gid", peer)
            }
            val ok = if (Groups.isGroup(peer)) sendToGroup(peer, payload) else sendEnvelope(peer, payload)
            db.setState(mid, if (ok) Message.SENT else Message.PENDING)
            bump()
        }
    }

    fun sendPhoto(peer: String, uri: Uri) {
        io.execute {
            val bytes = compressImage(uri) ?: return@execute
            sendMedia(peer, bytes, "image", "image/jpeg", 0)
        }
    }

    fun sendVoice(peer: String, file: File, durationSec: Int) {
        io.execute {
            val bytes = file.readBytes()
            sendMedia(peer, bytes, "voice", "audio/mp4", durationSec)
            file.delete()
        }
    }

    private fun sendMedia(peer: String, bytes: ByteArray, kind: String, mime: String, dur: Int) {
        if (bytes.isEmpty() || bytes.size > MAX_MEDIA) return
        val mid = Crypto.b64(Crypto.random(12))
        val path = mediaPath(mid)
        runCatching { path.writeBytes(LocalCipher.encrypt(bytes)) }
        val meta = MediaMeta(path.absolutePath, mime, dur, bytes.size.toLong())
        val nowMs = System.currentTimeMillis()
        val exp = expiryFor(peer, nowMs)
        db.insert(Message(mid, peer, Message.OUT, kind, "", meta, nowMs, Message.PENDING, null, false, exp))
        bump()

        val total = (bytes.size + CHUNK - 1) / CHUNK
        val okMeta = sendEnvelope(peer, JSONObject().apply {
            put("k", "media")
            put("mid", mid)
            put("kind", kind)
            put("mime", mime)
            put("dur", dur)
            put("n", total)
            put("ts", nowMs)
            if (exp > 0) put("x", exp)
            if (Groups.isGroup(peer)) put("gid", peer)
        })
        var ok = okMeta
        for (i in 0 until total) {
            val part = bytes.copyOfRange(i * CHUNK, minOf(bytes.size, (i + 1) * CHUNK))
            val sent = sendEnvelope(peer, JSONObject().apply {
                put("k", "chunk")
                put("mid", mid)
                put("i", i)
                put("n", total)
                put("d", Crypto.b64(part))
            })
            if (!sent) ok = false
        }
        db.setState(mid, if (ok) Message.SENT else Message.PENDING)
        bump()
    }

    private fun flushPending() {
        io.execute {
            for (m in db.pending()) {
                when (m.kind) {
                    "text" -> {
                        val ok = sendEnvelope(m.peer, JSONObject().apply {
                            put("k", "text"); put("mid", m.mid); put("b", m.body)
                            if (m.reply != null) put("r", m.reply)
                        })
                        if (ok) db.setState(m.mid, Message.SENT)
                    }
                    else -> {
                        val file = m.media?.path?.let { File(it) }
                        if (file != null && file.exists()) {
                            val bytes = LocalCipher.decrypt(file.readBytes()) ?: continue
                            val total = (bytes.size + CHUNK - 1) / CHUNK
                            sendEnvelope(m.peer, JSONObject().apply {
                                put("k", "media"); put("mid", m.mid); put("kind", m.kind)
                                put("mime", m.media?.mime ?: ""); put("dur", m.media?.dur ?: 0)
                                put("n", total); put("ts", m.ts)
                            })
                            var all = true
                            for (i in 0 until total) {
                                val part = bytes.copyOfRange(i * CHUNK, minOf(bytes.size, (i + 1) * CHUNK))
                                all = all && sendEnvelope(m.peer, JSONObject().apply {
                                    put("k", "chunk"); put("mid", m.mid); put("i", i); put("n", total)
                                    put("d", Crypto.b64(part))
                                })
                            }
                            if (all) db.setState(m.mid, Message.SENT)
                        }
                    }
                }
            }
            bump()
        }
    }

    fun sendTyping(peer: String) {
        if (!prefs.typingOn) return
        val now = System.currentTimeMillis()
        if (now - lastTypingSent < 2500) return
        lastTypingSent = now
        io.execute { sendEnvelope(peer, JSONObject().put("k", "typing")) }
    }

    fun sendReceipts(peer: String, ids: List<String>, read: Boolean) {
        if (ids.isEmpty()) return
        if (!prefs.receiptsOn) return
        io.execute {
            sendEnvelope(peer, JSONObject().apply {
                put("k", if (read) "read" else "delivered")
                put("ids", org.json.JSONArray(ids))
            })
        }
    }

    fun deleteForBoth(peer: String, mids: List<String>) {
        mids.forEach { db.markDeleted(it) }
        bump()
        io.execute {
            sendEnvelope(peer, JSONObject().apply {
                put("k", "delete")
                put("ids", org.json.JSONArray(mids))
            })
        }
    }

    fun deleteLocal(mid: String) {
        db.deleteLocal(mid)
        bump()
    }

    // ---------- receiving ----------

    private fun handleEnvelope(fromId: String, env: JSONObject) {
        if (identity == null) return
        val plain = Signal.decrypt(fromId, env) ?: return
        val payload = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return
        if (db.contact(fromId) == null) return   // only people we added can reach us

        when (payload.optString("k")) {
            "text" -> {
                val mid = payload.getString("mid")
                val gid = payload.optString("gid").takeIf { Groups.isGroup(it) && db.group(it) != null }
                val chat = gid ?: fromId
                if (db.message(mid) == null) {
                    db.insert(
                        Message(
                            mid, chat, Message.IN, "text", payload.optString("b"), null,
                            payload.optLong("ts", System.currentTimeMillis()), Message.DELIVERED,
                            payload.optString("r").takeIf { it.isNotEmpty() }, false,
                            payload.optLong("x", 0), if (gid != null) fromId else null
                        )
                    )
                    bump()
                    notifyIncoming(chat, payload.optString("b"))
                }
                sendReceipts(fromId, listOf(mid), false)
            }
            "loc" -> {
                val mid = payload.getString("mid")
                val gid = payload.optString("gid").takeIf { Groups.isGroup(it) && db.group(it) != null }
                val chat = gid ?: fromId
                val body = if (payload.optBoolean("stop", false)) {
                    JSONObject().apply { put("stop", true) }.toString()
                } else {
                    JSONObject().apply {
                        put("lat", payload.optDouble("lat")); put("lon", payload.optDouble("lon")); put("until", payload.optLong("until"))
                    }.toString()
                }
                val existing = db.message(mid)
                if (existing == null) {
                    db.insert(
                        Message(
                            mid, chat, Message.IN, "loc", body, null,
                            System.currentTimeMillis(), Message.DELIVERED, null, false, 0,
                            if (gid != null) fromId else null
                        )
                    )
                } else {
                    db.insert(existing.copy(body = body))
                }
                bump()
                sendReceipts(fromId, listOf(mid), false)
            }
            "contact" -> {
                val mid = payload.getString("mid")
                val gid = payload.optString("gid").takeIf { Groups.isGroup(it) && db.group(it) != null }
                val chat = gid ?: fromId
                if (db.message(mid) == null) {
                    val body = JSONObject().apply {
                        put("n", payload.optString("n"))
                        put("id", payload.optString("id"))
                        put("x", payload.optString("x"))
                    }.toString()
                    db.insert(
                        Message(
                            mid, chat, Message.IN, "contact", body, null,
                            payload.optLong("ts", System.currentTimeMillis()), Message.DELIVERED, null, false,
                            payload.optLong("x", 0), if (gid != null) fromId else null
                        )
                    )
                    bump()
                    notifyIncoming(chat, payload.optString("n"))
                }
                sendReceipts(fromId, listOf(mid), false)
            }
            "profile" -> {
                if (db.contact(fromId) != null) {
                    val nm = payload.optString("n")
                    if (nm.isNotBlank()) db.upsertContact(fromId, nm, null)
                    db.setProfile(fromId, payload.optString("s"), payload.optString("a"))
                    bump()
                }
            }
            "poll" -> {
                val mid = payload.getString("mid")
                val gid = payload.optString("gid").takeIf { Groups.isGroup(it) && db.group(it) != null }
                val chat = gid ?: fromId
                if (db.message(mid) == null) {
                    val opts = payload.optJSONArray("o") ?: org.json.JSONArray()
                    val body = JSONObject().apply {
                        put("q", payload.optString("q"))
                        put("o", opts)
                        put("v", JSONObject())
                    }.toString()
                    db.insert(
                        Message(
                            mid, chat, Message.IN, "poll", body, null,
                            payload.optLong("ts", System.currentTimeMillis()), Message.DELIVERED, null, false,
                            payload.optLong("x", 0), if (gid != null) fromId else null
                        )
                    )
                    bump()
                    notifyIncoming(chat, payload.optString("q"))
                }
                sendReceipts(fromId, listOf(mid), false)
            }
            "vote" -> applyVote(payload.optString("mid"), fromId, payload.optInt("opt", -1))
            "grpjoin" -> {
                val gid = payload.optString("gid")
                val who = payload.optString("me")
                val me = identity
                val g = db.group(gid)
                if (me != null && g != null && g.admin == me.id && Identity.isValidId(who)) {
                    if (db.contact(who) == null) db.upsertContact(who, payload.optString("n").ifBlank { who.take(8) }, "")
                    addGroupMember(gid, who)
                }
            }
            "grp" -> {
                if (Groups.verify(payload)) {
                    val rec = payload.getJSONObject("rec")
                    val members = Groups.members(rec)
                    if (members.contains(myId())) {
                        db.upsertGroup(
                            Group(
                                rec.getString("gid"), rec.getString("name"), rec.getString("by"),
                                members, Groups.hash(payload), payload.toString(), rec.getLong("at")
                            )
                        )
                        bump()
                    }
                }
            }
            "media" -> {
                val mid = payload.getString("mid")
                incoming[mid] = System.currentTimeMillis() to HashMap()
                val gid = payload.optString("gid").takeIf { Groups.isGroup(it) && db.group(it) != null }
                val chat = gid ?: fromId
                if (db.message(mid) == null) {
                    db.insert(
                        Message(
                            mid, chat, Message.IN, payload.optString("kind"), "",
                            MediaMeta("", payload.optString("mime"), payload.optInt("dur"), 0),
                            payload.optLong("ts", System.currentTimeMillis()), Message.DELIVERED, null, false,
                            payload.optLong("x", 0), if (gid != null) fromId else null
                        )
                    )
                    bump()
                }
            }
            "chunk" -> {
                val mid = payload.getString("mid")
                val i = payload.getInt("i")
                val n = payload.getInt("n")
                val data = Crypto.unb64(payload.getString("d"))
                val parts = incoming.getOrPut(mid) { System.currentTimeMillis() to HashMap() }.second
                parts[i] = data
                if (parts.size == n && (0 until n).all { parts.containsKey(it) }) {
                    incoming.remove(mid)
                    val all = java.io.ByteArrayOutputStream()
                    for (k in 0 until n) all.write(parts[k] ?: ByteArray(0))
                    val bytes = all.toByteArray()
                    val path = mediaPath(mid)
                    runCatching { path.writeBytes(LocalCipher.encrypt(bytes)) }
                    val existing = db.message(mid)
                    val meta = MediaMeta(path.absolutePath, existing?.media?.mime ?: "", existing?.media?.dur ?: 0, bytes.size.toLong())
                    db.insert(
                        Message(
                            mid, existing?.peer ?: fromId, Message.IN, existing?.kind ?: "image", "",
                            meta, existing?.ts ?: System.currentTimeMillis(), Message.DELIVERED, null, false,
                            existing?.expires ?: payload.optLong("x", 0), existing?.sender
                        )
                    )
                    bump()
                    notifyIncoming(existing?.peer ?: fromId, if ((existing?.kind ?: "image") == "image") "📷" else "🎤")
                    sendReceipts(fromId, listOf(mid), false)
                }
            }
            "delivered" -> {
                val arr = payload.optJSONArray("ids") ?: return
                for (i in 0 until arr.length()) db.setState(arr.getString(i), Message.DELIVERED)
                bump()
            }
            "read" -> {
                val arr = payload.optJSONArray("ids") ?: return
                for (i in 0 until arr.length()) db.setState(arr.getString(i), Message.READ)
                bump()
            }
            "react" -> {
                val mid = payload.optString("mid")
                if (mid.isNotEmpty() && db.message(mid) != null) {
                    db.setReaction(mid, false, payload.optString("e"))
                    bump()
                }
            }
            "typing" -> {
                if (!prefs.typingOn) return
                typingPeers.value = typingPeers.value + fromId
                typingTimers.remove(fromId)?.let { android.os.Handler(android.os.Looper.getMainLooper()).removeCallbacks(it) }
                val r = Runnable { typingPeers.value = typingPeers.value - fromId }
                typingTimers[fromId] = r
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(r, 4000)
            }
            "delete" -> {
                val arr = payload.optJSONArray("ids") ?: return
                for (i in 0 until arr.length()) db.markDeleted(arr.getString(i))
                bump()
            }
        }
    }

    private fun notifyIncoming(fromId: String, text: String) {
        if (foreground.get()) return
        if (prefs.isMuted(fromId)) return
        val name = db.contact(fromId)?.name ?: return
        Notify.message(app, fromId, name, text, prefs.notifText)
    }

    // ---------- helpers ----------

    fun mediaPath(mid: String): File {
        val dir = File(app.filesDir, "media")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "$mid.enc")
    }

    fun readMedia(m: Message): ByteArray? {
        val path = m.media?.path ?: return null
        val f = File(path)
        if (!f.exists()) return null
        return LocalCipher.decrypt(f.readBytes())
    }

    private fun compressImage(uri: Uri): ByteArray? {
        return try {
        val input = app.contentResolver.openInputStream(uri) ?: return null
        val raw = input.readBytes()
        input.close()
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
        var scale = 1
        while (opts.outWidth / scale > 1600 || opts.outHeight / scale > 1600) scale *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = scale }
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts) ?: return raw
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        out.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    /** A small square-ish avatar, kept under about 40 KB so it travels in one envelope. */
    fun avatarFromUri(uri: Uri): String? {
        return try {
            val input = app.contentResolver.openInputStream(uri) ?: return null
            val raw = input.readBytes()
            input.close()
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
            var scale = 1
            while (opts.outWidth / scale > 320 || opts.outHeight / scale > 320) scale *= 2
            val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = scale })
                ?: return null
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
            Crypto.b64Std(out.toByteArray())
        } catch (e: Exception) {
            null
        }
    }

    fun contacts(): List<Contact> = db.contacts()

    fun messages(peer: String): List<Message> = db.messages(peer)

    fun contactName(id: String): String =
        if (Groups.isGroup(id)) (db.group(id)?.name ?: "مجموعة") else (db.contact(id)?.name ?: id.take(8))

    fun bump() {
        rev.value = rev.value + 1
    }
}
