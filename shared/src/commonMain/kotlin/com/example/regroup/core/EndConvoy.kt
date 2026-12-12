package com.example.regroup.core

/**
 * The words for ending a convoy, the same on both phones. The organiser (who leads) ends it for
 * everyone, so they are asked first in plain words; anyone else only leaves it, and is asked too.
 * One tap on its own never ends a convoy from the phone screen.
 */
object EndConvoyText {
    /** The button, the question it asks, and its two answers. [forEveryone]: the confirm ends it for all. */
    data class Wording(
        val button: String,
        val title: String,
        val confirm: String,
        val cancel: String,
        val forEveryone: Boolean,
    )

    val END_FOR_EVERYONE = Wording(
        button = "End convoy",
        title = "End the convoy for everyone?",
        confirm = "End for everyone",
        cancel = "Keep driving",
        forEveryone = true,
    )

    val LEAVE = Wording(
        button = "Leave convoy",
        title = "Leave the convoy?",
        confirm = "Leave",
        cancel = "Stay",
        forEveryone = false,
    )

    /** A practice convoy is simulated on this phone only: ending it stops the whole practice. */
    val END_PRACTICE = Wording(
        button = "End practice",
        title = "End the practice drive?",
        confirm = "End practice",
        cancel = "Keep driving",
        forEveryone = true,
    )

    /**
     * Who sees which. [practice]: the convoy is simulated (not [ConvoySession.isLive]), so End stops
     * all of it, whoever you are. Otherwise the leader's car is the organiser's
     * ([ConvoyState.amLeader], the same check [LiveConvoy.end] uses to end it for everyone), and
     * everyone else, watchers included, leaves.
     */
    fun forState(state: ConvoyState, practice: Boolean): Wording = when {
        practice -> END_PRACTICE
        state.amLeader -> END_FOR_EVERYONE
        else -> LEAVE
    }
}
