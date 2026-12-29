package com.soultechnologies.soulchat.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.soultechnologies.soulchat.Hub
import com.soultechnologies.soulchat.R
import com.soultechnologies.soulchat.core.Bip39

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    var step by remember { mutableStateOf(0) }
    var words by remember { mutableStateOf(listOf<String>()) }
    var name by remember { mutableStateOf("") }
    var restoreText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmPick by remember { mutableStateOf(0) }
    var confirmChoice by remember { mutableStateOf("") }

    // if the words are not in memory (app closed mid-onboarding), start over instead of showing an empty step
    androidx.compose.runtime.LaunchedEffect(step) {
        if (step in 1..3 && words.isEmpty()) step = 0
    }

    // A Surface, not a plain Box: only Surface sets the content colour, and without it every
    // plain Text fell back to black on the dark background.
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxSize()
    ) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        when (step) {
            0 -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("SoulChat", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.tagline),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(40.dp))
                Button(
                    onClick = { words = Hub.createAccount(""); step = 1 },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.create_account)) }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { step = 10 }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.restore_account))
                }
            }

            1 -> Column(Modifier.fillMaxSize()) {
                Text(stringResource(R.string.recovery_title), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.recovery_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(words.chunked(3)) { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            row.forEachIndexed { i, w ->
                                val idx = words.indexOf(w) + 1
                                Card(
                                    Modifier.weight(1f).padding(2.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Text(
                                        "$idx. $w",
                                        Modifier.padding(10.dp),
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }
                    }
                }
                Button(
                    onClick = { step = 2; confirmPick = (0..11).random() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.continue_label)) }
            }

            2 -> {
                val target = words.getOrNull(confirmPick) ?: ""
                val options = remember(confirmPick) {
                    val others = Bip39.wordList().filter { it != target }.shuffled().take(3)
                    (others + target).shuffled()
                }
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    Text(stringResource(R.string.recovery_confirm_title), style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.recovery_confirm_note, confirmPick + 1),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(Modifier.height(20.dp))
                    options.forEach { w ->
                        OutlinedButton(
                            onClick = { confirmChoice = w },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Text(w, fontWeight = if (confirmChoice == w) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = {
                            if (confirmChoice == target) { step = 3 } else {
                                error = "wrong"
                                confirmPick = (0..11).random()
                                confirmChoice = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.continue_label)) }
                    if (error != null) Text(
                        stringResource(R.string.words_wrong),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }

            3 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.your_name), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = {
                        val me = Hub.identity
                        if (me != null) {
                            Hub.prefs.name = name.ifBlank { "أنا" }
                            Hub.bump()
                            onDone()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.done_label)) }
            }

            10 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.restore_account), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = restoreText,
                    onValueChange = { restoreText = it },
                    label = { Text(stringResource(R.string.recovery_title)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        val list = restoreText.trim().split(Regex("\\s+")).map { it.lowercase() }.filter { it.isNotEmpty() }
                        if (Hub.restoreAccount(list, name)) onDone() else error = "bad"
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.continue_label)) }
                if (error == "bad") Text(
                    stringResource(R.string.words_wrong),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}
}
