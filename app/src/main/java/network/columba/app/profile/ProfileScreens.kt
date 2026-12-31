@file:Suppress("TooManyFunctions")

package network.columba.app.profile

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.data.groups.TeamConfig
import network.columba.app.groups.BackTopBar
import network.columba.app.groups.ErrorDialog
import network.columba.app.ui.components.ScrollableAlertDialog

private const val ADMIN_CAN_CHANGE =
    "Your admin will be able to see and change your connections (servers, radio, Bluetooth and Wi-Fi) " +
        "and network settings such as the message relay, announce timing, battery use, notifications and " +
        "whether location sharing is switched on. They see the addresses of the servers you use. " +
        "They cannot read your messages, start sharing your location, see your passphrases or take your identity."

/** Asked once, on top of everything, until a choice is made. */
@Composable
fun ProfileChooser(viewModel: ProfileViewModel) {
    var joining by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text("How will this phone be used?", style = MaterialTheme.typography.headlineSmall)
            Choice("Individual", "You control every setting.") { viewModel.choose(TeamManager.INDIVIDUAL) }
            Choice("Team member", "Simple view. An admin looks after the technical settings.") { joining = true }
            Choice("Team admin", "Everything, plus sending settings to team members.") { viewModel.choose(TeamManager.ADMIN) }
        }
    }
    if (joining) JoinTeamDialog(viewModel) { joining = false }
}

@Composable
private fun Choice(title: String, detail: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail)
        }
    }
}

