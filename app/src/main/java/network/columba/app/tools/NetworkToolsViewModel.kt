// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import javax.inject.Inject

data class NodeFilter(
    val search: String = "",
    val neighboursOnly: Boolean = false,
    val kind: NodeKind? = null,
    val linkType: LinkType? = null,
) {
    fun apply(nodes: List<MeshNode>): List<MeshNode> {
        val wanted = search.trim()
        return nodes
            .asSequence()
            .filter { !neighboursOnly || it.hops <= 1 }
            .filter { kind == null || it.kind == kind }
            .filter { linkType == null || it.linkType == linkType }
            .filter {
                wanted.isEmpty() ||
                    it.name.orEmpty().contains(wanted, ignoreCase = true) ||
                    it.address.contains(wanted, ignoreCase = true)
            }.take(MAX_SHOWN)
            .toList()
    }

    private companion object {
        const val MAX_SHOWN = 100
    }
}

/**
 * Names for what was found: from its announce, otherwise from anything else the
 * same node announced (a repeater's probe address has no name of its own).
 */
fun named(nodes: List<MeshNode>, announced: Map<String, String>): List<MeshNode> {
    val first = nodes.map { it.copy(name = announced[it.address] ?: it.name) }
    val byOwner = first.filter { it.owner != null && it.name != null }.associate { it.owner to it.name }
    return first.map { it.copy(name = it.name ?: byOwner[it.owner]) }
}

data class ToolsState(
    val address: String = "",
    val interfaces: List<String> = emptyList(),
    val via: String? = null,
    val test: LinkTest? = null,
    val every: PingEvery = PingEvery.FIFTEEN,
    val length: PingFor = PingFor.ONE_HOUR,
    val watches: Map<String, Watch> = emptyMap(),
    val logs: List<NodeLog> = emptyList(),
    val showingHistory: Boolean = false,
    val nodes: List<MeshNode> = emptyList(),
    val filter: NodeFilter = NodeFilter(),
    val history: List<Sample> = emptyList(),
    val range: HistoryRange = HistoryRange.SIX_HOURS,
    val message: String? = null,
) {
    val shown: List<MeshNode> get() = filter.apply(nodes)
    val selected: MeshNode? get() = nodes.firstOrNull { it.address == address }
    val testing: Boolean get() = test?.done == false
}

@HiltViewModel
class NetworkToolsViewModel
    @Inject
    constructor(
        private val announces: AnnounceRepository,
        private val contacts: ContactRepository,
        private val tools: NetworkTools,
        private val history: LinkHistory,
        private val monitor: LinkMonitor,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(ToolsState())
        val state: StateFlow<ToolsState> = mutableState.asStateFlow()

        private var running: Job? = null
        private var announced: Map<String, Announce> = emptyMap()

        init {
            attempt { monitor.watches.collect { watches -> mutableState.update { it.copy(watches = watches) } } }
            attempt {
                history.changes.collect {
                    val logs = history.nodes()
                    mutableState.update { it.copy(logs = logs) }
                    loadHistory(mutableState.value.address)
                }
            }
        }

        fun showHistory(show: Boolean) = mutableState.update { it.copy(showingHistory = show) }

        fun setEvery(every: PingEvery) = mutableState.update { it.copy(every = every) }

        fun setLength(length: PingFor) = mutableState.update { it.copy(length = length) }

        fun startPinging() {
            val now = mutableState.value
            if (!ADDRESS.matches(now.address)) {
                mutableState.update { it.copy(message = "An address is 32 letters and numbers") }
                return
            }
            running?.cancel()
            mutableState.update { it.copy(test = null, message = null) }
            monitor.start(
                Watch.starting(now.address, nameOf(now.address), now.via, now.every, now.length, System.currentTimeMillis()),
            )
        }

        fun stopPinging(address: String) = monitor.stop(address)

        fun setAddress(address: String) {
            val cleaned = address.trim().lowercase().take(ADDRESS_LENGTH)
            if (cleaned == mutableState.value.address) return
            running?.cancel()
            mutableState.update { it.copy(address = cleaned, test = null, history = emptyList(), message = null) }
            if (ADDRESS.matches(cleaned)) attempt { loadHistory(cleaned) }
        }

        fun setVia(via: String?) = mutableState.update { it.copy(via = via) }

        fun setFilter(filter: NodeFilter) = mutableState.update { it.copy(filter = filter) }

        fun setRange(range: HistoryRange) = mutableState.update { it.copy(range = range) }

        fun refresh() =
            attempt {
                announced = announces.getAnnounces().first().associateBy { it.destinationHash }
                val interfaces = tools.interfaces()
                val nodes = named(tools.nodes(), announced.mapValues { it.value.peerName })
                mutableState.update { it.copy(interfaces = interfaces, nodes = nodes) }
            }

        fun test(address: String = mutableState.value.address) {
            setAddress(address)
            val target = mutableState.value.address
            if (!ADDRESS.matches(target)) {
                mutableState.update { it.copy(message = "An address is 32 letters and numbers") }
                return
            }
            running?.cancel()
            running = attempt { runOnce(target) }
        }

        /** [everything] clears every node's history, otherwise only the one shown. */
        fun clearHistory(everything: Boolean) =
            attempt { history.clear(mutableState.value.address.takeUnless { everything }) }

        fun canAddContact(node: MeshNode): Boolean = node.kind == NodeKind.PERSON && node.address in announced

        fun addContact(node: MeshNode) =
            attempt {
                val announce = announced[node.address] ?: return@attempt
                val result =
                    if (contacts.hasContact(node.address)) {
                        "${announce.peerName} is already a contact"
                    } else {
                        contacts.addContactFromAnnounce(node.address, announce.publicKey).getOrThrow()
                        "Added ${announce.peerName}"
                    }
                mutableState.update { it.copy(message = result) }
            }

        private suspend fun runOnce(target: String) {
            mutableState.update { it.copy(test = LinkTest(stage = "Starting"), message = null) }
            tools.test(target, mutableState.value.via) { result -> mutableState.update { it.copy(test = result) } }
            val last = mutableState.value.test ?: return
            monitor.record(target, nameOf(target), last)
        }

        private fun nameOf(address: String): String? =
            mutableState.value.nodes.firstOrNull { it.address == address }?.name
                ?: mutableState.value.logs.firstOrNull { it.address == address }?.name

        private suspend fun loadHistory(address: String) {
            val samples = history.of(address)
            mutableState.update { if (it.address == address) it.copy(history = samples) else it }
        }

        private fun attempt(block: suspend () -> Unit): Job =
            viewModelScope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("NetworkTools", "Network tool failed", e)
                    mutableState.update { it.copy(test = null, message = e.message ?: "That did not work") }
                }
            }

        private companion object {
            const val ADDRESS_LENGTH = 32
            val ADDRESS = Regex("[0-9a-f]{32}")
        }
    }
