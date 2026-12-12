package com.example.regroup.core

/**
 * The words for ending a convoy, the same on both phones. The organiser (who leads) ends it for
 * everyone, so they are asked first in plain words; anyone else only leaves it, and is asked too.
 * One tap on its own never ends a convoy from the phone screen.
 */
object EndConvoyText {
    /** The button, the question it asks, and its two answers. [forEveryone]: the confirm is destructive for all. */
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

    /**
     * Who sees which: the leader's car is the organiser's ([ConvoyState.amLeader], the same check
     * [LiveConvoy.end] uses to end it for everyone). Everyone else, watchers included, leaves.
     */
    fun forState(state: ConvoyState): Wording = if (state.amLeader) END_FOR_EVERYONE else LEAVE
}