@Composable
private fun JoinTeamDialog(viewModel: ProfileViewModel, onDismiss: () -> Unit) {
    var address by remember { mutableStateOf("") }
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadContacts() }
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join a team") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ADMIN_CAN_CHANGE, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Admin's address") },
                    singleLine = true,
                )
                LazyColumn(Modifier.heightIn(max = 160.dp)) {
                    items(contacts, key = { it.destinationHash }) { contact ->
                        Text(
                            contact.displayName,
                            Modifier.fillMaxWidth().clickable { address = contact.destinationHash }.padding(8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = address.trim().length == 32,
                onClick = {
                    onDismiss()
                    viewModel.enrol(address)
                },
            ) { Text("Join") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The only settings screen a team member sees. */
@Composable
fun TeamMemberSettingsScreen(onTheme: () -> Unit, onConnectRadio: () -> Unit) {
    val viewModel: ProfileViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var leaving by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Button(onClick = onTheme, modifier = Modifier.fillMaxWidth()) { Text("Colours and theme") }
        OutlinedButton(onClick = onConnectRadio, modifier = Modifier.fillMaxWidth()) { Text("Connect my radio") }
        Text("It takes your team's radio settings by itself.", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("This phone is managed by your team admin.")
        state.profile?.adminHash?.let { admin ->
            Text("Admin: $admin", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { viewModel.enrol(admin) }) { Text("Send join request again") }
        }
        TextButton(onClick = { leaving = true }) { Text("Leave team") }
    }
    if (leaving) {
        var pin by remember { mutableStateOf("") }
        val needsPin = state.profile?.exitPinHash != null
        ScrollableAlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Leave the team?") },
            text = {
                if (needsPin) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it },
                        label = { Text("Team PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    )
                } else {
                    Text("You will get all settings back.")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        leaving = false
                        viewModel.leaveTeam(pin)
                    },
                ) { Text("Leave") }
            },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancel") } },
        )
    }
    message?.let { ErrorDialog(it) { viewModel.message.value = null } }
}

/** Change how this phone is used, and for admins look after the team. */
@Composable
fun TeamScreen(onBack: () -> Unit) {
    val viewModel: ProfileViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val team by viewModel.team.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var joining by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf<String?>(null) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val admin = state.profile?.mode == TeamManager.ADMIN

    Scaffold(topBar = { BackTopBar("Team", onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (admin) "This phone is a team admin." else "This phone is on its own (individual).")
            if (admin) {
                TextButton(onClick = { viewModel.choose(TeamManager.INDIVIDUAL) }) { Text("Stop being admin") }
                if (team.isEmpty()) {
                    Text("No members yet. On their phone, pick Team member and choose you as the admin.")
                }
                team.forEach { member ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(member.name)
                            Text(member.memberHash, style = MaterialTheme.typography.labelSmall)
                            val status =
                                when {
                                    !member.confirmed -> "Asking to join. Check the address matches their phone."
                                    member.appliedSequence == 0L -> "No settings applied yet"
                                    else -> "Settings applied"
                                }
                            Text(status, style = MaterialTheme.typography.bodySmall)
                        }
                        if (!member.confirmed) {
                            TextButton(onClick = { viewModel.confirm(member) }) { Text("Accept") }
                        } else {
                            TextButton(onClick = { managing = member.memberHash }) { Text("Manage") }
                        }
                        TextButton(onClick = { viewModel.remove(member.memberHash) }) { Text("Remove") }
                    }
                }
                HorizontalDivider()
                Text(
                    "Accepting someone sends them your radio and server settings, including any private " +
                        "network name and passphrase. Tap Manage to see or change one person's interfaces.",
                )
                Button(onClick = viewModel::sendMine, enabled = team.any { it.confirmed }) {
                    Text("Send my settings to everyone")
                }
                TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide advanced" else "Advanced") }
                if (advanced) {
                    PushForm(enabled = team.any { it.confirmed }, onSend = viewModel::push) { viewModel.message.value = it }
                }
            } else {
                Button(onClick = { viewModel.choose(TeamManager.ADMIN) }) { Text("Become a team admin") }
                OutlinedButton(onClick = { joining = true }) { Text("Join a team as a member") }
            }
        }
    }
    if (joining) JoinTeamDialog(viewModel) { joining = false }
    team.firstOrNull { it.memberHash == managing }?.let { member ->
        MemberControl(
            member = member,
            onBack = { managing = null },
            onAsk = { viewModel.ask(member) },
            onSend = { ops, changes -> viewModel.control(member, ops, changes) },
            onProblem = { viewModel.message.value = it },
        )
    }
    message?.let { ErrorDialog(it) { viewModel.message.value = null } }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Blank boxes are left as they are on the member's phone. */
@Composable
@Suppress("LongMethod")
private fun PushForm(enabled: Boolean, onSend: (TeamConfig) -> Unit, onProblem: (String) -> Unit) {
    var relay by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var frequency by remember { mutableStateOf("") }
    var bandwidth by remember { mutableStateOf("") }
    var spreading by remember { mutableStateOf("") }
    var coding by remember { mutableStateOf("") }
    var power by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var block by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(false) }

    Text("Settings to send to everyone", style = MaterialTheme.typography.titleMedium)
    Text("Leave a box empty to leave that setting alone.", style = MaterialTheme.typography.bodySmall)
    Field("Message relay address", relay) { relay = it }
    Field("Server address", host) { host = it }
    Field("Server port", port) { port = it }
    Text("Radio: fill all five or none.", style = MaterialTheme.typography.bodySmall)
    Field("Frequency (Hz)", frequency) { frequency = it }
    Field("Bandwidth (Hz)", bandwidth) { bandwidth = it }
    Field("Spreading factor", spreading) { spreading = it }
    Field("Coding rate", coding) { coding = it }
    Field("TX power (dBm)", power) { power = it }
    Field("Announce every (hours, 1 to 12)", hours) { hours = it }
    Field("PIN needed to leave the team (empty for none)", pin) { pin = it }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = block, onCheckedChange = { block = it })
        Text("Block messages from strangers", Modifier.padding(start = 12.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = share, onCheckedChange = { share = it })
        Text("Allow location sharing", Modifier.padding(start = 12.dp))
    }
    Button(
        enabled = enabled,
        onClick = {
            val radioText = listOf(frequency, bandwidth, spreading, coding, power).map { it.trim() }
            val numbers = radioText.mapNotNull { it.toLongOrNull() }
            val radio =
                if (numbers.size == radioText.size) {
                    TeamConfig.Radio(
                        numbers[0],
                        numbers[1].toInt(),
                        numbers[2].toInt(),
                        numbers[3].toInt(),
                        numbers[4].toInt(),
                    )
                } else {
                    null
                }
            val server = port.trim().toIntOrNull()?.let { TeamConfig.Server(host.trim(), it) }?.takeIf { host.isNotBlank() }
            val halfRadio = radio == null && radioText.any { it.isNotEmpty() }
            val halfServer = server == null && (host.isNotBlank() || port.isNotBlank())
            val badHours = hours.isNotBlank() && hours.trim().toIntOrNull() == null
            if (halfRadio || halfServer || badHours) {
                onProblem("Check the radio, server and hours boxes")
            } else {
                onSend(
                    TeamConfig(
                        sequence = System.currentTimeMillis(),
                        relay = relay.trim().lowercase().ifEmpty { null },
                        blockUnknown = block.takeIf { it },
                        locationSharing = share.takeIf { it },
                        announceHours = hours.trim().toIntOrNull(),
                        server = server,
                        radio = radio,
                        exitPinHash = pin.trim().takeIf { it.isNotEmpty() }?.let { TeamConfig.pinHash(it) },
                    ),
                )
            }
        },
    ) { Text("Send to accepted members") }
}
