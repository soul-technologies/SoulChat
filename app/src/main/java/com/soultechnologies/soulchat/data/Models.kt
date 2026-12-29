package com.soultechnologies.soulchat.data

data class Contact(
    val id: String,
    val name: String,
    val addedAt: Long,
    val lastText: String = "",
    val lastTs: Long = 0,
    val lastKind: String = "text"
)

data class Group(
    val id: String,
    val name: String,
    val admin: String,
    val members: List<String>,
    val head: String,
    val record: String,
    val at: Long
)

data class MediaMeta(
    val path: String,
    val mime: String,
    val dur: Int = 0,
    val size: Long = 0
)

data class Message(
    val mid: String,
    val peer: String,
    val dir: Int,            // 0 = in, 1 = out
    val kind: String,        // text | image | voice
    val body: String,
    val media: MediaMeta?,
    val ts: Long,
    val state: Int,          // 0 pending, 1 sent, 2 delivered, 3 read
    val reply: String? = null,
    val deleted: Boolean = false,
    val expires: Long = 0,         // when this message disappears, 0 = never
    val sender: String? = null     // who sent it, inside a group; null for a one-to-one chat
) {
    companion object {
        const val IN = 0
        const val OUT = 1
        const val PENDING = 0
        const val SENT = 1
        const val DELIVERED = 2
        const val READ = 3
    }
}
