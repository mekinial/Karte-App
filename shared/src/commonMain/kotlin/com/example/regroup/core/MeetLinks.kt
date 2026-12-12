package com.example.regroup.core

/** A link to a meet: its id, and the secret token an invite link carries (null without one). */
data class MeetLink(val meetId: String, val token: String?)

/**
 * Invite links. Meets are "invite link only": a meet is seen by its organiser, drivers who have
 * answered it, drivers invited to it, and whoever has its invite link, `karte://meet/<id>?t=<token>`.
 * Only the organiser can get the token (from the backend), so only they can share the link.
 * A link without a token (from before tokens, or a reminder) opens a meet you can already see.
 * The same words show on Android and iPhone.
 */
object MeetLinks {
    const val PREFIX = "karte://meet/"

    /** An old link without a token, or a wrong token, for a meet you can't otherwise see. */
    const val BAD_LINK = "This invite link has expired or is wrong. Ask the organiser for a new one."

    /** The link couldn't be checked (no connection, say); Try again checks it again. */
    const val CHECK_FAILED = "Couldn't check this invite link. Check your connection and try again."

    /** While a link is being checked, or before the phone is online. */
    const val LOADING = "Loading this meet…"

    /** A meet that was open and has gone (cancelled, or the account deleted). */
    const val NOT_LISTED = "This meet isn't listed. It may have been cancelled."

    /** The meet list when you have no shared meets yet (only the practice meets). */
    const val EMPTY_TITLE = "No meets of yours yet"
    const val EMPTY_TEXT = "Meets are private. One shows here when someone sends you its invite link, " +
        "or when you create one with New meet."

    private val idPattern = Regex("^[a-z0-9-]{1,80}$")

    /** What a meet's page says when the meet isn't on this phone, from its link's [status]. */
    fun missingText(status: LinkStatus?, online: Boolean): String = when {
        status == LinkStatus.BAD -> BAD_LINK
        status == LinkStatus.FAILED -> CHECK_FAILED
        status == LinkStatus.CHECKING || !online -> LOADING
        else -> NOT_LISTED
    }

    /** Whether that page offers "Try again": not while a link is being checked, nor for a wrong link. */
    fun canRetry(status: LinkStatus?, online: Boolean): Boolean =
        status == LinkStatus.FAILED || (online && status == null)

    /** `karte://meet/<id>?t=<token>`, or `karte://meet/<id>` without a token. */
    fun build(meetId: String, token: String?): String =
        if (token.isNullOrEmpty()) "$PREFIX$meetId" else "$PREFIX$meetId?t=$token"

    /**
     * The meet a link points to, or null if it isn't a meet link. Any token is passed on as
     * given: the backend decides whether it's right (a wrong one shows [BAD_LINK]).
     */
    fun parse(link: String): MeetLink? {
        val text = link.trim()
        if (!text.startsWith(PREFIX, ignoreCase = true)) return null
        val rest = text.substring(PREFIX.length).substringBefore('#')
        val id = rest.substringBefore('?').trimEnd('/')
        if (!idPattern.matches(id)) return null
        val query = rest.substringAfter('?', missingDelimiterValue = "")
        val token = query.split('&')
            .map { it.substringBefore('=') to it.substringAfter('=', missingDelimiterValue = "") }
            .firstOrNull { it.first == "t" }
            ?.second
            ?.takeIf { it.isNotEmpty() }
        return MeetLink(id, token?.take(128))
    }
}
