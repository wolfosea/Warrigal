package network.columba.app.profile

import androidx.compose.material3.MaterialTheme
import network.columba.app.ui.theme.onActionContainer
import network.columba.app.ui.theme.actionContainer
import network.columba.app.groups.NewGroupDialog
import network.columba.app.groups.GroupsViewModel
import network.columba.app.groups.ErrorDialog
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController

/** Screens that change how the phone talks to the network or holds its identity. */
private val MEMBER_BLOCKED =
    listOf(
        "identity",
        "identity_manager",
        "my_identity",
        "interface_management",
        "interface_stats",
        "discovered_interfaces",
        "tcp_client_wizard",
        "rnode_flasher",
        "pyxis_updater",
        "usb_device_action",
        "propagation_nodes",
        "ble_connection_status",
        "migration",
    )

fun blockedForMember(route: String): Boolean = route.substringBefore('?').substringBefore('/') in MEMBER_BLOCKED

/** Activity wide profile, so the guard and the screens agree. */
@Composable
fun rememberProfile(): ProfileViewModel = hiltViewModel(LocalContext.current as ComponentActivity)

/**
 * Asks how the phone will be used, and backs out of any screen a team member
 * may not use, however it was reached.
 */
@Composable
fun ProfileGate(navController: NavHostController, currentRoute: String?) {
    val viewModel = rememberProfile()
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(currentRoute, state.isMember) {
        if (state.isMember && currentRoute != null && blockedForMember(currentRoute)) {
            navController.popBackStack()
        }
    }
    if (state.loaded && state.profile == null && currentRoute == "chats") {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, usePlatformDefaultWidth = false),
        ) { ProfileChooser(viewModel) }
    }
}

/** The chats list with group chats marked, a new group button and the Team button. */
@Composable
fun ChatsWithGroups(
    onOpenGroup: (groupId: String, name: String) -> Unit,
    onTeam: () -> Unit,
    chats: @Composable (groupIds: Set<String>, onNewGroup: () -> Unit) -> Unit,
) {
    val state by rememberProfile().state.collectAsStateWithLifecycle()
    val groups: GroupsViewModel = hiltViewModel()
    val list by groups.groups.collectAsStateWithLifecycle()
    val contacts by groups.contacts.collectAsStateWithLifecycle()
    val error by groups.error.collectAsStateWithLifecycle()
    val currentRelay by groups.currentRelay.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    Box {
        chats(list.map { it.groupId }.toSet()) {
            groups.loadContacts()
            creating = true
        }
        if (state.loaded && !state.isMember) {
            SmallFloatingActionButton(
                containerColor = MaterialTheme.colorScheme.actionContainer,
                contentColor = MaterialTheme.colorScheme.onActionContainer,
                onClick = onTeam,
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
            ) { Text("Team", Modifier.padding(horizontal = 12.dp)) }
        }
    }
    if (creating) {
        NewGroupDialog(
            contacts = contacts,
            onDismiss = { creating = false },
            onCreate = { name, picked, relay ->
                creating = false
                groups.create(name, picked, relay) { onOpenGroup(it, name) }
            },
            currentRelay = currentRelay,
        )
    }
    error?.let { ErrorDialog(it) { groups.error.value = null } }
}
