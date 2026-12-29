@file:Suppress("TooManyFunctions")

package network.columba.app.groups

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.data.groups.GroupRules
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.model.EnrichedContact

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
fun GroupsScreen(onBack: () -> Unit, onOpen: (groupId: String, name: String) -> Unit) {
    val viewModel: GroupsViewModel = hiltViewModel()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.loadContacts() }

    Scaffold(
        topBar = { BackTopBar("Groups", onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    viewModel.loadContacts()
                    creating = true
                },
                icon = { Icon(Icons.Default.Add, contentDescription = "New group") },
                text = { Text("New group") },
            )
        },
    ) { padding ->
        if (groups.isEmpty()) {
            Text(
                "No groups yet. Add your family to Contacts first, then tap New group.",
                modifier = Modifier.padding(padding).padding(24.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(groups, key = { it.groupId }) { group ->
                    ListItem(
                        headlineContent = { Text(group.name) },
                        supportingContent = { Text(stateLabel(group.state)) },
                        modifier = Modifier.clickable { onOpen(group.groupId, group.name) },
                    )
                }
            }
        }
    }

    if (creating) {
        NewGroupDialog(
            contacts = contacts,
            onDismiss = { creating = false },
            onCreate = { name, picked ->
                creating = false
                viewModel.create(name, picked) { onOpen(it, name) }
            },
        )
    }
    error?.let { ErrorDialog(it) { viewModel.error.value = null } }
}

private fun stateLabel(state: String): String =
    when (state) {
        GroupRules.STATE_INVITED -> "Invitation waiting for you"
        GroupRules.STATE_LEFT -> "You left"
        GroupRules.STATE_REMOVED -> "You were removed"
        else -> "Member"
    }

@Composable
fun ErrorDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        text = { Text(message) },
    )
}

@Composable
private fun NewGroupDialog(
    contacts: List<EnrichedContact>,
    onDismiss: () -> Unit,
    onCreate: (String, List<EnrichedContact>) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    AlertDialog(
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
                if (contacts.isEmpty()) Text("You have no contacts yet.")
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
                onClick = { onCreate(name, contacts.filter { it.destinationHash in picked }) },
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
