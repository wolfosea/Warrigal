// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** One finished test between this phone and [address]. Times are milliseconds. */
data class Sample(
    val address: String,
    val at: Long,
    val rssi: Int? = null,
    val snr: Double? = null,
    val roundTripSeconds: Double? = null,
    val hops: Int? = null,
    val answered: Boolean = true,
    val name: String? = null,
) {
    fun toLine(): String =
        JSONObject()
            .put("a", address)
            .put("t", at)
            .putOpt("r", rssi)
            .putOpt("s", snr)
            .putOpt("d", roundTripSeconds)
            .putOpt("h", hops)
            .put("ok", answered)
            .putOpt("n", name)
            .toString()

    companion object {
        fun parse(line: String): Sample? =
            runCatching {
                val json = JSONObject(line)
                Sample(
                    address = json.getString("a"),
                    at = json.getLong("t"),
                    rssi = if (json.has("r")) json.getInt("r") else null,
                    snr = if (json.has("s")) json.getDouble("s") else null,
                    roundTripSeconds = if (json.has("d")) json.getDouble("d") else null,
                    hops = if (json.has("h")) json.getInt("h") else null,
                    answered = json.optBoolean("ok", true),
                    name = if (json.has("n")) json.getString("n") else null,
                )
            }.getOrNull()

        /** Drop what is older than the longest graph, and keep the file small. */
        fun prune(samples: List<Sample>, now: Long): List<Sample> =
            samples.filter { it.at >= now - HistoryRange.MONTH.millis }.takeLast(MAX_SAMPLES)

        private const val MAX_SAMPLES = 20_000
    }
}

enum class HistoryRange(
    val label: String,
    val millis: Long,
) {
    SIX_HOURS("6 hours", 6 * 3_600_000L),
    DAY("24 hours", 24 * 3_600_000L),
    WEEK("Week", 7 * 24 * 3_600_000L),
    MONTH("Month", 30 * 24 * 3_600_000L),
}

/** One node that has saved tests. */
data class NodeLog(
    val address: String,
    val name: String?,
    val count: Int,
    val lastAt: Long,
) {
    companion object {
        fun of(samples: List<Sample>): List<NodeLog> =
            samples
                .groupBy { it.address }
                .map { (address, tests) ->
                    NodeLog(address, tests.lastOrNull { it.name != null }?.name, tests.size, tests.maxOf { it.at })
                }.sortedByDescending { it.lastAt }
    }
}

/** Test results, kept on this phone only, one per line. */
@Singleton
class LinkHistory
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private val lock = Mutex()
        private val file get() = File(context.filesDir, "link_history.jsonl")
        private val mutableChanges = MutableStateFlow(0)

        /** Counts up whenever the saved tests change. */
        val changes: StateFlow<Int> = mutableChanges.asStateFlow()

        suspend fun nodes(): List<NodeLog> = lock.withLock { NodeLog.of(read()) }

        suspend fun of(address: String): List<Sample> = lock.withLock { read().filter { it.address == address } }

        suspend fun add(sample: Sample) =
            lock.withLock {
                val kept = Sample.prune(read() + sample, sample.at)
                write(kept)
            }

        /** Forget the tests of [address], or every test when it is null. */
        suspend fun clear(address: String? = null) =
            lock.withLock {
                val kept = if (address == null) emptyList() else read().filter { it.address != address }
                write(kept)
            }

        private suspend fun write(samples: List<Sample>) {
            withContext(Dispatchers.IO) { file.writeText(samples.joinToString("") { it.toLine() + "\n" }) }
            mutableChanges.value++
        }

        private suspend fun read(): List<Sample> =
            withContext(Dispatchers.IO) {
                if (file.exists()) file.readLines().mapNotNull(Sample::parse) else emptyList()
            }
    }
