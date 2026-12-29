package com.soultechnologies.soulchat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.soultechnologies.soulchat.util.Backup
import com.soultechnologies.soulchat.util.Updater

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onRecovery: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(Hub.prefs.name) }
    var typing by remember { mutableStateOf(Hub.prefs.typingOn) }
    var receipts by remember { mutableStateOf(Hub.prefs.receiptsOn) }
    var notifText by remember { mutableStateOf(Hub.prefs.notifText) }
    var relay by remember { mutableStateOf(Hub.prefs.relayUrl) }
    var status by remember { mutableStateOf<String?>(null) }
    var shotsAll by remember { mutableStateOf(Hub.prefs.screenshotAll) }
    var autoDel by remember { mutableStateOf(Hub.prefs.autoDeleteOn) }
    var autoHours by remember { mutableStateOf(Hub.prefs.autoDeleteHours) }
    var askAuto by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf(Hub.myStatus()) }
    var avatarB64 by remember { mutableStateOf(Hub.myAvatar()) }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) Hub.avatarFromUri(uri)?.let { avatarB64 = it }
    }
    var busy by remember { mutableStateOf(false) }

    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            busy = true
            Thread {
                val ok = runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(Backup.export(ctx)) }
                }.isSuccess
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    busy = false
                    status = if (ok) ctx.getString(R.string.backup_done) else ctx.getString(R.string.backup_failed)
                }
            }.start()
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            Thread {
                val n = runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                    Backup.restore(ctx, bytes)
                }.getOrDefault(-1)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    busy = false
                    status = if (n >= 0) ctx.getString(R.string.backup_restored, n) else ctx.getString(R.string.backup_failed)
                }
            }.start()
        }
    }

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

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = statusText,
                onValueChange = { statusText = it },
                label = { Text(stringResource(R.string.profile_status)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                Button(onClick = { pickAvatar.launch("image/*") }) { Text(stringResource(R.string.profile_photo)) }
                Spacer(Modifier.size(8.dp))
                Button(onClick = { Hub.saveProfile(statusText, avatarB64); status = ctx.getString(R.string.save_label) }) {
                    Text(stringResource(R.string.profile_save))
                }
            }
            Text(
                stringResource(R.string.profile_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            ToggleRow(stringResource(R.string.typing_on), typing) { typing = it; Hub.prefs.typingOn = it }
            ToggleRow(stringResource(R.string.read_receipts), receipts) { receipts = it; Hub.prefs.receiptsOn = it }
            ToggleRow(stringResource(R.string.notif_text), notifText) { notifText = it; Hub.prefs.notifText = it }
            Text(
                stringResource(R.string.notif_text_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = { keepRunning(ctx) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.keep_running))
            }
            Text(
                stringResource(R.string.keep_running_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.privacy_title), style = MaterialTheme.typography.titleMedium)
            ToggleRow(stringResource(R.string.screenshots_all), shotsAll) {
                shotsAll = it
                Hub.prefs.screenshotAll = it
                com.soultechnologies.soulchat.util.ScreenGuard.apply(ctx as? android.app.Activity, it)
            }
            Text(
                stringResource(R.string.screenshots_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(8.dp))
            ToggleRow(stringResource(R.string.auto_delete_title), autoDel) { on ->
                if (on) askAuto = true else {
                    autoDel = false
                    Hub.prefs.autoDeleteOn = false
                }
            }
            Text(
                stringResource(R.string.auto_delete_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (autoDel) {
                Text(stringResource(R.string.auto_delete_keep), style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth()) {
                    listOf(1 to R.string.hours_1, 24 to R.string.hours_24, 168 to R.string.days_7, 720 to R.string.days_30).forEach { (h, label) ->
                        TextButton(onClick = { autoHours = h; Hub.prefs.autoDeleteHours = h }) {
                            Text(
                                stringResource(label),
                                color = if (autoHours == h) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                val preset = autoHours == 1 || autoHours == 24 || autoHours == 168 || autoHours == 720
                OutlinedTextField(
                    value = if (preset) "" else autoHours.toString(),
                    onValueChange = { v ->
                        v.filter { it.isDigit() }.toIntOrNull()?.let { if (it > 0) { autoHours = it; Hub.prefs.autoDeleteHours = it } }
                    },
                    label = { Text(stringResource(R.string.auto_delete_custom)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRecovery, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.show_recovery))
            }
            TextButton(onClick = {
                status = ctx.getString(R.string.update_checking)
                Updater.check(ctx) { status = it }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.check_updates)) }

            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.backup_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.backup_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { saveBackup.launch("soulchat-backup.scb") },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.backup_save)) }
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.OutlinedButton(
                onClick = { openBackup.launch(arrayOf("*/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.backup_restore)) }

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

    if (askAuto) {
        AutoDeleteDialog(
            hours = autoHours,
            onConfirm = {
                autoDel = true
                Hub.prefs.autoDeleteOn = true
                askAuto = false
            },
            onCancel = {
                askAuto = false
                autoDel = false
            }
        )
    }
}

@Composable
private fun AutoDeleteDialog(hours: Int, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val keep = when (hours) {
        1 -> stringResource(R.string.hours_1)
        24 -> stringResource(R.string.hours_24)
        168 -> stringResource(R.string.days_7)
        720 -> stringResource(R.string.days_30)
        else -> "$hours"
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.auto_delete_title)) },
        text = { Text(stringResource(R.string.auto_delete_confirm, keep)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.turn_on)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel_label)) } }
    )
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

/** Asks Android to leave SoulChat alone; MIUI also has its own autostart list, which this opens as a fallback. */
private fun keepRunning(ctx: android.content.Context) {
    val pm = ctx.getSystemService(android.os.PowerManager::class.java)
    val asked = if (pm != null && !pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
        runCatching {
            ctx.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:" + ctx.packageName)
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
    } else false
    if (!asked) {
        runCatching {
            ctx.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + ctx.packageName)
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
