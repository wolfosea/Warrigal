// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import kotlinx.coroutines.delay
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

/** What kind of link an interface is, from the name Reticulum gives it. */
enum class LinkType(
    val label: String,
    private val marker: String,
) {
    RNODE("RNode radio", "RNode"),
    TCP("TCP / internet", "TCP"),
    BLUETOOTH("Bluetooth", "BLE"),
    LOCAL("Local network", "Auto"),
    OTHER("Other", ""),
    ;

    companion object {
        fun of(interfaceName: String): LinkType = entries.first { interfaceName.substringBefore('[').contains(it.marker) }
    }
}

/** What an address is. */
enum class NodeKind(
    val wire: String,
    val label: String,
) {
    RADIO("radio", "Radios & repeaters"),
    PAGE("page", "Page nodes"),
    PERSON("person", "People"),
    HOLDER("holder", "Message holders"),
    OTHER("other", "Other"),
    ;

    companion object {
        fun of(wire: String): NodeKind = entries.firstOrNull { it.wire == wire } ?: OTHER
    }
}

/** An address Reticulum has a route to. */
data class MeshNode(
    val address: String,
    val kind: NodeKind,
    val name: String?,
    val owner: String?,
    val hops: Int,
    val via: String,
    val heardAt: Long,
) {
    val linkType: LinkType get() = LinkType.of(via)

    companion object {
        fun parseList(text: String): List<MeshNode> {
            val array = JSONObject(text).optJSONArray("nodes") ?: return emptyList()
            return (0 until array.length()).map { index ->
                val json = array.getJSONObject(index)
                MeshNode(
                    address = json.getString("dest"),
                    kind = NodeKind.of(json.optString("kind")),
                    name = if (json.isNull("name")) null else json.optString("name").takeIf { it.isNotBlank() },
                    owner = if (json.isNull("owner")) null else json.optString("owner"),
                    hops = json.optInt("hops"),
                    via = json.optString("interface"),
                    heardAt = (json.optDouble("seen", 0.0) * MILLIS).toLong(),
                )
            }
        }

        private const val MILLIS = 1000
    }
}

/** One link test, as far as it has got. */
data class LinkTest(
    val done: Boolean = false,
    val stage: String = "",
    val hops: Int? = null,
    val via: String? = null,
    val relay: String? = null,
    val bitrate: Double? = null,
    val lookupSeconds: Double? = null,
    val connectSeconds: Double? = null,
    val roundTripSeconds: Double? = null,
    val rssi: Int? = null,
    val snr: Double? = null,
    val quality: Double? = null,
    val mtu: Int? = null,
    val linkSpeed: Double? = null,
    val problem: String? = null,
) {
    /** The signal figures, as label and value. Only a radio on this phone reports them. */
    fun signalRows(): List<Pair<String, String>> =
        listOf(
            "RSSI" to (rssi?.let { "$it dBm" } ?: NOT_REPORTED),
            "SNR" to (snr?.let { "$it dB" } ?: NOT_REPORTED),
        ) + listOfNotNull(quality?.let { "Link quality" to "${it.roundToInt()} %" })

    /** How long each step took. Only there and back can be timed: the two clocks are not in step. */
    fun timeRows(): List<Pair<String, String>> =
        listOfNotNull(
            roundTripSeconds?.let { "There and back" to seconds(it) },
            lookupSeconds?.let { "Finding the route" to seconds(it) },
            connectSeconds?.let { "Connecting" to seconds(it) },
        )

    fun routeRows(): List<Pair<String, String>> =
        listOfNotNull(
            hops?.let { "Hops" to it.toString() },
            via?.let { "Sent over" to shortInterfaceName(it) },
            relay?.let { "Next relay" to it.take(RELAY_CHARS) },
            bitrate?.takeIf { it > 0 }?.let { "Interface speed" to speed(it) },
            linkSpeed?.let { "Measured at connect" to speed(it) },
            mtu?.let { "Largest packet" to "$it bytes" },
        )

    private fun seconds(value: Double): String =
        if (value < 1.0) {
            "${(value * MILLIS).roundToInt()} ms"
        } else {
            "${(value * TENTHS).roundToInt() / TENTHS} s"
        }

    private fun speed(bitsPerSecond: Double): String =
        when {
            bitsPerSecond >= MEGA -> "${(bitsPerSecond / MEGA * TENTHS).roundToInt() / TENTHS} Mbps"
            bitsPerSecond >= KILO -> "${(bitsPerSecond / KILO * TENTHS).roundToInt() / TENTHS} kbps"
            else -> "${bitsPerSecond.roundToInt()} bps"
        }

    companion object {
        private const val NOT_REPORTED = "not reported"
        private const val MILLIS = 1000
        private const val TENTHS = 10.0
        private const val KILO = 1_000.0
        private const val MEGA = 1_000_000.0
        private const val RELAY_CHARS = 12

        fun parse(text: String): LinkTest {
            val json = JSONObject(text)

            fun string(key: String) = if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotEmpty() }

            fun number(key: String) = if (json.isNull(key)) null else json.optDouble(key).takeIf { !it.isNaN() }
            return LinkTest(
                done = json.optBoolean("done"),
                stage = string("stage").orEmpty(),
                hops = number("hops")?.toInt(),
                via = string("interface"),
                relay = string("relay"),
                bitrate = number("bitrate"),
                lookupSeconds = number("lookup"),
                connectSeconds = number("connect"),
                roundTripSeconds = number("rtt"),
                rssi = number("rssi")?.toInt(),
                snr = number("snr"),
                quality = number("quality"),
                mtu = number("mtu")?.toInt(),
                linkSpeed = number("speed"),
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

        /** Everything Reticulum has a route to, closest first. */
        suspend fun nodes(): List<MeshNode> = MeshNode.parseList(call(JSONObject().put("op", "net_nodes")))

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
