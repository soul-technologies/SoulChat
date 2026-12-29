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
        get() = sp.getBoolean("typing", true)
        set(v) = sp.edit().putBoolean("typing", v).apply()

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

    companion object {
        // His own relay, deployed 29 Dec 2026; Settings still shows it and lets him change it.
        const val DEFAULT_RELAY = "wss://soulchat-relay.ganzouri313.workers.dev/ws"
    }
}
