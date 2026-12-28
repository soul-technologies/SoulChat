package com.soultechnologies.soulchat.net

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.soultechnologies.soulchat.Hub

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Hub.init(ctx)
        if (!Hub.hasAccount) return
        runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, RelayService::class.java))
        }
    }
}
