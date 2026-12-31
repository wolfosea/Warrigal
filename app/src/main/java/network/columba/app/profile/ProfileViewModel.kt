package network.columba.app.profile

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.data.groups.ProfileEntity
import network.columba.app.data.groups.TeamConfig
import network.columba.app.data.groups.TeamControl
import network.columba.app.data.groups.TeamMemberEntity
import network.columba.app.data.model.EnrichedContact
import network.columba.app.domain.util.attemptCatching
import network.columba.app.groups.GroupService
import javax.inject.Inject

/** [loaded] separates "not read yet" from "not chosen yet". */
data class ProfileState(val loaded: Boolean = false, val profile: ProfileEntity? = null) {
    val isMember: Boolean get() = profile?.mode == TeamManager.MEMBER
}

@HiltViewModel
class ProfileViewModel
    @Inject
    constructor(
        private val manager: TeamManager,
        private val groups: GroupService,
    ) : ViewModel() {
        val state: StateFlow<ProfileState> =
            manager.profile.map { ProfileState(true, it) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), ProfileState())
        val team: StateFlow<List<TeamMemberEntity>> =
            manager.team.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), emptyList())
        val contacts = MutableStateFlow<List<EnrichedContact>>(emptyList())
        val message = MutableStateFlow<String?>(null)

        init {
            manager.start()
            groups.start()
        }

        fun loadContacts() = attempt { contacts.value = groups.contactList() }

        private fun attempt(block: suspend () -> Unit) {
            viewModelScope.launch {
                attemptCatching { block() }.onFailure {
                    Log.w("ProfileViewModel", "Profile action failed", it)
                    message.value = it.message ?: "That did not work"
                }
            }
        }

        fun choose(mode: String) = attempt { manager.setMode(mode) }

        fun enrol(adminHash: String) =
            attempt {
                manager.enrol(adminHash.trim().lowercase())
                message.value = "Request sent. Ask your admin to accept it."
            }

        fun leaveTeam(pin: String) = attempt { if (!manager.leaveTeam(pin)) message.value = "Wrong PIN" }

        fun confirm(member: TeamMemberEntity) = attempt { manager.confirm(member) }

        fun remove(memberHash: String) = attempt { manager.remove(memberHash) }

        fun ask(member: TeamMemberEntity) =
            attempt {
                manager.ask(member)
                message.value = "Asked. Their phone answers when it can be reached."
            }

        fun control(member: TeamMemberEntity, ops: List<TeamControl.Op>, changes: Map<String, String>) =
            attempt {
                manager.control(member, ops, changes)
                message.value = "Changes sent. This page updates when their phone answers."
            }

        fun sendMine() =
            attempt {
                val mine = manager.mySettings()
                message.value =
                    if (mine == null) {
                        "This phone has no radio or server to copy yet. Set one up first."
                    } else {
                        manager.push(mine, team.value)
                        "Sent. Members' phones change when they can be reached."
                    }
            }

        fun push(config: TeamConfig) =
            attempt {
                manager.push(config, team.value)
                message.value = "Settings sent"
            }

        private companion object {
            const val STOP_TIMEOUT = 5_000L
        }
    }
