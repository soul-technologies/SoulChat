package com.soultechnologies.soulchat.data

import android.content.Context
import com.soultechnologies.soulchat.core.Identity
import com.soultechnologies.soulchat.core.LocalCipher

/** Account and settings, in one small file. The phrase itself is sealed with the phone's keystore key. */
class Prefs(ctx: Context) {

    private val sp = ctx.getSharedPreferences("soulchat", Context.MODE_PRIVATE)

    var name: String
        get() = sp.getString("name", "") ?: ""
        set(v) = sp.edit().putString("name", v).apply()

    var typingOn: Boolean
        get() = sp.getBoolean("typing", false)
        set(v) = sp.edit().putBoolean("typing", v).apply()

    /** Show the message itself in the notification. Off unless he turns it on. */
    var notifText: Boolean
        get() = sp.getBoolean("notifText", false)
        set(v) = sp.edit().putBoolean("notifText", v).apply()

    var receiptsOn: Boolean
        get() = sp.getBoolean("receipts", true)
        set(v) = sp.edit().putBoolean("receipts", v).apply()

    var relayUrl: String
        get() = sp.getString("relay", DEFAULT_RELAY) ?: DEFAULT_RELAY
        set(v) = sp.edit().putString("relay", v).apply()

    val hasAccount: Boolean get() = sp.getString("mnemonic", null) != null

    fun saveIdentity(identity: Identity) {
        sp.edit().putString("mnemonic", LocalCipher.encryptString(identity.mnemonic.joinToString(" "))).apply()
    }

    fun identity(): Identity? {
        val sealed = sp.getString("mnemonic", null) ?: return null
        val phrase = LocalCipher.decryptString(sealed) ?: return null
        return Identity(phrase.split(" "))
    }

    fun wipe() = sp.edit().clear().apply()


    // ---- privacy, his rules: off by default, every duration his to set ----

    /** Whole-app switch. Off unless he turns it on. */
    var screenshotAll: Boolean
        get() = sp.getBoolean("shotAll", false)
        set(v) = sp.edit().putBoolean("shotAll", v).apply()

    /** A single chat's override: null means follow the app-wide switch. */
    fun screenshotOverride(peer: String): Boolean? = when (sp.getString("shot:$peer", null)) {
        "on" -> true
        "off" -> false
        else -> null
    }

    fun setScreenshotOverride(peer: String, value: Boolean?) {
        sp.edit().apply {
            if (value == null) remove("shot:$peer") else putString("shot:$peer", if (value) "on" else "off")
        }.apply()
    }

    fun screenshotBlocked(peer: String): Boolean = screenshotOverride(peer) ?: screenshotAll

    /** Automatic deletion of old messages. Off until he turns it on and picks the period. */
    var autoDeleteOn: Boolean
        get() = sp.getBoolean("autoDelOn", false)
        set(v) = sp.edit().putBoolean("autoDelOn", v).apply()

    var autoDeleteHours: Int
        get() = sp.getInt("autoDelHours", 720)
        set(v) = sp.edit().putInt("autoDelHours", v).apply()

    /** Per chat: messages disappear after this many hours. 0 = off, which is where every chat starts. */
    fun disappearingHours(peer: String): Int = sp.getInt("gone:$peer", 0)

    fun setDisappearingHours(peer: String, hours: Int) {
        sp.edit().apply { if (hours <= 0) remove("gone:$peer") else putInt("gone:$peer", hours) }.apply()
    }

    /** Muted until this moment; -1 means until he lifts it. 0 = not muted. */
    fun muteUntil(peer: String): Long = sp.getLong("mute:$peer", 0)

    fun setMuteUntil(peer: String, until: Long) {
        sp.edit().apply { if (until <= 0) remove("mute:$peer") else putLong("mute:$peer", until) }.apply()
    }

    fun isMuted(peer: String): Boolean {
        val until = muteUntil(peer)
        return until == -1L || until > System.currentTimeMillis()
    }

    fun pinned(peer: String): Boolean = sp.getBoolean("pin:$peer", false)
    fun setPinned(peer: String, v: Boolean) { sp.edit().putBoolean("pin:$peer", v).apply() }

    fun archived(peer: String): Boolean = sp.getBoolean("arch:$peer", false)
    fun setArchived(peer: String, v: Boolean) { sp.edit().putBoolean("arch:$peer", v).apply() }

    var status: String
        get() = sp.getString("status", "") ?: ""
        set(v) = sp.edit().putString("status", v).apply()

    var avatarB64: String
        get() = sp.getString("avatar", "") ?: ""
        set(v) = sp.edit().putString("avatar", v).apply()

    companion object {
        // His own relay, deployed 29 Dec 2026; Settings still shows it and lets him change it.
        const val DEFAULT_RELAY = "wss://soulchat-relay.ganzouri313.workers.dev/ws"
    }
}
