@file:Suppress("TooManyFunctions")

package network.columba.app.rooms

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import network.columba.app.ui.components.ScrollableAlertDialog

private const val HEARD_REFRESH_MS = 5_000L
private const val PRIVACY =
    "Rooms are not private. Whoever runs the hub can read them, and people there can see your name and address."

@Composable
fun RoomsScreen(
    showTitle: Boolean = true,
    viewModel: RoomsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val manager = viewModel.manager
    val room = state.rooms.firstOrNull { it.name == state.openRoom }
    when {
        room != null -> RoomChat(room, state, manager)
        state.hub != null -> HubView(state, manager)
        else -> HubList(state, manager, showTitle)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HubList(
    state: RoomsState,
    manager: RoomsManager,
    showTitle: Boolean,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    val heard by manager.heard.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(manager, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                manager.refreshHeard()
                delay(HEARD_REFRESH_MS)
            }
        }
    }
    val saved = state.hubs.filter { HubDiscovery.matches(search, it.name, it.address) }
    val others =
        heard.filter { found ->
            state.hubs.none { it.address == found.address } && HubDiscovery.matches(search, found.name, found.address)
        }
    Scaffold(topBar = { if (showTitle) TopAppBar(title = { Text("Rooms") }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Public or family chat rooms on a hub (RRC). A hub needs a live connection to it, " +
                        "so this works over internet or Wi-Fi better than over LoRa.",
                )
            }
            item {
                val ownName by manager.displayName.collectAsStateWithLifecycle("")
                NicknameField(state.nickname.ifBlank { ownName.take(32) }, manager::setNickname)
            }
            if (state.hubs.size + heard.size > 1) item { SearchField(search, "Search hubs") { search = it } }
            items(saved, key = { it.address }) { hub ->
                Card(Modifier.fillMaxWidth().clickable { manager.connect(hub.address) }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(hub.name, style = MaterialTheme.typography.titleMedium)
                            Text(hub.address, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { removing = hub.address }) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove ${hub.name}")
                        }
                        Button(onClick = { manager.connect(hub.address) }) { Text("Connect") }
                    }
                }
            }
            item {
                OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text("Add a hub")
                }
            }
            item { Text("Hubs your phone has heard", style = MaterialTheme.typography.titleMedium) }
            if (others.isEmpty()) {
                item {
                    Text(
                        if (search.isBlank()) {
                            "None yet. A hub shows here after it announces itself, which some do rarely."
                        } else {
                            "No heard hub matches."
                        },
                    )
                }
            }
            items(others, key = { "heard-${it.address}" }) { found ->
                HeardCard(found) {
                    manager.addHub(found.address, found.name)
                    manager.connect(found.address)
                }
            }
            item { Text(PRIVACY, style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (adding) {
        AddHubDialog(onDismiss = { adding = false }) { address, name ->
            manager.addHub(address, name)
            adding = false
        }
    }
    removing?.let { address ->
        ScrollableAlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove this hub?") },
            text = { Text("Its address and saved room passwords are forgotten on this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    manager.removeHub(address)
                    removing = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SearchField(
    text: String,
    label: String,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun HeardCard(
    hub: HeardHub,
    onConnect: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(hub.name, style = MaterialTheme.typography.titleMedium)
                Text(hub.address, style = MaterialTheme.typography.bodySmall)
                Text(HubDiscovery.age(System.currentTimeMillis() - hub.lastHeard), style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onConnect) { Text("Connect") }
        }
    }
}

@Composable
private fun NicknameField(
    saved: String,
    onSave: (String) -> Unit,
) {
    var text by rememberSaveable(saved) { mutableStateOf(saved) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it.take(32) },
        label = { Text("Your name in rooms") },
        supportingText = { Text("Your app name is used unless you change it here.") },
        singleLine = true,
        trailingIcon = {
            if (text.trim() != saved) TextButton(onClick = { onSave(text) }) { Text("Save") }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun AddHubDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String) -> Unit,
) {
    var typed by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    val address = RoomsStore.address(typed)
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a hub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(typed, { typed = it }, label = { Text("Hub address") }, singleLine = true)
                Text("32 letters and numbers, from whoever runs the hub.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { address?.let { onAdd(it, name) } }, enabled = address != null) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HubView(
    state: RoomsState,
    manager: RoomsManager,
) {
    var joining by rememberSaveable { mutableStateOf<String?>(null) }
    var roomSearch by rememberSaveable { mutableStateOf("") }
    val online = state.status == RoomsStatus.ONLINE
    BackHandler { manager.disconnect() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.hubName ?: state.hub?.name.orEmpty()) },
                navigationIcon = {
                    IconButton(onClick = manager::disconnect) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = { TextButton(onClick = manager::disconnect) { Text("Disconnect") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    if (online) "Connected" else "Connecting… this can take a minute",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            state.problem?.let { problem -> item { Problem(problem, manager::clearProblem) } }
            if (state.rooms.isNotEmpty()) {
                item { Text("Your rooms", style = MaterialTheme.typography.titleMedium) }
                items(state.rooms, key = { "mine-${it.name}" }) { room ->
                    Card(Modifier.fillMaxWidth().clickable { manager.open(room.name) }) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("#${room.name}", style = MaterialTheme.typography.titleMedium)
                                val last = room.lines.lastOrNull { !it.system }
                                if (last != null) Text("${last.name}: ${last.text}", maxLines = 1)
                            }
                            if (room.unread > 0) Badge { Text(room.unread.toString()) }
                        }
                    }
                }
            }
            if (online) {
                item {
                    Button(onClick = { joining = "" }, modifier = Modifier.fillMaxWidth()) { Text("Join or make a room") }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("On this hub", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = manager::refreshList) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh room list")
                        }
                    }
                }
                val unjoined = state.listed.filter { listed -> state.rooms.none { it.name == listed.name } }
                if (unjoined.size > 1) item { SearchField(roomSearch, "Search rooms") { roomSearch = it } }
                val others = unjoined.filter { HubDiscovery.matches(roomSearch, it.name, it.topic.orEmpty()) }
                if (others.isEmpty()) item { Text(if (unjoined.isEmpty()) "No other listed rooms." else "No room matches.") }
                items(others, key = { "listed-${it.name}" }) { listed ->
                    Card(Modifier.fillMaxWidth().clickable { joining = listed.name }) {
                        Column(Modifier.padding(16.dp)) {
                            Text("#${listed.name}", style = MaterialTheme.typography.titleMedium)
                            listed.topic?.let { Text(it) }
                        }
                    }
                }
            }
            items(state.notices) { Text(it, style = MaterialTheme.typography.bodySmall) }
            item { Text(PRIVACY, style = MaterialTheme.typography.bodySmall) }
        }
    }
    joining?.let { preset ->
        JoinDialog(preset, onDismiss = { joining = null }) { room, key ->
            manager.join(room, key)
            joining = null
        }
    }
}

