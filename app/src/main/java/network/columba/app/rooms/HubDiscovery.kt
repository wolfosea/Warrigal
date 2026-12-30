package network.columba.app.rooms

/** A hub that has announced itself. Its name is whatever it says, so it proves nothing. */
data class HeardHub(
    val address: String,
    val name: String,
    val lastHeard: Long,
)

object HubDiscovery {
    const val MAX_HUBS = 100
    private const val MAX_NAME = 64

    /** The name in an RRC hub's announcement, or null when this is not one. */
    fun name(appData: ByteArray): String? {
        val map = runCatching { Cbor.decode(appData) }.getOrNull() as? Map<*, *> ?: return null
        if (map["proto"] != "rrc") return null
        return RrcSession.clean(map["hub"] as? String ?: "", MAX_NAME).trim()
    }

    /** Newest first, one entry for each address. */
    fun merge(saved: List<HeardHub>, heard: List<HeardHub>): List<HeardHub> =
        (heard + saved)
            .sortedByDescending { it.lastHeard }
            .distinctBy { it.address }
            .take(MAX_HUBS)

    fun matches(search: String, name: String, address: String): Boolean {
        val wanted = search.trim()
        return wanted.isEmpty() || name.contains(wanted, ignoreCase = true) || address.contains(wanted, ignoreCase = true)
    }

    fun age(millis: Long): String {
        val minutes = millis / 60_000
        return when {
            minutes < 1 -> "heard just now"
            minutes < 60 -> "heard $minutes min ago"
            minutes < 48 * 60 -> "heard ${minutes / 60} h ago"
            else -> "heard ${minutes / (24 * 60)} days ago"
        }
    }
}
