@file:Suppress("TooManyFunctions")

package network.columba.app.groups

import network.columba.app.domain.util.attemptCatching
import network.columba.app.ui.components.IconPickerDialog
import network.columba.app.data.groups.GroupWire
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import network.columba.app.audio.VoiceMessagePlayer
import network.columba.app.audio.VoiceMessageRecorder
import network.columba.app.data.groups.GroupRelay
import network.columba.app.data.groups.GroupRules
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.repository.Message
import network.columba.app.rns.api.util.LxmfFields
import network.columba.app.rns.host.groups.GroupInbound
import network.columba.app.ui.components.ProfileIcon
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.model.loadFileAttachmentData
import network.columba.app.ui.model.loadFileAttachmentMetadata
import network.columba.app.ui.model.loadImageData
import network.columba.app.ui.model.parseAudioAttachment
import network.columba.app.ui.model.parseReactionsJson
import network.columba.app.util.ImageUtils
import network.columba.app.ui.model.ImageCompressionPreset
import android.text.format.DateUtils
import org.json.JSONObject

/** Pictures go to every member separately, so keep them small. */
private const val GROUP_IMAGE_BYTES = 128 * 1024L

/** A send held back until the sender agrees to put a large file on the radio. */
private class LoRaWarning(val size: Int, val sure: Int, val maybe: Int, val send: () -> Unit)
private val REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

private fun senderOf(message: Message, myHash: String): String =
    if (message.isFromMe) {
        myHash
    } else {
        message.fieldsJson?.let { attemptCatching { JSONObject(it).optString(GroupInbound.SENDER_KEY) }.getOrNull() }.orEmpty()
    }