@Composable
private fun Problem(
    text: String,
    onDismiss: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("OK") }
        }
    }
}

@Composable
private fun JoinDialog(
    preset: String,
    onDismiss: () -> Unit,
    onJoin: (String, String) -> Unit,
) {
    var room by rememberSaveable { mutableStateOf(preset) }
    var key by rememberSaveable { mutableStateOf("") }
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join a room") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(room, { room = it.take(64) }, label = { Text("Room name") }, singleLine = true)
                OutlinedTextField(
                    key,
                    { key = it },
                    label = { Text("Password (if it has one)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onJoin(room, key) }, enabled = RrcSession.roomName(room).isNotEmpty()) { Text("Join") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoomChat(
    room: Room,
    state: RoomsState,
    manager: RoomsManager,
) {
    var draft by rememberSaveable(room.name) { mutableStateOf("") }
    val list = rememberLazyListState()
    val online = state.status == RoomsStatus.ONLINE && room.joined
    BackHandler { manager.open(null) }
    LaunchedEffect(room.name, room.lines.lastOrNull()?.id) {
        if (room.lines.isNotEmpty()) list.scrollToItem(room.lines.lastIndex)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("#${room.name}")
                        room.topic?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { manager.open(null) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = { TextButton(onClick = { manager.leave(room.name) }, enabled = online) { Text("Leave") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            state.problem?.let { Problem(it, manager::clearProblem) }
            LazyColumn(
                state = list,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(room.lines) { RoomLineRow(it) }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text(if (online) "Message" else "Reconnecting…") },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                )
                IconButton(
                    onClick = {
                        manager.say(room.name, draft)
                        if (draft.trim().toByteArray().size <= RrcSession.MAX_BODY_BYTES) draft = ""
                    },
                    enabled = online && draft.isNotBlank(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }
}

@Composable
private fun RoomLineRow(line: RoomLine) {
    if (line.system) {
        Text(line.text, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic)
        return
    }
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(line.time))
    Box(Modifier.fillMaxWidth(), contentAlignment = if (line.mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            color =
                if (line.mine) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (!line.mine) Text(line.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(line.text)
                val tick = if (!line.mine) "" else if (line.delivered) "  ✓" else "  …"
                Text(time + tick, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
