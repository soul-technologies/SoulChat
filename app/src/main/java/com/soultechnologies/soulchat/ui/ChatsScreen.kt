package com.soultechnologies.soulchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.soultechnologies.soulchat.Hub
import com.soultechnologies.soulchat.R
import com.soultechnologies.soulchat.data.Contact
import com.soultechnologies.soulchat.net.RelayClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsScreen(rev: Long, onOpen: (String) -> Unit, onAdd: () -> Unit, onSettings: () -> Unit) {
    // every row here is decrypted on read, so the list is built off the drawing thread
    val contacts by produceState(initialValue = emptyList<Contact>(), rev) {
        value = withContext(Dispatchers.IO) {
            val people = Hub.contacts()
            val groupRows = Hub.groups().map { g ->
                val last = Hub.messages(g.id).lastOrNull()
                Contact(
                    g.id, g.name, g.at,
                    lastText = last?.body ?: "",
                    lastTs = last?.ts ?: g.at,
                    lastKind = last?.kind ?: "text"
                )
            }
            (groupRows + people).sortedWith(
                compareByDescending<Contact> { Hub.pinned(it.id) }.thenByDescending { it.lastTs }
            )
        }
    }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }
    val archivedCount = remember(rev) { contacts.count { Hub.archived(it.id) } }
    val visible = contacts.filter { showArchived || !Hub.archived(it.id) }
    // search decrypts every stored body: wait for him to stop typing, then do it off the drawing thread
    val found by produceState(initialValue = emptyList<Triple<String, String, Long>>(), query, rev) {
        if (query.isBlank()) { value = emptyList(); return@produceState }
        delay(250)
        value = withContext(Dispatchers.IO) { Hub.search(query) }
    }
    val online by Hub.online.collectAsState()
    val conn by Hub.conn.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.chats_title), fontWeight = FontWeight.Bold)
                        Text(
                            when (conn) {
                                RelayClient.State.ONLINE -> stringResource(R.string.online)
                                RelayClient.State.CONNECTING -> stringResource(R.string.connecting)
                                else -> stringResource(R.string.offline)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { searching = !searching; query = "" }) {
                        Icon(Icons.Default.Search, contentDescription = null)
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = null) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.add_contact)) }
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (searching) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            if (query.isNotBlank()) {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(found, key = { it.first + it.third }) { hit ->
                        Column(
                            Modifier.fillMaxWidth().clickable { onOpen(hit.first) }
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Text(Hub.contactName(hit.first), fontWeight = FontWeight.SemiBold)
                            Text(
                                hit.second,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2
                            )
                        }
                    }
                    if (found.isEmpty()) {
                        item { Text(stringResource(R.string.search_none), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                return@Column
            }
            if (archivedCount > 0) {
                TextButton(onClick = { showArchived = !showArchived }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (showArchived) stringResource(R.string.hide_archived)
                        else stringResource(R.string.show_archived, archivedCount)
                    )
                }
            }
            if (visible.isEmpty()) {
                Text(
                    stringResource(R.string.no_chats),
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(32.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(visible, key = { it.id }) { c ->
                        ContactRow(c, online.contains(c.id), rev) { onOpen(c.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactRow(c: Contact, isOnline: Boolean, rev: Long, onClick: () -> Unit) {
    val avatar = remember(c.id, rev) { Hub.contactAvatar(c.id) }
    val avatarBmp = remember(avatar) {
        runCatching {
            val bytes = android.util.Base64.decode(avatar, android.util.Base64.DEFAULT)
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            if (avatarBmp != null) {
                androidx.compose.foundation.Image(
                    bitmap = avatarBmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.size(48.dp).clip(CircleShape)
                )
            } else {
                Text(
                    c.name.take(1).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                if (isOnline) {
                    Spacer(Modifier.size(6.dp))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF35D07F)))
                }
            }
            Text(
                when {
                    c.lastText.isNotEmpty() -> c.lastText
                    c.lastKind == "image" -> stringResource(R.string.photo)
                    c.lastKind == "voice" -> stringResource(R.string.voice_note)
                    else -> ""
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (c.lastTs > 0) {
            Text(
                android.text.format.DateFormat.format("HH:mm", c.lastTs).toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
