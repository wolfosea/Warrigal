// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import kotlinx.coroutines.delay
import network.columba.app.groups.GroupAirtime
import network.columba.app.rns.api.RnsLxmf
import org.json.JSONObject
import javax.inject.Inject
import kotlin.math.roundToInt

/** "TCPInterface[My hub/host:4242]" as "My hub". Anything else is shown as it is. */
fun shortInterfaceName(name: String): String =
    name
        .substringAfter('[', name)
        .removeSuffix("]")
        .substringBefore('/')
        .ifBlank { name }

/** One link test, as far as it has got. */
data class LinkTest(
    val done: Boolean = false,
    val stage: String = "",
    val hops: Int? = null,
    val via: String? = null,
    val roundTripSeconds: Double? = null,
    val rssi: Int? = null,
    val snr: Double? = null,
    val problem: String? = null,
) {
    /** What to show, one line each. Nothing is guessed: what was not measured says so. */
    fun lines(): List<String> =
        buildList {
            hops?.let { add("Path: " + GroupAirtime.hopText(it)) }
            via?.let { add("Sent over: $it") }
            roundTripSeconds?.let { add("Round trip: " + roundTrip(it)) }
            if (rssi != null || snr != null) {
                val parts = listOfNotNull(rssi?.let { "RSSI $it dBm" }, snr?.let { "SNR $it dB" })
                add("Signal: " + parts.joinToString(", "))
                add("That is the last radio hop into your phone's radio" + if ((hops ?: 1) > 1) ", not the far end." else ".")
            } else if (roundTripSeconds != null) {
                add("Signal: not reported (only radio links report it)")
            }
            problem?.let { add(it) }
            if (!done) add("$stage…")
        }

    private fun roundTrip(seconds: Double): String =
        if (seconds < 1.0) {
            "${(seconds * MILLIS).roundToInt()} ms"
        } else {
            "${(seconds * TENTHS).roundToInt() / TENTHS} s"
        }

    companion object {
        private const val MILLIS = 1000
        private const val TENTHS = 10.0

        fun parse(text: String): LinkTest {
            val json = JSONObject(text)

            fun string(key: String) = if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotEmpty() }

            fun number(key: String) = if (json.isNull(key)) null else json.optDouble(key).takeIf { !it.isNaN() }
            return LinkTest(
                done = json.optBoolean("done"),
                stage = string("stage").orEmpty(),
                hops = number("hops")?.toInt(),
                via = string("interface"),
                roundTripSeconds = number("rtt"),
                rssi = number("rssi")?.toInt(),
                snr = number("snr"),
                problem = string("problem") ?: string("error"),
            )
        }
    }
}

/** Runs tests in the Reticulum service. See network_tools.py. */
class NetworkTools
    @Inject
    constructor(
        private val rnsLxmf: RnsLxmf,
    ) {
        /** Interfaces a test can be sent over. */
        suspend fun interfaces(): List<String> {
            val array = call(JSONObject().put("op", "net_interfaces")).let(::JSONObject).optJSONArray("interfaces")
            return (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it) }
        }

        /** Test the way to [address], reporting progress, over [via] or whatever Reticulum picks. */
        suspend fun test(address: String, via: String?, onProgress: (LinkTest) -> Unit) {
            val request = JSONObject().put("op", "net_test").put("dest", address)
            if (via != null) request.put("interface", via)
            val started = JSONObject(call(request))
            if (!started.has("id")) {
                onProgress(LinkTest(done = true, problem = "Testing is not available"))
                return
            }
            val poll = JSONObject().put("op", "net_result").put("id", started.getLong("id"))
            repeat(MAX_POLLS) {
                val result = LinkTest.parse(call(poll))
                onProgress(result)
                if (result.done) return
                delay(POLL_MS)
            }
            onProgress(LinkTest(done = true, problem = "The test took too long"))
        }

        private suspend fun call(request: JSONObject): String = rnsLxmf.hubLink(request.toString()).getOrThrow()

        private companion object {
            const val POLL_MS = 500L

            // Longer than the service's own limits for a path and a link.
            const val MAX_POLLS = 200
        }
    }
