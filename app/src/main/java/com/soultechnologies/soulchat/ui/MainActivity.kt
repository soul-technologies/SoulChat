package com.soultechnologies.soulchat.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.core.content.ContextCompat
import com.soultechnologies.soulchat.Hub
import com.soultechnologies.soulchat.net.RelayService

sealed interface Route {
    data object Chats : Route
    data class Chat(val peer: String) : Route
    data class Add(val prefill: String? = null) : Route
    data object Settings : Route
    data object Recovery : Route
}

class MainActivity : ComponentActivity() {

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Hub.init(applicationContext)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (Hub.hasAccount) {
            runCatching { ContextCompat.startForegroundService(this, Intent(this, RelayService::class.java)) }
        }
        setContent { SoulChatTheme { AppRoot(initial = routeFromIntent(intent)) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pending.value = routeFromIntent(intent)
    }

    private val pending = mutableStateOf<Route?>(null)

    private fun routeFromIntent(intent: Intent?): Route {
        val peer = intent?.getStringExtra("peer")
        if (!peer.isNullOrEmpty()) return Route.Chat(peer)
        val data = intent?.data?.toString()
        if (data != null && data.startsWith("soulchat://add")) return Route.Add(data)
        return Route.Chats
    }

    @Composable
    private fun AppRoot(initial: Route) {
        val hasAccount = Hub.hasAccount
        var route by remember { mutableStateOf(if (hasAccount) initial else Route.Chats) }
        var onboarded by remember { mutableStateOf(hasAccount) }
        val incoming by pending
        if (incoming != null && onboarded) {
            route = incoming!!
            pending.value = null
        }
        val rev by Hub.rev.collectAsState()

        if (!onboarded) {
            OnboardingScreen(onDone = { onboarded = true; route = Route.Chats })
            return
        }
        when (val r = route) {
            is Route.Chats -> ChatsScreen(
                rev = rev,
                onOpen = { route = Route.Chat(it) },
                onAdd = { route = Route.Add() },
                onSettings = { route = Route.Settings }
            )
            is Route.Chat -> ChatScreen(peer = r.peer, rev = rev, onBack = { route = Route.Chats })
            is Route.Add -> AddContactScreen(prefill = r.prefill, onBack = { route = Route.Chats }, onAdded = { id -> route = Route.Chat(id) })
            is Route.Settings -> SettingsScreen(onBack = { route = Route.Chats }, onRecovery = { route = Route.Recovery })
            is Route.Recovery -> RecoveryScreen(onBack = { route = Route.Settings })
        }
    }
}
