package network.columba.app.groups

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.data.db.dao.PeerIconDao
import network.columba.app.data.db.dao.ReceivedLocationDao
import network.columba.app.data.db.entity.PeerIconEntity
import network.columba.app.domain.util.attemptCatching
import network.columba.app.repository.SettingsRepository
import network.columba.app.data.groups.GroupDeliveryEntity
import network.columba.app.data.groups.GroupEntity
import network.columba.app.data.groups.GroupMemberEntity
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.groups.GroupsDatabase
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.data.repository.Message
import network.columba.app.service.ActiveConversationManager
import javax.inject.Inject

data class GroupChatState(
    val group: GroupEntity? = null,
    val members: List<GroupMemberEntity> = emptyList(),
    /** When each member last confirmed receiving something from this phone. */
    val lastDelivered: Map<String, Long> = emptyMap(),
    val messages: List<Message> = emptyList(),
    val deliveries: Map<String, List<GroupDeliveryEntity>> = emptyMap(),
    val icons: Map<String, PeerIconEntity> = emptyMap(),
    val myHash: String = "",
    /** Location sharing is switched on here, or someone in the group is sharing. */
    val showLocations: Boolean = false,
    val groupIcon: PeerIconEntity? = null,
    val sharingCount: Int = 0,
) {
    val isAdmin: Boolean get() = group != null && group.adminHash == myHash

    fun nameOf(hash: String): String = members.firstOrNull { it.memberHash == hash }?.name?.ifEmpty { null } ?: hash.take(8)
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class GroupsViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val service: GroupService,
        private val conversations: ConversationRepository,
        private val identities: IdentityRepository,
        private val peerIcons: PeerIconDao,
        private val active: ActiveConversationManager,
        private val locations: ReceivedLocationDao,
        private val settings: SettingsRepository,
    ) : ViewModel() {
        private val dao = GroupsDatabase.get(context).dao()

        val error = MutableStateFlow<String?>(null)

        val groups: StateFlow<List<GroupEntity>> =
            combine(dao.observeGroups(), identities.activeIdentity) { all, identity ->
                all.filter { it.identityHash == identity?.identityHash }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), emptyList())

        val contacts = MutableStateFlow<List<EnrichedContact>>(emptyList())

        fun loadContacts() {
            viewModelScope.launch {
                contacts.value = service.contactList()
                currentRelay.value = service.currentRelay().orEmpty()
            }
        }

        /** The relay this phone uses now, offered as the server relay. */
        val currentRelay = MutableStateFlow("")

        fun setRelay(groupId: String, relay: GroupWire.Relay) = attempt { service.setRelay(groupId, relay) }

        fun followRelay(groupId: String) = attempt { service.followRelay(groupId) }

        fun chat(groupId: String): Flow<GroupChatState> =
            identities.activeIdentity.filterNotNull().flatMapLatest { identity ->
                val id = identity.identityHash
                combine(
                    dao.observeGroup(groupId, id),
                    dao.observeMembers(groupId, id),
                    conversations.getMessages(groupId),
                    dao.observeDeliveries(id),
                ) { group, members, messages, deliveries ->
                    GroupChatState(
                        group = group,
                        members = members,
                        messages = messages.takeLast(MAX_SHOWN),
                        deliveries = deliveries.groupBy { it.messageId },
                        icons = members.mapNotNull { peerIcons.getIcon(it.memberHash) }.associateBy { it.destinationHash },
                        myHash = identity.destinationHash,
                    )
                }.combine(
                    combine(locations.getLatestLocationsPerSender(), settings.locationSharingEnabledFlow) { seen, on ->
                        seen.map { it.senderHash.lowercase() }.toSet() to on
                    },
                ) { state, (seen, on) ->
                    val sharing = state.members.count { it.memberHash != state.myHash && it.memberHash in seen }
                    state.copy(showLocations = on || sharing > 0, sharingCount = sharing)
                }.combine(peerIcons.observeIcon(groupId)) { state, icon -> state.copy(groupIcon = icon) }
                    .combine(dao.observeMemberDeliveries(groupId, id)) { state, times ->
                        state.copy(lastDelivered = times.associate { it.memberHash to it.deliveredAt })
                    }
            }

        val hops = MutableStateFlow<Map<String, Int?>>(emptyMap())

        fun loadHops(members: List<String>) {
            viewModelScope.launch { hops.value = service.hopsTo(members) }
        }

        suspend fun loraMembers(groupId: String): Pair<Int, Int> =
            attemptCatching { service.loraMembers(groupId) }.getOrDefault(0 to 0)

        /** Silences notifications for the group on screen and clears its unread count. */
        fun opened(groupId: String, newest: String?) {
            active.setActive(groupId)
            viewModelScope.launch {
                Log.d(TAG, "Group on screen, newest ${newest?.take(8)}")
                conversations.markConversationAsRead(groupId)
            }
        }

        fun closed() = active.setActive(null)

        private fun attempt(block: suspend () -> Unit) {
            viewModelScope.launch {
                attemptCatching { block() }.onFailure {
                    Log.w(TAG, "Group action failed", it)
                    error.value = it.message ?: "That did not work"
                }
            }
        }

        fun create(
            name: String,
            members: List<EnrichedContact>,
            relay: GroupWire.Relay,
            onCreated: (String) -> Unit,
        ) = attempt { onCreated(service.create(name, members.map { it.destinationHash to it.displayName }, relay)) }

        fun send(groupId: String, text: String, attachment: GroupAttachment?) =
            attempt { service.send(groupId, text, attachment) }

        fun react(groupId: String, messageId: String, emoji: String) = attempt { service.react(groupId, messageId, emoji) }

        fun accept(groupId: String) = attempt { service.accept(groupId) }

        fun leave(groupId: String) = attempt { service.leave(groupId) }

        fun addMember(groupId: String, contact: EnrichedContact) =
            attempt { service.addMember(groupId, contact.destinationHash, contact.displayName) }

        fun customise(groupId: String, name: String, icon: GroupWire.Icon?) =
            attempt { service.customise(groupId, name, icon) }

        fun removeMember(groupId: String, hash: String) = attempt { service.removeMember(groupId, hash) }

        fun resend(messageId: String) = attempt { service.resend(messageId) }

        private companion object {
            const val TAG = "GroupsViewModel"
            const val STOP_TIMEOUT = 5_000L
            const val MAX_SHOWN = 200
        }
    }
