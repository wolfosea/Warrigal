package network.columba.app.groups

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import network.columba.app.data.groups.GroupsDatabase

/** A chat address is either a group or a person; show the matching screen. */
@Composable
fun GroupOrDirect(
    destinationHash: String,
    name: String,
    onBack: () -> Unit,
    onShowLocations: () -> Unit,
    direct: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val isGroup by produceState<Boolean?>(null, destinationHash) {
        value = GroupsDatabase.get(context).dao().isGroup(destinationHash)
    }
    when (isGroup) {
        true -> GroupChatScreen(destinationHash, name, onBack, onShowLocations)
        false -> direct()
        null -> Unit
    }
}