@Composable
@Suppress("LongMethod", "CyclomaticComplexMethod")
fun GroupChatScreen(groupId: String, name: String, onBack: () -> Unit, onShowLocations: () -> Unit) {
    val viewModel: GroupsViewModel = hiltViewModel()
    val flow = remember(groupId) { viewModel.chat(groupId) }
    val state by flow.collectAsStateWithLifecycle(GroupChatState())
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val currentRelay by viewModel.currentRelay.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { VoiceMessagePlayer(context, scope) }
    var showInfo by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Message?>(null) }
    val listState = rememberLazyListState()
    val newest = state.messages.lastOrNull()?.id

    DisposableEffect(Unit) {
        onDispose {
            viewModel.closed()
            player.close()
        }
    }
    LaunchedEffect(newest) {
        viewModel.opened(groupId, newest)
        if (state.messages.isNotEmpty()) listState.scrollToItem(0)
    }

    Scaffold(
        topBar = {
            BackTopBar(state.group?.name ?: name, onBack) {
                state.groupIcon?.let {
                    ProfileIcon(
                        iconName = it.iconName,
                        foregroundColor = it.foregroundColor,
                        backgroundColor = it.backgroundColor,
                        size = 32.dp,
                        fallbackHash = groupId.encodeToByteArray(),
                    )
                }
                if (state.showLocations && state.group?.state == GroupRules.STATE_ACTIVE) {
                    IconButton(onClick = onShowLocations) {
                        BadgedBox(badge = { if (state.sharingCount > 0) Badge { Text("${state.sharingCount}") } }) {
                            Icon(Icons.Default.LocationOn, contentDescription = "Group locations")
                        }
                    }
                }
                IconButton(
                    onClick = {
                        viewModel.loadContacts()
                        showInfo = true
                    },
                ) { Icon(Icons.Default.Info, contentDescription = "Group members") }
            }
        },
        bottomBar = {
            Box(Modifier.navigationBarsPadding()) {
                when (state.group?.state) {
                    GroupRules.STATE_INVITED ->
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Button(onClick = { viewModel.accept(groupId) }) {
                                val relayed = state.group?.relayMode != GroupRelay.NONE
                                Text(if (relayed) "Join and use its message holder" else "Join group")
                            }
                            OutlinedButton(onClick = { viewModel.leave(groupId) }) { Text("Decline") }
                        }
                    GroupRules.STATE_ACTIVE ->
                        Column {
                            val group = state.group
                            if (group != null && group.relayMode != GroupRelay.NONE && !group.useRelay && !state.isAdmin) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "This group has an offline message holder your phone isn't using.",
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    TextButton(onClick = { viewModel.followRelay(groupId) }) { Text("Use it") }
                                }
                            }
                            Composer(
                                loraMembers = { viewModel.loraMembers(groupId) },
                                onSend = { text, attachment -> viewModel.send(groupId, text, attachment) },
                            )
                        }
                    null -> Unit
                    else -> Text("You are no longer in this group.", Modifier.padding(16.dp))
                }
            }
        },
    ) { padding ->
        // Anchored at the bottom, so a picture that loads late or the keyboard opening
        // cannot push the newest messages out of sight.
        LazyColumn(state = listState, reverseLayout = true, modifier = Modifier.fillMaxSize().padding(padding)) {
            items(state.messages.asReversed(), key = { it.id }) { message ->
                MessageBubble(message, state, player) { selected = message }
            }
        }
    }

    selected?.let { message ->
        MessageActions(
            message = message,
            state = state,
            onReact = { viewModel.react(groupId, message.id, it) },
            onResend = { viewModel.resend(message.id) },
            onDismiss = { selected = null },
        )
    }
    val hops by viewModel.hops.collectAsStateWithLifecycle()
    if (showInfo) {
        LaunchedEffect(state.members) { viewModel.loadHops(state.members.map { it.memberHash }) }
        GroupInfoDialog(
            state = state,
            contacts = contacts,
            hops = hops,
            onAdd = { viewModel.addMember(groupId, it) },
            onRemove = { viewModel.removeMember(groupId, it) },
            onCustomise = { newName, icon -> viewModel.customise(groupId, newName, icon) },
            onRelay = { viewModel.setRelay(groupId, it) },
            currentRelay = currentRelay,
            onLeave = {
                showInfo = false
                viewModel.leave(groupId)
            },
            onDismiss = { showInfo = false },
        )
    }
    error?.let { ErrorDialog(it) { viewModel.error.value = null } }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
