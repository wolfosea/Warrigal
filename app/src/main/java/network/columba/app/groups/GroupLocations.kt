package network.columba.app.groups

import android.content.Context
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import network.columba.app.data.db.dao.ReceivedLocationDao
import network.columba.app.data.groups.GroupMemberEntity
import network.columba.app.data.groups.GroupsDatabase
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.navigation.MapBinding
import network.columba.app.repository.SettingsRepository
import network.columba.app.service.LocationSharingManager
import network.columba.app.ui.components.QuickShareLocationBottomSheet
import network.columba.app.ui.model.SharingDuration
import network.columba.app.util.LocationPermissionManager
import network.columba.app.viewmodel.MapViewModel
import javax.inject.Inject

data class GroupLocationsState(
    val name: String = "",
    /** Everyone in the group but this phone. */
    val others: List<GroupMemberEntity> = emptyList(),
    /** Address to the time their last shared position was taken. */
    val seen: Map<String, Long> = emptyMap(),
    /** Members this phone is currently sharing with. */
    val sharingWith: Set<String> = emptySet(),
    val sharingAllowed: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class GroupLocationsViewModel
    @Inject
    constructor(
        @ApplicationContext context: Context,
        private val service: GroupService,
        private val identities: IdentityRepository,
        private val locations: ReceivedLocationDao,
        private val sharing: LocationSharingManager,
        private val settings: SettingsRepository,
    ) : ViewModel() {
        private val dao = GroupsDatabase.get(context).dao()

        fun state(groupId: String): Flow<GroupLocationsState> =
            identities.activeIdentity.filterNotNull().flatMapLatest { identity ->
                val id = identity.identityHash
                combine(
                    dao.observeGroup(groupId, id),
                    dao.observeMembers(groupId, id),
                    locations.getLatestLocationsPerSender(),
                    sharing.activeSessions,
                    settings.locationSharingEnabledFlow,
                ) { group, members, latest, sessions, allowed ->
                    val others = members.filter { it.memberHash != identity.destinationHash }
                    val hashes = others.map { it.memberHash }.toSet()
                    GroupLocationsState(
                        name = group?.name.orEmpty(),
                        others = others,
                        seen =
                            latest.filter { it.senderHash.lowercase() in hashes }
                                .associate { it.senderHash.lowercase() to it.timestamp },
                        sharingWith = sessions.map { it.destinationHash }.filter { it in hashes }.toSet(),
                        sharingAllowed = allowed,
                    )
                }
            }

        fun share(members: List<GroupMemberEntity>, duration: SharingDuration) {
            viewModelScope.launch {
                service.prepareMembers(members.map { it.memberHash })
                sharing.startSharing(members.map { it.memberHash }, members.associate { it.memberHash to it.name }, duration)
            }
        }

        fun stop(memberHashes: Set<String>) = memberHashes.forEach { sharing.stopSharing(it) }
    }

/** A map of just this group, with one button to share with all of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("LongMethod")
fun GroupLocationsScreen(
    groupId: String,
    onBack: () -> Unit,
    onNavigateToConversation: (String) -> Unit,
    onNavigateToOfflineMaps: () -> Unit,
    onTestLink: (destinationHash: String) -> Unit,
) {
    val viewModel: GroupLocationsViewModel = hiltViewModel()
    // Its own map model, so filtering and camera moves leave the main map alone.
    val mapViewModel: MapViewModel = hiltViewModel()
    val flow = remember(groupId) { viewModel.state(groupId) }
    val state by flow.collectAsStateWithLifecycle(GroupLocationsState())
    val context = LocalContext.current
    var choosing by remember { mutableStateOf(false) }
    var sheetDismissed by remember { mutableStateOf(false) }
    var cardDismissed by remember { mutableStateOf(false) }
    val askPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            mapViewModel.onPermissionResult(granted.values.any { it })
            if (granted.values.any { it }) choosing = true
        }
    val everyone = state.others.map { it.memberHash }.toSet()

    Scaffold(topBar = { BackTopBar("${state.name} locations", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!state.sharingAllowed) {
                    Text("Location sharing is off in Settings.", style = MaterialTheme.typography.bodyMedium)
                } else if (!state.sharingWith.containsAll(everyone)) {
                    Button(
                        onClick = {
                            if (LocationPermissionManager.hasPermission(context)) {
                                choosing = true
                            } else {
                                askPermission.launch(LocationPermissionManager.getRequiredPermissions().toTypedArray())
                            }
                        },
                    ) { Text("Share my location") }
                }
                if (state.sharingWith.isNotEmpty()) {
                    OutlinedButton(onClick = { viewModel.stop(state.sharingWith) }) { Text("Stop sharing") }
                }
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.others, key = { it.memberHash }) { member ->
                    val at = state.seen[member.memberHash]
                    val seenText =
                        if (at == null) {
                            "not sharing"
                        } else {
                            DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                        }
                    AssistChip(
                        enabled = at != null,
                        onClick = { mapViewModel.focusOnContact(member.memberHash) },
                        label = { Text("${member.name.ifEmpty { member.memberHash.take(8) }} · $seenText") },
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                MapBinding(
                    mapViewModel = mapViewModel,
                    onNavigateToConversation = onNavigateToConversation,
                    onNavigateToOfflineMaps = onNavigateToOfflineMaps,
                    onTestLink = onTestLink,
                    onNavigateToRNodeWizardWithParams = { _, _, _, _ -> },
                    permissionSheetDismissed = sheetDismissed,
                    onPermissionSheetDismissed = { sheetDismissed = true },
                    permissionCardDismissed = cardDismissed,
                    onPermissionCardDismissed = { cardDismissed = true },
                    groupMembers = state.others.associate { it.memberHash to it.name },
                )
            }
        }
    }
    if (choosing) {
        QuickShareLocationBottomSheet(
            contactName = state.name,
            onDismiss = { choosing = false },
            onStartSharing = { duration ->
                viewModel.share(state.others, duration)
                choosing = false
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        )
    }
}
