package com.example.regroup.core

/**
 * "Invite past drivers": an organiser invites everyone who came on their earlier drives to an
 * upcoming meet (the backend's `invite_past_drivers`). There are no push notifications: an invite
 * shows as "Invited by Aisha" on the meet in that driver's list and page, until they answer.
 */
object Invites {
    /**
     * What the organiser sees after inviting: how many new drivers were invited.
     * The backend answers -1 when nobody has ever come on the organiser's other drives.
     */
    fun resultText(newInvites: Int): String = when {
        newInvites < 0 -> "Nobody has come on your drives yet"
        newInvites == 0 -> "Everyone who came before is already invited"
        newInvites == 1 -> "Invited 1 driver"
        else -> "Invited $newInvites drivers"
    }

    /** The error the organiser sees when inviting didn't work. */
    fun errorText(reason: String): String = "Couldn't invite drivers: $reason"

    /** Whether the organiser can invite past drivers to [meet] now: a shared meet of theirs that hasn't started. */
    fun canInvite(meet: Meet, isMine: Boolean, online: Boolean, nowEpochMs: Long): Boolean =
        isMine && online && !meet.demo && meet.startsAtEpochMs > nowEpochMs

    /** "Invited by Aisha" while you haven't answered [meet]; null once you have, or if nobody invited you. */
    fun label(meet: Meet, answered: Boolean): String? =
        meet.invitedBy?.takeIf { !answered && it.isNotBlank() }?.let { "Invited by $it" }

    /** Marks each meet with who invited you to it ([byMeet]: meet id to the inviter's name). */
    fun applyTo(meets: List<Meet>, byMeet: Map<String, String>): List<Meet> =
        meets.map { m -> byMeet[m.id]?.let { m.copy(invitedBy = it) } ?: m }
}
