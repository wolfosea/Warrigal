package network.columba.app.data.groups

/** Where a group's messages wait for someone who is out of reach. */
object GroupRelay {
    const val NONE = ""
    const val SERVER = "server"
    const val PHONE = "phone"
    const val HYBRID = "hybrid"

    val MODES = listOf(NONE, SERVER, PHONE, HYBRID)

    fun usesServer(mode: String) = mode == SERVER || mode == HYBRID

    /** Whether the admin's phone stores messages for the group. */
    fun usesPhone(mode: String) = mode == PHONE || mode == HYBRID

    /**
     * The relay a phone following [group] should send through now, or null to leave its
     * setting alone. The admin's phone cannot send through itself.
     */
    fun wanted(
        group: GroupEntity,
        isAdmin: Boolean,
        serverReachable: Boolean,
    ): String? {
        val server = group.relayServer
        val phone = group.relayPhone.takeUnless { isAdmin }.orEmpty()
        val pick =
            when (group.relayMode) {
                SERVER -> server
                PHONE -> phone
                HYBRID -> if (serverReachable || phone.isEmpty()) server else phone
                else -> ""
            }
        return pick.ifEmpty { null }
    }
}
