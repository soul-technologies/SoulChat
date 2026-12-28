package com.soultechnologies.soulchat.net

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.soultechnologies.soulchat.Hub

/** Keeps the socket to the relay alive so a message arrives while the app is closed. */
class RelayService : Service() {

    override fun onCreate() {
        super.onCreate()
        startForeground(Notify.ID_SERVICE, Notify.service(this))
        Hub.startRelay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Hub.startRelay()
        return START_STICKY
    }

    override fun onDestroy() {
        Hub.stopRelay()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
