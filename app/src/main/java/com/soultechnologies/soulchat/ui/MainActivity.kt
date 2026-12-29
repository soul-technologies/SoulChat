package com.soultechnologies.soulchat.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    private val incoming = mutableStateOf<Route?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Hub.init(applicationContext)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (Hub.hasAccount) {
            runCatching { ContextCompat.startForegroundService(this, Intent(this, RelayService::class.java)) }
        }
        incoming.value = routeFromIntent(intent)
        setContent { SoulChatTheme { AppRoot() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incoming.value = routeFromIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        Hub.foreground.set(true)
        // the app-wide switch covers every screen, not only an open chat
        com.soultechnologies.soulchat.util.ScreenGuard.apply(this, Hub.prefs.screenshotAll)
    }

    override fun onPause() {
        Hub.foreground.set(false)
        super.onPause()
    }

    private fun routeFromIntent(intent: Intent?): Route {
        val peer = intent?.getStringExtra("peer")
        if (!peer.isNullOrEmpty()) return Route.Chat(peer)
        val data = intent?.data?.toString()
        if (data != null && data.startsWith("soulchat://add")) return Route.Add(data)
        return Route.Chats
    }

    @Composable
    private fun AppRoot() {
        var onboarded by remember { mutableStateOf(Hub.hasAccount) }
        var route by remember { mutableStateOf<Route>(Route.Chats) }
        val rev by Hub.rev.collectAsState()
        val target by incoming

        LaunchedEffect(target) {
            if (target != null && onboarded) {
                route = target!!
                incoming.value = null
            }
        }

        if (!onboarded) {
            OnboardingScreen(onDone = { onboarded = true; route = Route.Chats })
            return
        }

        AnimatedContent(
            targetState = route,
            transitionSpec = {
                (fadeIn(tween(190)) + slideInHorizontally(tween(240)) { it / 14 }) togetherWith fadeOut(tween(120))
            },
            label = "screen"
        ) { r ->
            when (r) {
                is Route.Chats -> ChatsScreen(
                    rev = rev,
                    onOpen = { route = Route.Chat(it) },
                    onAdd = { route = Route.Add() },
                    onSettings = { route = Route.Settings }
                )
                is Route.Chat -> ChatScreen(peer = r.peer, rev = rev, onBack = { route = Route.Chats })
                is Route.Add -> AddContactScreen(
                    prefill = r.prefill,
                    onBack = { route = Route.Chats },
                    onAdded = { id -> route = Route.Chat(id) }
                )
                is Route.Settings -> SettingsScreen(onBack = { route = Route.Chats }, onRecovery = { route = Route.Recovery })
                is Route.Recovery -> RecoveryScreen(onBack = { route = Route.Settings })
            }
        }
    }
}
