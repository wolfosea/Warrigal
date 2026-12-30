package network.columba.app.data.groups

import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest

/**
 * The settings a team admin may send to every member at once. Identity, keys and
 * contacts cannot be set from outside, and nothing here starts a location share.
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
    /** Leave the member's leaving PIN as it is, instead of setting [exitPinHash]. */
    val keepPin: Boolean = false,
) {
    /** A null [networkName] or [passphrase] leaves the member's as it is. */
    data class Server(val host: String, val port: Int, val networkName: String? = null, val passphrase: String? = null)

    data class Radio(
        val frequency: Long,
        val bandwidth: Int,
        val spreadingFactor: Int,
        val codingRate: Int,
        val txPower: Int,
        val networkName: String? = null,
        val passphrase: String? = null,
    )

    fun encode(): String {
        val json = JSONObject().put("k", "config").put("seq", sequence)
        relay?.let { json.put("relay", it) }
        delivery?.let { json.put("delivery", it) }
        tryPropagation?.let { json.put("tryProp", it) }
        blockUnknown?.let { json.put("blockUnknown", it) }
        announceHours?.let { json.put("announceHours", it) }
        server?.let {
            json.put(
                "tcp",
                JSONObject().put("host", it.host).put("port", it.port).putOpt("net", it.networkName).putOpt("key", it.passphrase),
            )
        }
        radio?.let {
            json.put(
                "radio",
                JSONObject()
                    .put("freq", it.frequency)
                    .put("bw", it.bandwidth)
                    .put("sf", it.spreadingFactor)
                    .put("cr", it.codingRate)
                    .put("tx", it.txPower)
                    .putOpt("net", it.networkName)
                    .putOpt("key", it.passphrase),
            )
        }
        exitPinHash?.let { json.put("pin", it) }
        locationSharing?.let { json.put("share", it) }
        if (keepPin) json.put("keepPin", true)
        return json.toString()
    }

    companion object {
        private val BANDWIDTHS = setOf(7800, 10400, 15600, 20800, 31250, 41700, 62500, 125000, 250000, 500000)
        private val HOST = Regex("[A-Za-z0-9.:-]{1,253}")
        private const val MAX_SECRET = 128

        private fun JSONObject.text(key: String): String? = optString(key).ifEmpty { null }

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
                        server =
                            json.optJSONObject("tcp")?.let {
                                Server(it.getString("host"), it.getInt("port"), it.text("net"), it.text("key"))
                            },
                        radio =
                            json.optJSONObject("radio")?.let {
                                Radio(
                                    it.getLong("freq"),
                                    it.getInt("bw"),
                                    it.getInt("sf"),
                                    it.getInt("cr"),
                                    it.getInt("tx"),
                                    it.text("net"),
                                    it.text("key"),
                                )
                            },
                        exitPinHash = json.optString("pin").ifEmpty { null },
                        locationSharing = if (json.has("share")) json.getBoolean("share") else null,
                        keepPin = json.optBoolean("keepPin", false),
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
            (server == null || server.isValid()) &&
            (radio == null || radio.isValid()) &&
            (exitPinHash == null || GroupWire.isHex(exitPinHash, 64))

    private fun Server.isValid(): Boolean =
        HOST.matches(host) && port in 1..65535 && fits(networkName) && fits(passphrase)

    private fun fits(secret: String?) = secret == null || secret.length <= MAX_SECRET

    private fun Radio.isValid(): Boolean =
        frequency in 137_000_000L..3_000_000_000L &&
            bandwidth in BANDWIDTHS &&
            spreadingFactor in 5..12 &&
            codingRate in 5..8 &&
            txPower in 0..22 &&
            fits(networkName) &&
            fits(passphrase)
}
