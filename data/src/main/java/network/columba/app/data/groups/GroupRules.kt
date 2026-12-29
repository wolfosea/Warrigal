package network.columba.app.data.groups

/**
 * Who may change what. Pure so it can be tested without a phone. The caller
 * must already have verified the LXMF signature of the sender.
 */
object GroupRules {
    const val STATE_INVITED = "INVITED"
    const val STATE_ACTIVE = "ACTIVE"
    const val STATE_LEFT = "LEFT"
    const val STATE_REMOVED = "REMOVED"

    data class Known(val state: String, val adminHash: String, val revision: Int, val members: Set<String>)

    sealed interface Decision {
        /** A new or renewed invitation the user has to accept. */
        data object Invite : Decision

        /** The admin changed the name or members of a group we already hold. */
        data object Update : Decision

        data object Removed : Decision

        data object Deliver : Decision

        data class Ignore(val reason: String) : Decision
    }

    fun decide(
        envelope: GroupWire.Envelope,
        sender: String,
        me: String,
        group: Known?,
        senderIsContact: Boolean,
    ): Decision {
        if (sender == me) return Decision.Ignore("from myself")
        if (envelope.kind == GroupWire.Kind.ROSTER) return roster(envelope, sender, me, group, senderIsContact)
        if (group == null) return Decision.Ignore("unknown group")
        if (sender !in group.members) return Decision.Ignore("sender is not a member")
        val open = group.state == STATE_ACTIVE
        return if (open) Decision.Deliver else Decision.Ignore("group not joined")
    }

    private fun roster(
        envelope: GroupWire.Envelope,
        sender: String,
        me: String,
        group: Known?,
        senderIsContact: Boolean,
    ): Decision {
        val listed = envelope.members.map { it.hash }.toSet()
        if (sender !in listed) return Decision.Ignore("admin missing from roster")
        if (group == null) {
            return when {
                !senderIsContact -> Decision.Ignore("invite from someone who is not a contact")
                me !in listed -> Decision.Ignore("I am not invited")
                else -> Decision.Invite
            }
        }
        if (sender != group.adminHash) return Decision.Ignore("only the admin can change the group")
        if (envelope.revision <= group.revision) return Decision.Ignore("old roster")
        return when {
            me !in listed -> Decision.Removed
            group.state == STATE_ACTIVE || group.state == STATE_INVITED -> Decision.Update
            else -> Decision.Invite
        }
    }

    /**
     * The single status shown on an outgoing group message, from the per member
     * ones. "delivered" needs everyone; a relay holding a copy is not delivery.
     */
    fun overallStatus(statuses: List<String>): String =
        when {
            statuses.isEmpty() -> "sent"
            statuses.all { it == DELIVERED } -> DELIVERED
            statuses.any { it == PENDING } -> PENDING
            statuses.any { it == FAILED } -> FAILED
            else -> PROPAGATED
        }

    const val PENDING = "pending"
    const val DELIVERED = "delivered"
    const val PROPAGATED = "propagated"
    const val FAILED = "failed"
}
