package com.soultechnologies.soulchat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.soultechnologies.soulchat.BuildConfig
import com.soultechnologies.soulchat.Hub
import com.soultechnologies.soulchat.R
import com.soultechnologies.soulchat.util.Updater

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onRecovery: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(Hub.prefs.name) }
    var typing by remember { mutableStateOf(Hub.prefs.typingOn) }
    var receipts by remember { mutableStateOf(Hub.prefs.receiptsOn) }
    var relay by remember { mutableStateOf(Hub.prefs.relayUrl) }
    var status by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = null) } },
                title = { Text(stringResource(R.string.settings)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState())
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.your_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { Hub.prefs.name = name; Hub.bump(); status = ctx.getString(R.string.save_label) }) {
                Text(stringResource(R.string.save_label))
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            ToggleRow(stringResource(R.string.typing_on), typing) { typing = it; Hub.prefs.typingOn = it }
            ToggleRow(stringResource(R.string.read_receipts), receipts) { receipts = it; Hub.prefs.receiptsOn = it }

            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRecovery, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.show_recovery))
            }
            TextButton(onClick = {
                status = ctx.getString(R.string.update_checking)
                Updater.check(ctx) { status = it }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.check_updates)) }

            if (BuildConfig.OWNER) {
                Spacer(Modifier.height(8.dp))
                Text("Relay", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = relay,
                    onValueChange = { relay = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = { Hub.setRelayUrl(relay.trim()); status = "relay saved" }) { Text("Save relay") }
            }

            Spacer(Modifier.height(8.dp))
            if (status != null) {
                Text(status!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text(
                if (BuildConfig.OWNER) stringResource(R.string.about_body) else "SoulChat ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "ID: ${Hub.myId().take(12)}…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecoveryScreen(onBack: () -> Unit) {
    val words = remember { Hub.mnemonic() }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = null) } },
                title = { Text(stringResource(R.string.recovery_title)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(20.dp)) {
            Text(stringResource(R.string.recovery_note), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            words.forEachIndexed { i, w ->
                Text("${i + 1}.  $w", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 3.dp))
            }
        }
    }
}
