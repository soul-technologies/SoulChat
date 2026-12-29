package com.soultechnologies.soulchat

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import com.soultechnologies.soulchat.net.Notify
import com.soultechnologies.soulchat.net.RelayService

class SoulChatApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Hub.init(this)
        Notify.channels(this)
        if (Hub.hasAccount) {
            Thread { runCatching { Hub.runAutoDelete() } }.start()
            runCatching {
                ContextCompat.startForegroundService(this, Intent(this, RelayService::class.java))
            }
        }
    }
}