@Suppress("LongMethod")
private fun MessageBubble(
    message: Message,
    state: GroupChatState,
    player: VoiceMessagePlayer,
    onLongPress: () -> Unit,
) {
    val sender = senderOf(message, state.myHash)
    val mine = message.isFromMe
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        if (!mine) {
            val icon = state.icons[sender]
            ProfileIcon(
                iconName = icon?.iconName,
                foregroundColor = icon?.foregroundColor,
                backgroundColor = icon?.backgroundColor,
                size = 32.dp,
                fallbackHash = sender.encodeToByteArray(),
                modifier = Modifier.padding(end = 8.dp),
            )
        }
        Surface(
            shape = MaterialTheme.shapes.large,
            color =
                if (mine) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            modifier = Modifier.widthIn(max = 300.dp).combinedClickable(onClick = onLongPress, onLongClick = onLongPress),
        ) {
            Column(Modifier.padding(10.dp)) {
                if (!mine) Text(state.nameOf(sender), style = MaterialTheme.typography.labelMedium)
                Attachments(message, player)
                if (message.content.isNotBlank()) Text(message.content)
                val reactions = parseReactionsJson(message.reactionsJson)
                if (reactions.isNotEmpty()) {
                    Text(reactions.joinToString("  ") { "${it.emoji} ${it.senderHashes.size}" })
                }
                val sent = state.deliveries[message.id].orEmpty()
                if (mine && sent.isNotEmpty()) {
                    val delivered = sent.count { it.status == GroupRules.DELIVERED }
                    val failed = sent.count { it.status == GroupRules.FAILED }
                    val suffix = if (failed > 0) " · $failed failed" else ""
                    Text(
                        "✓ $delivered of ${sent.size}$suffix",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun Attachments(message: Message, player: VoiceMessagePlayer) {
    val fields = message.fieldsJson ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picture by produceState<ImageBitmap?>(null, message.id) {
        value =
            withContext(Dispatchers.IO) {
                loadImageData(fields)?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            }
    }
    picture?.let { Image(it, contentDescription = "Picture", modifier = Modifier.heightIn(max = 240.dp)) }

    val audio = remember(message.id) { parseAudioAttachment(fields) }
    audio?.let { TextButton(onClick = { player.toggle(message.id, it) }) { Text("▶ Voice message") } }

    val file = remember(message.id) { loadFileAttachmentMetadata(fields, 0) }
    val save =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri != null) {
                scope.launch(Dispatchers.IO) {
                    loadFileAttachmentData(fields, 0)?.let { bytes ->
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    }
                }
            }
        }
    file?.let { info ->
        Text(
            "📎 ${info.filename} (tap to save)",
            modifier = Modifier.clickable { save.launch(info.filename) }.padding(vertical = 4.dp),
        )
    }
}

private fun displayName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "file"

@Composable
@Suppress("LongMethod")
private fun Composer(
    loraMembers: suspend () -> Pair<Int, Int>,
    onSend: (String, GroupAttachment?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val recorder = remember { VoiceMessageRecorder(context, scope) }
    DisposableEffect(Unit) { onDispose { recorder.close() } }
    var warning by remember { mutableStateOf<LoRaWarning?>(null) }

    /** Sends at once, unless a large file would go over LoRa. */
    fun sendAttachment(message: String, attachment: GroupAttachment) {
        scope.launch {
            val (sure, maybe) =
                if (attachment.data.size > GroupAirtime.LARGE_OVER_LORA) loraMembers() else 0 to 0
            if (sure + maybe == 0) {
                onSend(message, attachment)
            } else {
                warning = LoRaWarning(attachment.data.size, sure, maybe) { onSend(message, attachment) }
            }
        }
    }

    fun startRecording() {
        attemptCatching { recorder.start() }
            .onSuccess { recording = true }
            .onFailure { problem = "Could not start recording" }
    }

    fun finishRecording() {
        recording = false
        val result = attemptCatching { recorder.stop() }.getOrNull() ?: return
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { result.file.readBytes() }
            sendAttachment("", GroupAttachment(GroupAttachment.AUDIO, LxmfFields.AM_OPUS_OGG.toString(), bytes))
        }
    }

    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startRecording() else problem = "Microphone permission is needed for voice messages"
        }
    val pickPicture =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                scope.launch {
                    // Smaller again when anyone would get it over the radio.
                    val (sure, maybe) = loraMembers()
                    val image =
                        withContext(Dispatchers.IO) {
                            if (sure + maybe > 0) {
                                ImageUtils.compressImageWithPreset(context, uri, ImageCompressionPreset.LOW)?.compressedImage
                            } else {
                                ImageUtils.compressImage(context, uri, GROUP_IMAGE_BYTES.toInt())
                            }
                        }
                    if (image == null) {
                        problem = "Could not read that picture"
                    } else {
                        sendAttachment(text, GroupAttachment(GroupAttachment.IMAGE, image.format, image.data))
                        text = ""
                    }
                }
            }
        }
    val pickFile =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                scope.launch {
                    val picked =
                        withContext(Dispatchers.IO) {
                            val limit = GroupService.MAX_ATTACHMENT_BYTES
                            val bytes =
                                context.contentResolver.openInputStream(uri)?.use { input ->
                                    val buffer = ByteArray(limit + 1)
                                    var total = 0
                                    while (total < buffer.size) {
                                        val read = input.read(buffer, total, buffer.size - total)
                                        if (read < 0) break
                                        total += read
                                    }
                                    buffer.copyOf(total)
                                }
                            bytes?.takeIf { it.size <= limit }?.let { displayName(context, uri) to it }
                        }
                    if (picked == null) {
                        problem = "Files up to 1 MB only"
                    } else {
                        sendAttachment(text, GroupAttachment(GroupAttachment.FILE, picked.first, picked.second))
                        text = ""
                    }
                }
            }
        }

    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { pickPicture.launch("image/*") }) { Icon(Icons.Default.Photo, "Send a picture") }
        IconButton(onClick = { pickFile.launch("*/*") }) { Icon(Icons.Default.AttachFile, "Send a file") }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(if (recording) "Recording…" else "Message") },
            modifier = Modifier.weight(1f),
            maxLines = 4,
        )
        if (text.isBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            IconButton(
                onClick = {
                    val allowed =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                    when {
                        recording -> finishRecording()
                        allowed -> startRecording()
                        else -> permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
            ) { Icon(if (recording) Icons.Default.Stop else Icons.Default.Mic, "Record a voice message") }
        } else {
            IconButton(
                enabled = text.isNotBlank(),
                onClick = {
                    onSend(text.trim(), null)
                    text = ""
                },
            ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    }
    problem?.let { ErrorDialog(it) { problem = null } }
    warning?.let { held ->
        ScrollableAlertDialog(
            onDismissRequest = { warning = null },
            title = { Text("Large file over LoRa") },
            text = {
                val who =
                    if (held.sure > 0) {
                        "${held.sure + held.maybe} people may get it over LoRa"
                    } else {
                        "It may cross LoRa to ${held.maybe} people"
                    }
                Text(
                    "This is ${held.size / 1024} KB. $who, each with their own copy. " +
                        "It can take many minutes and block other messages on the radio.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        warning = null
                        held.send()
                    },
                ) { Text("Send anyway") }
            },
            dismissButton = { TextButton(onClick = { warning = null }) { Text("Don't send") } },
        )
    }
}

@Composable
private fun MessageActions(
    message: Message,
    state: GroupChatState,
    onReact: (String) -> Unit,
    onResend: () -> Unit,
    onDismiss: () -> Unit,
) {
    val deliveries = state.deliveries[message.id].orEmpty()
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            if (message.isFromMe && deliveries.any { it.status != GroupRules.DELIVERED }) {
                TextButton(
                    onClick = {
                        onResend()
                        onDismiss()
                    },
                ) { Text("Send again to those missing it") }
            }
        },
        text = {
            Column {
                Row {
                    REACTIONS.forEach { emoji ->
                        Text(
                            emoji,
                            style = MaterialTheme.typography.headlineSmall,
                            modifier =
                                Modifier.clickable {
                                    onReact(emoji)
                                    onDismiss()
                                }.padding(6.dp),
                        )
                    }
                }
                if (message.isFromMe) {
                    deliveries.forEach { Text("${state.nameOf(it.memberHash)}: ${statusLabel(it.status)}") }
                }
            }
        },
    )
}

