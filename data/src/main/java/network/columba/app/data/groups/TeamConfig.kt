package network.columba.app.data.groups

import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest

/**
 * The settings a team admin may change on a team member's phone. This list is
 * the whole of it: identity, keys, contacts, location sharing and interface
 * passphrases cannot be set from outside.
 */
data class TeamConfig(
    val sequence: Long,
    val relay: String? = null,
    val delivery: String? = null,
    val tryPropagation: Boolean? = null,
    val blockUnknown: Boolean? = null,
    val announceHours: Int? = null,
    val server: Server? = null,
    val radio: Radio? = null,
    val exitPinHash: String? = null,
    /** Turns the phone's location sharing switch on or off. It never starts a share by itself. */
    val locationSharing: Boolean? = null,
) {
    data class Server(val host: String, val port: Int)

    data class Radio(val frequency: Long, val bandwidth: Int, val spreadingFactor: Int, val codingRate: Int, val txPower: Int)

    fun encode(): String {
        val json = JSONObject().put("k", "config").put("seq", sequence)
        relay?.let { json.put("relay", it) }
        delivery?.let { json.put("delivery", it) }
        tryPropagation?.let { json.put("tryProp", it) }
        blockUnknown?.let { json.put("blockUnknown", it) }
        announceHours?.let { json.put("announceHours", it) }
        server?.let { json.put("tcp", JSONObject().put("host", it.host).put("port", it.port)) }
        radio?.let {
            json.put(
                "radio",
                JSONObject()
                    .put("freq", it.frequency)
                    .put("bw", it.bandwidth)
                    .put("sf", it.spreadingFactor)
                    .put("cr", it.codingRate)
                    .put("tx", it.txPower),
            )
        }
        exitPinHash?.let { json.put("pin", it) }
        locationSharing?.let { json.put("share", it) }
        return json.toString()
    }

    companion object {
        private val BANDWIDTHS = setOf(7800, 10400, 15600, 20800, 31250, 41700, 62500, 125000, 250000, 500000)
        private val HOST = Regex("[A-Za-z0-9.:-]{1,253}")

        /** Anything out of range rejects the whole message. */
        fun parse(data: String): TeamConfig? =
            try {
                val json = JSONObject(data)
                val config =
                    TeamConfig(
                        sequence = json.getLong("seq"),
                        relay = json.optString("relay").ifEmpty { null },
                        delivery = json.optString("delivery").ifEmpty { null },
                        tryPropagation = if (json.has("tryProp")) json.getBoolean("tryProp") else null,
                        blockUnknown = if (json.has("blockUnknown")) json.getBoolean("blockUnknown") else null,
                        announceHours = if (json.has("announceHours")) json.getInt("announceHours") else null,
                        server = json.optJSONObject("tcp")?.let { Server(it.getString("host"), it.getInt("port")) },
                        radio =
                            json.optJSONObject("radio")?.let {
                                Radio(it.getLong("freq"), it.getInt("bw"), it.getInt("sf"), it.getInt("cr"), it.getInt("tx"))
                            },
                        exitPinHash = json.optString("pin").ifEmpty { null },
                        locationSharing = if (json.has("share")) json.getBoolean("share") else null,
                    )
                config.takeIf { it.isValid() }
            } catch (_: JSONException) {
                null
            }

        fun pinHash(pin: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest("columba.team.pin|$pin".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }

    fun isValid(): Boolean =
        sequence > 0 &&
            (relay == null || GroupWire.isHex(relay, 32)) &&
            (delivery == null || delivery == "direct" || delivery == "propagated") &&
            (announceHours == null || announceHours in 1..12) &&
            (server == null || (HOST.matches(server.host) && server.port in 1..65535)) &&
            (radio == null || radio.isValid()) &&
            (exitPinHash == null || GroupWire.isHex(exitPinHash, 64))

    private fun Radio.isValid(): Boolean =
        frequency in 137_000_000L..3_000_000_000L &&
            bandwidth in BANDWIDTHS &&
            spreadingFactor in 5..12 &&
            codingRate in 5..8 &&
            txPower in 0..22
}
