// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import javax.inject.Inject

data class NeighbourFilter(
    val search: String = "",
    val neighboursOnly: Boolean = true,
    val heardOn: String? = null,
)

data class Neighbours(
    val shown: List<Announce> = emptyList(),
    val heardOn: List<String> = emptyList(),
)

/** Neighbours heard directly first by time, narrowed by what the user asked for. */
fun neighbours(all: List<Announce>, filter: NeighbourFilter): Neighbours {
    val wanted = filter.search.trim()
    val shown =
        all
            .asSequence()
            .filter { !filter.neighboursOnly || it.hops <= 1 }
            .filter { filter.heardOn == null || it.receivingInterface == filter.heardOn }
            .filter {
                wanted.isEmpty() ||
                    it.peerName.contains(wanted, ignoreCase = true) ||
                    it.destinationHash.contains(wanted, ignoreCase = true)
            }.sortedByDescending { it.lastSeenTimestamp }
            .take(MAX_SHOWN)
            .toList()
    return Neighbours(shown, all.mapNotNull { it.receivingInterface }.distinct().sorted())
}

private const val MAX_SHOWN = 100

data class ToolsState(
    val address: String = "",
    val interfaces: List<String> = emptyList(),
    val via: String? = null,
    val test: LinkTest? = null,
    val message: String? = null,
)

@HiltViewModel
class NetworkToolsViewModel
    @Inject
    constructor(
        announces: AnnounceRepository,
        private val contacts: ContactRepository,
        private val tools: NetworkTools,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(ToolsState())
        val state: StateFlow<ToolsState> = mutableState.asStateFlow()

        val filter = MutableStateFlow(NeighbourFilter())

        val heard: StateFlow<Neighbours> =
            combine(announces.getAnnounces(), filter, ::neighbours)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), Neighbours())

        private var running: Job? = null

        fun setAddress(address: String) {
            mutableState.value = mutableState.value.copy(address = address.trim().lowercase().take(ADDRESS_LENGTH))
        }

        fun setVia(via: String?) {
            mutableState.value = mutableState.value.copy(via = via)
        }

        fun setFilter(change: NeighbourFilter) {
            filter.value = change
        }

        fun loadInterfaces() = attempt { mutableState.value = mutableState.value.copy(interfaces = tools.interfaces()) }

        fun test(address: String = mutableState.value.address) {
            setAddress(address)
            val target = mutableState.value.address
            if (!ADDRESS.matches(target)) {
                mutableState.value = mutableState.value.copy(message = "An address is 32 letters and numbers")
                return
            }
            running?.cancel()
            mutableState.value = mutableState.value.copy(test = LinkTest(stage = "Starting"), message = null)
            running =
                attempt {
                    tools.test(target, mutableState.value.via) { mutableState.value = mutableState.value.copy(test = it) }
                }
        }

        fun addContact(announce: Announce) =
            attempt {
                val result =
                    if (contacts.hasContact(announce.destinationHash)) {
                        "${announce.peerName} is already a contact"
                    } else {
                        contacts.addContactFromAnnounce(announce.destinationHash, announce.publicKey).getOrThrow()
                        "Added ${announce.peerName}"
                    }
                mutableState.value = mutableState.value.copy(message = result)
            }

        private fun attempt(block: suspend () -> Unit): Job =
            viewModelScope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("NetworkTools", "Network tool failed", e)
                    mutableState.value = mutableState.value.copy(test = null, message = e.message ?: "That did not work")
                }
            }

        private companion object {
            const val STOP_TIMEOUT = 5_000L
            const val ADDRESS_LENGTH = 32
            val ADDRESS = Regex("[0-9a-f]{32}")
        }
    }
