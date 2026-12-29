package com.soultechnologies.soulchat.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.soultechnologies.soulchat.Hub
import com.soultechnologies.soulchat.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddContactScreen(prefill: String?, onBack: () -> Unit, onAdded: (String) -> Unit) {
    val ctx = LocalContext.current
    val invite = remember { Hub.inviteLink() }
    var code by remember { mutableStateOf(prefill ?: "") }
    var error by remember { mutableStateOf(false) }
    var askGroup by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }

    val qr: Bitmap? = remember(invite) {
        runCatching {
            val m = QRCodeWriter().encode(invite, BarcodeFormat.QR_CODE, 600, 600, mapOf(EncodeHintType.MARGIN to 1))
            val b = Bitmap.createBitmap(600, 600, Bitmap.Config.RGB_565)
            for (x in 0 until 600) for (y in 0 until 600) b.setPixel(x, y, if (m[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            b
        }.getOrNull()
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (contents != null) {
            if (Hub.addContactFromLink(contents)) {
                Hub.parseInvite(contents)?.let { onAdded(it.first) }
            } else error = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = null) } },
                title = { Text(stringResource(R.string.add_contact)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(20.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.my_code), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            if (qr != null) {
                Image(qr.asImageBitmap(), contentDescription = null, modifier = Modifier.size(240.dp))
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.invite_text, invite))
                }
                ctx.startActivity(Intent.createChooser(send, null))
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.share_invite)) }

            Spacer(Modifier.height(24.dp))
            Button(onClick = {
                val opts = ScanOptions().apply {
                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    setPrompt(ctx.getString(R.string.scan_hint))
                    setBeepEnabled(false)
                    setOrientationLocked(false)
                }
                scanner.launch(opts)
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.scan_qr)) }

            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it; error = false },
                label = { Text(stringResource(R.string.add_by_code)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { askGroup = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.new_group))
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                if (Hub.addContactFromLink(code)) {
                    Hub.parseInvite(code)?.let { onAdded(it.first) }
                } else {
                    val gid = Hub.addGroupFromLink(code)
                    if (gid != null) onAdded(gid) else error = true
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.add_label)) }
            if (error) {
                Text(
                    stringResource(R.string.invalid_code),
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }

    if (askGroup) {
        AlertDialog(
            onDismissRequest = { askGroup = false },
            title = { Text(stringResource(R.string.new_group)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = groupName,
                        onValueChange = { groupName = it },
                        label = { Text(stringResource(R.string.group_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.group_members), style = MaterialTheme.typography.labelLarge)
                    Hub.contacts().forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Checkbox(
                                checked = picked.contains(c.id),
                                onCheckedChange = { on ->
                                    picked = if (on) picked + c.id else picked - c.id
                                }
                            )
                            Text(c.name)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = picked.isNotEmpty(),
                    onClick = {
                        val gid = Hub.createGroup(groupName, picked.toList())
                        askGroup = false
                        if (gid != null) onAdded(gid)
                    }
                ) { Text(stringResource(R.string.create_label)) }
            },
            dismissButton = { TextButton(onClick = { askGroup = false }) { Text(stringResource(R.string.cancel_label)) } }
        )
    }
}
