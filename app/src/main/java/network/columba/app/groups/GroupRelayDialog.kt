package network.columba.app.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import network.columba.app.data.groups.GroupRelay
import network.columba.app.data.groups.GroupWire

private const val HASH_LENGTH = 32

fun relayTitle(mode: String): String =
    when (mode) {
        GroupRelay.SERVER -> "Server holds messages"
        GroupRelay.PHONE -> "Admin's phone holds messages"
        GroupRelay.HYBRID -> "Server, then admin's phone"
        else -> "No offline message holder"
    }

private fun explanation(mode: String): String =
    when (mode) {
        GroupRelay.SERVER -> "Holds messages while phones are off. No use once you can't reach the server."
        GroupRelay.PHONE ->
            "Your phone holds messages, for camping. Others must reach it now and then. " +
                "Uses more battery, so leave the app running."
        GroupRelay.HYBRID -> "The server while it can be reached, otherwise your phone."
        else -> "Works off grid in range. Someone out of reach gets a message only when your phone hears them again."
    }

/** The admin's choice of where messages wait for people who are out of reach. */
@Composable
fun GroupRelayDialog(
    initialMode: String,
    initialServer: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (GroupWire.Relay) -> Unit,
) {
    var mode by remember { mutableStateOf(initialMode) }
    var typed by remember { mutableStateOf<String?>(null) }
    val server = typed ?: initialServer
    val address = server.trim().lowercase()
    val ready = !GroupRelay.usesServer(mode) || GroupWire.isHex(address, HASH_LENGTH)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Offline message holder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Holds messages for people who can't be reached, until they can collect them. " +
                        "It doesn't save airtime.",
                    style = MaterialTheme.typography.bodySmall,
                )
                GroupRelay.MODES.forEach { option ->
                    Row(Modifier.fillMaxWidth().selectable(selected = mode == option, onClick = { mode = option })) {
                        RadioButton(selected = mode == option, onClick = null, modifier = Modifier.padding(end = 8.dp))
                        Column {
                            Text(relayTitle(option).replace("Admin's phone", "This phone").replace("admin's", "this"))
                            Text(explanation(option), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (GroupRelay.usesServer(mode)) {
                    OutlinedTextField(
                        value = server,
                        onValueChange = { typed = it.take(HASH_LENGTH + 2) },
                        label = { Text("Server address (propagation node)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ready, onClick = { onConfirm(GroupWire.Relay(mode, address)) }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
