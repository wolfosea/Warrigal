// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** How often to ping, and for how long it may go on at that rate. */
enum class PingEvery(
    val label: String,
    val minutes: Int,
    val maxHours: Int?,
) {
    // Every minute takes a real share of a radio channel, so it always ends by itself.
    ONE("1 min", 1, 1),
    FIVE("5 min", 5, null),
    FIFTEEN("15 min", 15, null),
}

/** How long to keep pinging. Null hours is until stopped. */
enum class PingFor(
    val label: String,
    val hours: Int?,
) {
    ONE_HOUR("1 hour", 1),
    SIX_HOURS("6 hours", 6),
    DAY("24 hours", 24),
    UNTIL_STOPPED("Until stopped", null),
}

/** A repeated ping that is running. */
data class Watch(
    val address: String,
    val name: String?,
    val via: String?,
    val every: PingEvery,
    val endsAt: Long?,
) {
    companion object {
        private const val HOUR = 3_600_000L

        fun starting(address: String, name: String?, via: String?, every: PingEvery, length: PingFor, now: Long): Watch {
            val hours = listOfNotNull(length.hours, every.maxHours).minOrNull()
            return Watch(address, name, via, every, hours?.let { now + it * HOUR })
        }
    }
}

/**
 * Pings in the background of the app, so leaving the screen does not stop them.
 * Closing the app completely does.
 */
@Singleton
class LinkMonitor
    @Inject
    constructor(
        private val tools: NetworkTools,
        private val history: LinkHistory,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val jobs = mutableMapOf<String, Job>()
        private val mutableWatches = MutableStateFlow<Map<String, Watch>>(emptyMap())
        val watches: StateFlow<Map<String, Watch>> = mutableWatches.asStateFlow()

        @Synchronized
        fun start(watch: Watch) {
            jobs.remove(watch.address)?.cancel()
            mutableWatches.update { it + (watch.address to watch) }
            jobs[watch.address] =
                scope.launch {
                    while (watch.endsAt == null || System.currentTimeMillis() < watch.endsAt) {
                        ping(watch)
                        delay(watch.every.minutes * MINUTE)
                    }
                    mutableWatches.update { it - watch.address }
                }
        }

        @Synchronized
        fun stop(address: String) {
            jobs.remove(address)?.cancel()
            mutableWatches.update { it - address }
        }

        /** Save a finished test. */
        suspend fun record(address: String, name: String?, result: LinkTest) {
            if (!result.done) return
            history.add(
                Sample(
                    address = address,
                    at = System.currentTimeMillis(),
                    rssi = result.rssi,
                    snr = result.snr,
                    roundTripSeconds = result.roundTripSeconds,
                    hops = result.hops,
                    answered = result.roundTripSeconds != null,
                    name = name,
                ),
            )
        }

        @Suppress("TooGenericExceptionCaught")
        private suspend fun ping(watch: Watch) {
            try {
                var last: LinkTest? = null
                tools.test(watch.address, watch.via) { last = it }
                last?.let { record(watch.address, watch.name, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The service may be restarting; the next ping tries again.
                Log.w("LinkMonitor", "Ping failed", e)
            }
        }

        private companion object {
            const val MINUTE = 60_000L
        }
    }
