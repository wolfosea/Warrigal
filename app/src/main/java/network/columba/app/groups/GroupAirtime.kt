package network.columba.app.groups

import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.IconAppearance

/** Rules about what a group send costs on a slow radio link. */
object GroupAirtime {
    /**
     * LXMF puts up to 295 bytes of content in one packet (287 in LXMF-kt). 34 are kept
     * back for a stamp, in case someone asks for one.
     */
    const val SINGLE_PACKET_MAX = 253

    /** Above this a file is worth a warning before it goes over LoRa. */
    const val LARGE_OVER_LORA = 32 * 1024

    /** RNS says 128 when it has no path. */
    private const val NO_PATH_HOPS = 128

    /**
     * The size LXMF compares with its single packet limit: the msgpack payload of
     * [timestamp, title, content, fields], less the 16 bytes LXMF leaves out.
     */
    fun contentSize(content: String, envelope: ByteArray, type: String, icon: IconAppearance?): Int {
        val text = content.toByteArray(Charsets.UTF_8).size
        // Field keys 0xFB and 0xFC take two bytes each.
        var fields = 1 + 2 + stringSize(type.length) + 2 + binarySize(envelope.size)
        if (icon != null) {
            // Key, three element list, name, two 3 byte colours.
            fields += 1 + 1 + stringSize(icon.iconName.toByteArray(Charsets.UTF_8).size) + 5 + 5
        }
        val payload = 1 + 9 + binarySize(0) + binarySize(text) + fields
        return payload - 16
    }

    private fun stringSize(length: Int) = length + if (length < 32) 1 else if (length < 256) 2 else 3

    private fun binarySize(length: Int) = length + if (length < 256) 2 else 3

    /**
     * A short text goes as one packet (no link to set up). Anything with an attachment or
     * too long for a packet goes over a link. [packetsAreRetried] is false for a network
     * stack that sends a single packet only once.
     *
     * [linked] is false until a link to the member has worked since this app started or
     * last changed networks. Until then they may still hold a dead link to this phone and
     * try to reply on it. A new link replaces it; a single packet does not.
     */
    fun methodFor(
        isText: Boolean,
        hasAttachment: Boolean,
        size: Int,
        packetsAreRetried: Boolean,
        linked: Boolean,
    ): DeliveryMethod =
        if (isText && !hasAttachment && packetsAreRetried && linked && size <= SINGLE_PACKET_MAX) {
            DeliveryMethod.OPPORTUNISTIC
        } else {
            DeliveryMethod.DIRECT
        }

    enum class LoRa { NO, POSSIBLE, YES }

    /**
     * Whether a send to someone leaves over LoRa. Only the first hop can be seen, so a
     * longer or unknown route from a phone with a radio is only "possible".
     */
    fun loraFor(nextHop: String?, hops: Int?, radioNames: List<String>): LoRa {
        val viaRadio =
            nextHop != null &&
                (nextHop.contains("RNode", true) || radioNames.any { it.isNotBlank() && nextHop.contains(it, true) })
        return when {
            viaRadio -> LoRa.YES
            radioNames.isEmpty() -> LoRa.NO
            nextHop == null || knownHops(hops) == null || knownHops(hops)!! > 1 -> LoRa.POSSIBLE
            else -> LoRa.NO
        }
    }

    fun knownHops(hops: Int?): Int? = hops?.takeIf { it in 0 until NO_PATH_HOPS }

    fun hopText(hops: Int?): String =
        when (val known = knownHops(hops)) {
            null -> "hops unknown"
            0, 1 -> "1 hop"
            else -> "$known hops"
        }
}
