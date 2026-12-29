package com.soultechnologies.soulchat.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.soultechnologies.soulchat.Hub
import com.soultechnologies.soulchat.R
import com.soultechnologies.soulchat.data.Message
import com.soultechnologies.soulchat.util.Player
import com.soultechnologies.soulchat.util.Thumbs
import com.soultechnologies.soulchat.util.VoiceRecorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(peer: String, rev: Long, onBack: () -> Unit) {
    val ctx = LocalContext.current
    // the store decrypts every body it reads, so it is read off the drawing thread
    val messages by produceState(initialValue = emptyList<Message>(), peer, rev) {
        value = withContext(Dispatchers.IO) { Hub.messages(peer) }
    }
    val typing by Hub.typingPeers.collectAsState()
    val online by Hub.online.collectAsState()
    var text by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<Message?>(null) }
    var recording by remember { mutableStateOf(false) }
    var shotMenu by remember { mutableStateOf(false) }
    var blocked by remember(peer) { mutableStateOf(Hub.prefs.screenshotBlocked(peer)) }
    var goneHours by remember(peer) { mutableStateOf(Hub.disappearingHours(peer)) }
    var askGone by remember { mutableStateOf(false) }
    var askMute by remember { mutableStateOf(false) }
    var groupPick by remember { mutableStateOf(0) }   // 1 = add, 2 = remove
    var forwardMid by remember { mutableStateOf<String?>(null) }
    var forwardTo by remember { mutableStateOf(setOf<String>()) }
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var askBulkDelete by remember { mutableStateOf(false) }
    var askPoll by remember { mutableStateOf(false) }
    var askWhen by remember { mutableStateOf(false) }
    var askContact by remember { mutableStateOf(false) }
    var askLoc by remember { mutableStateOf(false) }
    var sharing by remember(peer) { mutableStateOf(Hub.sharingLocationWith() == peer) }
    val locPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) askLoc = true
    }
    var pollQ by remember { mutableStateOf("") }
    var pollOpts by remember { mutableStateOf(listOf("", "")) }
    var muted by remember(peer) { mutableStateOf(Hub.isMuted(peer)) }
    var pinned by remember(peer) { mutableStateOf(Hub.pinned(peer)) }
    var archived by remember(peer) { mutableStateOf(Hub.archived(peer)) }
    LaunchedEffect(peer) {
        while (true) {
            Hub.sweepExpired()
            kotlinx.coroutines.delay(15_000)
        }
    }
    val activity = ctx as? android.app.Activity
    DisposableEffect(peer, blocked) {
        com.soultechnologies.soulchat.util.ScreenGuard.apply(activity, blocked)
        onDispose { com.soultechnologies.soulchat.util.ScreenGuard.apply(activity, Hub.prefs.screenshotAll) }
    }
    var recStart by remember { mutableStateOf(0L) }
    val recorder = remember { VoiceRecorder(ctx) }

    LaunchedEffect(messages.size, peer) {
        val unread = messages.filter { it.dir == Message.IN && it.state < Message.READ }.map { it.mid }
        if (unread.isNotEmpty()) Hub.sendReceipts(peer, unread, true)
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) Hub.sendPhoto(peer, uri)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            recording = recorder.start()
            recStart = System.currentTimeMillis()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = null) }
                },
                title = {
                    Column {
                        if (selecting) Text(stringResource(R.string.selected_count, picked.size), fontWeight = FontWeight.SemiBold) else
                        Text(Hub.contactName(peer), fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                typing.contains(peer) -> stringResource(R.string.typing)
                                online.contains(peer) -> stringResource(R.string.online)
                                else -> stringResource(R.string.offline)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (selecting) {
                        IconButton(onClick = {
                            forwardMid = "__multi__"
                            forwardTo = emptySet()
                        }) { Icon(Icons.Default.Share, contentDescription = null) }
                        IconButton(onClick = { askBulkDelete = true }) { Icon(Icons.Default.Delete, contentDescription = null) }
                        IconButton(onClick = { selecting = false; picked = emptySet() }) { Icon(Icons.Default.Close, contentDescription = null) }
                    }
                    if (!selecting) IconButton(onClick = { shotMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = null)
                    }
                    DropdownMenu(expanded = shotMenu, onDismissRequest = { shotMenu = false }) {
                        Text(
                            stringResource(R.string.screenshots_this_chat),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                        DropdownMenuItem(text = { Text(stringResource(R.string.shots_follow)) }, onClick = {
                            shotMenu = false
                            Hub.prefs.setScreenshotOverride(peer, null)
                            blocked = Hub.prefs.screenshotBlocked(peer)
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.shots_block)) }, onClick = {
                            shotMenu = false
                            Hub.prefs.setScreenshotOverride(peer, true)
                            blocked = Hub.prefs.screenshotBlocked(peer)
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.shots_allow)) }, onClick = {
                            shotMenu = false
                            Hub.prefs.setScreenshotOverride(peer, false)
                            blocked = Hub.prefs.screenshotBlocked(peer)
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.gone_title)) }, onClick = {
                            shotMenu = false
                            askGone = true
                        })
                        DropdownMenuItem(text = { Text(stringResource(if (muted) R.string.unmute else R.string.mute)) }, onClick = {
                            shotMenu = false
                            if (muted) {
                                Hub.setMute(peer, 0)
                                muted = false
                            } else askMute = true
                        })
                        DropdownMenuItem(text = { Text(stringResource(if (pinned) R.string.unpin else R.string.pin)) }, onClick = {
                            shotMenu = false
                            pinned = !pinned
                            Hub.setPinned(peer, pinned)
                        })
                        DropdownMenuItem(text = { Text(stringResource(if (archived) R.string.unarchive else R.string.archive)) }, onClick = {
                            shotMenu = false
                            archived = !archived
                            Hub.setArchived(peer, archived)
                        })
                        if (com.soultechnologies.soulchat.net.Groups.isGroup(peer)) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.group_invite)) }, onClick = {
                                shotMenu = false
                                Hub.groupInviteLink(peer)?.let { link ->
                                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(android.content.Intent.EXTRA_TEXT, link)
                                    }
                                    ctx.startActivity(android.content.Intent.createChooser(send, null))
                                }
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.group_add)) }, onClick = {
                                shotMenu = false
                                groupPick = 1
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.group_remove)) }, onClick = {
                                shotMenu = false
                                groupPick = 2
                            })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            Column {
                if (replyTo != null) {
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.reply), style = MaterialTheme.typography.labelSmall)
                            Text(replyTo!!.body.ifEmpty { stringResource(R.string.photo) }, maxLines = 1)
                        }
                        IconButton(onClick = { replyTo = null }) { Icon(Icons.Default.Close, contentDescription = null) }
                    }
                }
                if (recording) {
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.recording), Modifier.weight(1f))
                        TextButton(onClick = {
                            val res = recorder.stop()
                            recording = false
                            if (res != null) Hub.sendVoice(peer, res.first, res.second)
                        }) { Text(stringResource(R.string.send)) }
                        TextButton(onClick = { recorder.cancel(); recording = false }) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { pickPhoto.launch("image/*") }) {
                        Text("🖼", style = MaterialTheme.typography.titleLarge)
                    }
                    IconButton(onClick = { askPoll = true; pollQ = ""; pollOpts = listOf("", "") }) {
                        Text("📊", style = MaterialTheme.typography.titleLarge)
                    }
                    IconButton(onClick = { if (text.isNotBlank()) askWhen = true }) {
                        Text("🕒", style = MaterialTheme.typography.titleLarge)
                    }
                    IconButton(onClick = { askContact = true }) {
                        Text("👤", style = MaterialTheme.typography.titleLarge)
                    }
                    IconButton(onClick = {
                        if (sharing) {
                            Hub.stopLiveLocation()
                            sharing = false
                        } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                            askLoc = true
                        } else locPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    }) {
                        Text(if (sharing) "🛑" else "📍", style = MaterialTheme.typography.titleLarge)
                    }
                    IconButton(onClick = {
                        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                            == PackageManager.PERMISSION_GRANTED
                        ) {
                            recording = recorder.start()
                            recStart = System.currentTimeMillis()
                        } else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }) { Text("🎤", style = MaterialTheme.typography.titleLarge) }

                    OutlinedTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            if (it.isNotEmpty()) Hub.sendTyping(peer)
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(stringResource(R.string.message_hint)) },
                        maxLines = 4,
                        shape = RoundedCornerShape(24.dp)
                    )
                    IconButton(
                        onClick = {
                            if (text.isNotBlank()) {
                                Hub.sendText(peer, text, replyTo?.mid)
                                text = ""
                                replyTo = null
                            }
                        }
                    ) { Icon(Icons.Default.Send, contentDescription = stringResource(R.string.send)) }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(messages.reversed(), key = { it.mid }) { m ->
                Bubble(
                    m = m,
                    peer = peer,
                    selecting = selecting,
                    picked = picked.contains(m.mid),
                    onToggle = { picked = if (picked.contains(it.mid)) picked - it.mid else picked + it.mid },
                    onSelect = { selecting = true; picked = setOf(it.mid) },
                    onReply = { replyTo = it },
                    onForward = { forwardMid = it.mid; forwardTo = emptySet() },
                    onDeleteForAll = { Hub.deleteForBoth(peer, listOf(it.mid)) },
                    onDeleteLocal = { Hub.deleteLocal(it.mid) }
                )
            }
        }
    }

    val fwd = forwardMid
    if (fwd != null) {
        val targets = Hub.contacts() + Hub.groups().map { g -> com.soultechnologies.soulchat.data.Contact(g.id, g.name, g.at) }
        AlertDialog(
            onDismissRequest = { forwardMid = null },
            title = { Text(stringResource(R.string.forward)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (targets.isEmpty()) Text(stringResource(R.string.group_nobody))
                    targets.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            androidx.compose.material3.Checkbox(
                                checked = forwardTo.contains(c.id),
                                onCheckedChange = { on -> forwardTo = if (on) forwardTo + c.id else forwardTo - c.id }
                            )
                            Text(c.name)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = forwardTo.isNotEmpty(),
                    onClick = {
                        if (fwd == "__multi__") Hub.forwardMany(picked.toList(), forwardTo.toList())
                        else Hub.forward(fwd, forwardTo.toList())
                        forwardMid = null
                        selecting = false
                        picked = emptySet()
                    }
                ) { Text(stringResource(R.string.send)) }
            },
            dismissButton = { TextButton(onClick = { forwardMid = null }) { Text(stringResource(R.string.cancel_label)) } }
        )
    }

    if (askLoc) {
        AlertDialog(
            onDismissRequest = { askLoc = false },
            title = { Text(stringResource(R.string.live_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.live_note))
                    listOf(15 to R.string.live_15m, 60 to R.string.hours_1, 480 to R.string.live_8h).forEach { (mins, label) ->
                        TextButton(onClick = {
                            Hub.startLiveLocation(peer, mins)
                            sharing = true
                            askLoc = false
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { askLoc = false }) { Text(stringResource(R.string.cancel_label)) } }
        )
    }

    if (askContact) {
        val people = Hub.contacts().filter { it.id != peer }
        AlertDialog(
            onDismissRequest = { askContact = false },
            title = { Text(stringResource(R.string.share_contact)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (people.isEmpty()) Text(stringResource(R.string.group_nobody))
                    people.forEach { c ->
                        TextButton(onClick = {
                            Hub.sendContactCard(peer, c.id)
                            askContact = false
                        }, modifier = Modifier.fillMaxWidth()) { Text(c.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { askContact = false }) { Text(stringResource(R.string.cancel_label)) } }
        )
    }

    if (askWhen) {
        val hour = 3_600_000L
        val now = System.currentTimeMillis()
        AlertDialog(
            onDismissRequest = { askWhen = false },
            title = { Text(stringResource(R.string.schedule_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.schedule_note))
                    listOf(
                        1 * hour to R.string.schedule_1h,
                        3 * hour to R.string.schedule_3h,
                        24 * hour to R.string.schedule_1d,
                        7 * 24 * hour to R.string.schedule_1w
                    ).forEach { (delay, label) ->
                        TextButton(onClick = {
                            Hub.scheduleText(peer, text, now + delay)
                            text = ""
                            askWhen = false
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { askWhen = false }) { Text(stringResource(R.string.cancel_label)) } }
        )
    }

    if (askPoll) {
        AlertDialog(
            onDismissRequest = { askPoll = false },
            title = { Text(stringResource(R.string.poll_new)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = pollQ,
                        onValueChange = { pollQ = it },
                        label = { Text(stringResource(R.string.poll_question)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    pollOpts.forEachIndexed { i, o ->
                        OutlinedTextField(
                            value = o,
                            onValueChange = { v -> pollOpts = pollOpts.toMutableList().also { it[i] = v } },
                            label = { Text(stringResource(R.string.poll_option, i + 1)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (pollOpts.size < 6) {
                        TextButton(onClick = { pollOpts = pollOpts + "" }) { Text(stringResource(R.string.poll_add_option)) }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = pollQ.isNotBlank() && pollOpts.count { it.isNotBlank() } >= 2,
                    onClick = {
                        Hub.sendPoll(peer, pollQ, pollOpts)
                        askPoll = false
                    }
                ) { Text(stringResource(R.string.send)) }
            },
            dismissButton = { TextButton(onClick = { askPoll = false }) { Text(stringResource(R.string.cancel_label)) } }
        )
    }

    if (askBulkDelete) {
        AlertDialog(
            onDismissRequest = { askBulkDelete = false },
            title = { Text(stringResource(R.string.delete_local)) },
            text = { Text(stringResource(R.string.bulk_delete_confirm, picked.size)) },
            confirmButton = {
                TextButton(onClick = {
                    Hub.deleteLocalMany(picked.toList())
                    askBulkDelete = false
                    selecting = false
                    picked = emptySet()
                }) { Text(stringResource(R.string.delete_local)) }
            },
            dismissButton = { TextButton(onClick = { askBulkDelete = false }) { Text(stringResource(R.string.cancel_label)) } }
        )
    }

    if (groupPick != 0) {
        val g = Hub.group(peer)
        val me = Hub.myId()
        val choices = if (groupPick == 1)
            Hub.contacts().filter { c -> g?.members?.contains(c.id) != true }
        else
            (g?.members ?: emptyList()).filter { it != me }.map { id -> com.soultechnologies.soulchat.data.Contact(id, Hub.contactName(id), 0) }
        AlertDialog(
            onDismissRequest = { groupPick = 0 },
            title = { Text(stringResource(if (groupPick == 1) R.string.group_add else R.string.group_remove)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (choices.isEmpty()) Text(stringResource(R.string.group_nobody))
                    choices.forEach { c ->
                        TextButton(onClick = {
                            if (groupPick == 1) Hub.addGroupMember(peer, c.id) else Hub.removeGroupMember(peer, c.id)
                            groupPick = 0
                        }, modifier = Modifier.fillMaxWidth()) { Text(c.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { groupPick = 0 }) { Text(stringResource(R.string.cancel_label)) } }
        )
    }

    if (askMute) {
        MuteDialog(
            onPick = { until ->
                Hub.setMute(peer, until)
                muted = Hub.isMuted(peer)
                askMute = false
            },
            onDismiss = { askMute = false }
        )
    }

    if (askGone) {
        DisappearingDialog(
            hours = goneHours,
            onPick = { h ->
                goneHours = h
                Hub.setDisappearingHours(peer, h)
                askGone = false
            },
            onDismiss = { askGone = false }
        )
    }
}

@Composable
private fun MuteDialog(onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val hour = 3_600_000L
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mute_title)) },
        text = {
            Column {
                Text(stringResource(R.string.mute_note))
                Spacer(Modifier.height(8.dp))
                listOf(
                    0L to R.string.mute_off,
                    System.currentTimeMillis() + hour to R.string.hours_1,
                    System.currentTimeMillis() + 2 * hour to R.string.mute_2h,
                    System.currentTimeMillis() + 8 * hour to R.string.mute_8h,
                    System.currentTimeMillis() + 10 * 24 * hour to R.string.mute_10d,
                    -1L to R.string.mute_forever
                ).forEach { (until, label) ->
                    TextButton(onClick = { onPick(until) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(label))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } }
    )
}

@Composable
private fun DisappearingDialog(hours: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gone_title)) },
        text = {
            Column {
                Text(stringResource(R.string.gone_note))
                Spacer(Modifier.height(8.dp))
                listOf(0 to R.string.gone_off, 1 to R.string.hours_1, 24 to R.string.hours_24, 168 to R.string.days_7, 720 to R.string.days_30).forEach { (h, label) ->
                    TextButton(onClick = { onPick(h) }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(label),
                            color = if (hours == h) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_label)) } }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: Message, peer: String, selecting: Boolean, picked: Boolean, onToggle: (Message) -> Unit, onSelect: (Message) -> Unit, onReply: (Message) -> Unit, onForward: (Message) -> Unit, onDeleteForAll: (Message) -> Unit, onDeleteLocal: (Message) -> Unit) {
    val mine = m.dir == Message.OUT
    var menu by remember { mutableStateOf(false) }
    val ctx = LocalContext.current

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Box {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.widthIn(max = 300.dp)
                    .combinedClickable(
                        onClick = { if (selecting) onToggle(m) },
                        onLongClick = { if (selecting) onToggle(m) else menu = true }
                    )
            ) {
                Column(Modifier.padding(10.dp)) {
                    if (selecting) {
                        Text(if (picked) "✓" else "○", style = MaterialTheme.typography.labelSmall)
                    }
                    if (!mine && m.sender != null) {
                        Text(
                            Hub.contactName(m.sender),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (m.deleted) {
                        Text(
                            stringResource(R.string.deleted_message),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else when (m.kind) {
                        "image" -> {
                            val shot by produceState<android.graphics.Bitmap?>(null, m.mid) {
                                value = withContext(Dispatchers.IO) { Thumbs.bitmap(m.mid, Hub.readMedia(m)) }
                            }
                            val bmp = shot
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).size(220.dp)
                                )
                            } else Text(stringResource(R.string.photo))
                        }
                        "loc" -> {
                            val o = remember(m.body) { runCatching { org.json.JSONObject(m.body) }.getOrNull() }
                            if (o != null && o.optBoolean("stop", false)) {
                                Text(stringResource(R.string.live_stopped), style = MaterialTheme.typography.bodyMedium)
                            } else if (o != null) {
                                val lat = o.optDouble("lat")
                                val lon = o.optDouble("lon")
                                val until = o.optLong("until")
                                val left = ((until - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
                                Text(stringResource(R.string.live_sharing, left), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = {
                                    val uri = android.net.Uri.parse("geo:$lat,$lon?q=$lat,$lon")
                                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                                }) { Text(stringResource(R.string.live_open)) }
                            }
                        }
                        "contact" -> {
                            val card = remember(m.body) { runCatching { org.json.JSONObject(m.body) }.getOrNull() }
                            Column {
                                Text(stringResource(R.string.contact_card), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(card?.optString("n") ?: "", style = MaterialTheme.typography.bodyLarge)
                                if (!mine) {
                                    TextButton(onClick = { card?.let { Hub.addFromCard(it.toString()) } }) {
                                        Text(stringResource(R.string.add_label))
                                    }
                                }
                            }
                        }
                        "poll" -> {
                            val body = remember(m.body) { runCatching { org.json.JSONObject(m.body) }.getOrNull() }
                            if (body != null) {
                                val opts = body.optJSONArray("o") ?: org.json.JSONArray()
                                val votes = body.optJSONObject("v") ?: org.json.JSONObject()
                                Text(body.optString("q"), style = MaterialTheme.typography.bodyLarge)
                                for (i in 0 until opts.length()) {
                                    val label = opts.getString(i)
                                    val voters = votes.optJSONArray(i.toString())
                                    val n = voters?.length() ?: 0
                                    val mineVote = voters != null && (0 until n).any { voters.getString(it) == Hub.myId() }
                                    TextButton(onClick = { Hub.vote(m.mid, i) }, modifier = Modifier.fillMaxWidth()) {
                                        Text("$label  ($n)" + if (mineVote) " ✓" else "")
                                    }
                                }
                            }
                        }
                        "voice" -> Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                Hub.readMedia(m)?.let { Player.play(it, ctx) }
                            }) { Text("▶") }
                            Text("${m.media?.dur ?: 0}″")
                        }
                        else -> Text(m.body, style = MaterialTheme.typography.bodyLarge)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Text(
                            android.text.format.DateFormat.format("HH:mm", m.ts).toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (mine) {
                            Spacer(Modifier.size(4.dp))
                            Text(
                                when (m.state) {
                                    Message.PENDING -> "⏳"
                                    Message.SENT -> "✓"
                                    Message.DELIVERED -> "✓✓"
                                    else -> "✓✓"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (m.state == Message.READ) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    val react = Hub.reaction(m.mid)
                    if (react != null && react.first.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Text(
                                react.first + if (react.second) "" else " \u00b7",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                Row(Modifier.padding(horizontal = 8.dp)) {
                    listOf("\u2764\ufe0f", "\ud83d\udc4d", "\ud83d\ude02", "\ud83d\ude2e", "\ud83d\ude22", "\ud83d\ude4f").forEach { e ->
                        TextButton(onClick = { menu = false; Hub.sendReaction(peer, m.mid, e) }) {
                            Text(e, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.reply)) }, onClick = { menu = false; onReply(m) })
                if (m.kind == "text" && !m.deleted) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.copy)) }, onClick = {
                        menu = false
                        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("soulchat", m.body))
                    })
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.select)) }, onClick = {
                    menu = false
                    onSelect(m)
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.forward)) }, onClick = {
                    menu = false
                    onForward(m)
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete_for_all)) }, onClick = {
                    menu = false; onDeleteForAll(m)
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete_local)) }, onClick = {
                    menu = false; onDeleteLocal(m)
                })
            }
        }
    }
}
