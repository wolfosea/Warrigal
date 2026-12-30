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

    /**
     * The caller has already checked the roster's signature against its first
     * member, who is therefore the admin who signed it. [sender] is whoever
     * delivered it, which for a group we hold may be any current member.
     */
    private fun roster(
        envelope: GroupWire.Envelope,
        sender: String,
        me: String,
        group: Known?,
        senderIsContact: Boolean,
    ): Decision {
        val listed = envelope.members.map { it.hash }.toSet()
        val signer = envelope.members.firstOrNull()?.hash ?: return Decision.Ignore("no admin")
        if (group == null) {
            return when {
                sender != signer -> Decision.Ignore("a first invitation has to come from the admin")
                !senderIsContact -> Decision.Ignore("invite from someone who is not a contact")
                me !in listed -> Decision.Ignore("I am not invited")
                else -> Decision.Invite
            }
        }
        val fromAdmin = sender == group.adminHash
        return when {
            signer != group.adminHash -> Decision.Ignore("not signed by this group's admin")
            !fromAdmin && sender !in group.members -> Decision.Ignore("sender is not a member")
            envelope.revision <= group.revision -> Decision.Ignore("old roster")
            me !in listed -> Decision.Removed
            group.state == STATE_ACTIVE || group.state == STATE_INVITED -> Decision.Update
            // Having left or been removed, coming back is a new invitation.
            fromAdmin -> Decision.Invite
            else -> Decision.Ignore("a new invitation has to come from the admin")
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
