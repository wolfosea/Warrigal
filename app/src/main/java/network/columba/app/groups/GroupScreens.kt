@file:Suppress("TooManyFunctions")

package network.columba.app.groups

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import network.columba.app.data.groups.GroupRelay
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.model.EnrichedContact
import network.columba.app.ui.components.ScrollableAlertDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        },
        actions = { actions() },
    )
}

@Composable
fun ErrorDialog(message: String, onDismiss: () -> Unit) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        text = { Text(message) },
    )
}

@Composable
fun NewGroupDialog(
    contacts: List<EnrichedContact>,
    onDismiss: () -> Unit,
    onCreate: (String, List<EnrichedContact>, GroupWire.Relay) -> Unit,
    currentRelay: String = "",
) {
    var name by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var choosingRelay by remember { mutableStateOf(false) }
    if (choosingRelay) {
        GroupRelayDialog(
            initialMode = GroupRelay.NONE,
            initialServer = currentRelay,
            confirmLabel = "Create",
            onDismiss = { choosingRelay = false },
            onConfirm = { relay -> onCreate(name, contacts.filter { it.destinationHash in picked }, relay) },
        )
        return
    }
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New group") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(GroupWire.MAX_NAME_LENGTH) },
                    label = { Text("Group name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (contacts.isEmpty()) Text("Add people to Contacts first. A group does not need an offline message holder.")
                if (picked.size >= GroupWire.AIRTIME_WARNING_MEMBERS) {
                    Text(
                        "Large groups are slow on LoRa: every person gets their own copy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(contacts, key = { it.destinationHash }) { contact ->
                        val checked = contact.destinationHash in picked
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier =
                                Modifier.fillMaxWidth().clickable {
                                    picked = if (checked) picked - contact.destinationHash else picked + contact.destinationHash
                                },
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                            Text(contact.displayName)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && picked.isNotEmpty() && picked.size < GroupWire.MAX_MEMBERS,
                onClick = { choosingRelay = true },
            ) { Text("Next") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