private fun statusLabel(status: String): String =
    when (status) {
        GroupRules.DELIVERED -> "delivered"
        GroupRules.PROPAGATED -> "waiting to be collected"
        GroupRules.FAILED -> "not reached"
        else -> "sending"
    }

@Composable
@Suppress("LongParameterList")
private fun GroupInfoDialog(
    state: GroupChatState,
    contacts: List<EnrichedContact>,
    hops: Map<String, Int?>,
    onAdd: (EnrichedContact) -> Unit,
    onRemove: (String) -> Unit,
    onCustomise: (String, GroupWire.Icon?) -> Unit,
    onRelay: (GroupWire.Relay) -> Unit,
    currentRelay: String,
    onLeave: () -> Unit,
    onDismiss: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    val active = state.group?.state == GroupRules.STATE_ACTIVE
    val present = state.members.map { it.memberHash }.toSet()
    var renaming by remember { mutableStateOf(false) }
    var pickingIcon by remember { mutableStateOf(false) }
    var changingRelay by remember { mutableStateOf(false) }
    if (changingRelay) {
        GroupRelayDialog(
            initialMode = state.group?.relayMode.orEmpty(),
            initialServer = state.group?.relayServer.orEmpty().ifEmpty { currentRelay },
            confirmLabel = "Save",
            onDismiss = { changingRelay = false },
            onConfirm = {
                changingRelay = false
                onRelay(it)
            },
        )
    }
    val groupName = state.group?.name.orEmpty()
    val groupIcon = state.groupIcon?.let { GroupWire.Icon(it.iconName, it.foregroundColor, it.backgroundColor) }
    if (renaming) {
        RenameGroupDialog(
            current = groupName,
            onDismiss = { renaming = false },
            onSave = {
                renaming = false
                onCustomise(it, groupIcon)
            },
        )
    }
    if (pickingIcon) {
        IconPickerDialog(
            currentIconName = groupIcon?.name,
            currentForegroundColor = groupIcon?.foreground,
            currentBackgroundColor = groupIcon?.background,
            onConfirm = { icon, foreground, background ->
                pickingIcon = false
                val picked =
                    if (icon != null && foreground != null && background != null) {
                        GroupWire.Icon(icon, foreground, background)
                    } else {
                        null
                    }
                onCustomise(groupName, picked)
            },
            onDismiss = { pickingIcon = false },
        )
    }
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = { if (active) TextButton(onClick = onLeave) { Text("Leave group") } },
        title = { Text(if (adding) "Add a person" else "Members") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (adding) {
                    items(contacts.filter { it.destinationHash !in present }, key = { it.destinationHash }) { contact ->
                        Text(
                            contact.displayName,
                            modifier =
                                Modifier.fillMaxWidth().clickable {
                                    onAdd(contact)
                                    adding = false
                                }.padding(12.dp),
                        )
                    }
                } else {
                    items(state.members, key = { it.memberHash }) { member ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val tags =
                                listOfNotNull(
                                    "admin".takeIf { member.memberHash == state.group?.adminHash },
                                    "you".takeIf { member.memberHash == state.myHash },
                                    "invited".takeIf { !member.joined },
                                )
                            val suffix = if (tags.isEmpty()) "" else " (${tags.joinToString()})"
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                Text(member.name + suffix)
                                if (member.memberHash != state.myHash) {
                                    Text(
                                        memberLink(state.lastDelivered[member.memberHash], member.memberHash, hops),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (state.isAdmin && active && member.memberHash != state.myHash) {
                                TextButton(onClick = { onRemove(member.memberHash) }) { Text("Remove") }
                            }
                        }
                    }
                    item {
                        Text(
                            "Offline messages: " + relayTitle(state.group?.relayMode.orEmpty()),
                            Modifier.padding(vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (state.isAdmin && active) {
                        item { TextButton(onClick = { changingRelay = true }) { Text("Change offline holder") } }
                        item { TextButton(onClick = { adding = true }) { Text("Add a person") } }
                        item { TextButton(onClick = { renaming = true }) { Text("Rename group") } }
                        item { TextButton(onClick = { pickingIcon = true }) { Text("Change icon") } }
                    }
                }
            }
        },
    )
}

/** "Last delivery 5 minutes ago · 2 hops". */
private fun memberLink(deliveredAt: Long?, memberHash: String, hops: Map<String, Int?>): String {
    val delivered =
        deliveredAt?.let {
            "Last delivery " + DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        } ?: "No delivery recorded"
    val distance = if (memberHash in hops) GroupAirtime.hopText(hops[memberHash]) else "checking hops"
    return "$delivered · $distance"
}

@Composable
private fun RenameGroupDialog(
    current: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf(current) }
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename group") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(GroupWire.MAX_NAME_LENGTH) },
                label = { Text("Group name") },
                singleLine = true,
            )
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
