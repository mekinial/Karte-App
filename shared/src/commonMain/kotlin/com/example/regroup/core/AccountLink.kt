package com.example.regroup.core

import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.exception.TokenExpiredException
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * "Keep my account": every account starts as a guest kept only on the phone. Linking an email
 * (no password: Supabase mails a code) ties the same account to that email, so it can be got back
 * on a new phone with another code.
 *
 * The suspend functions are for Kotlin callers; the ones taking `onDone` are for Swift and run in
 * the background (Swift hops back to the main thread itself). Each gives null when it worked, or
 * the problem in words for the driver.
 */
object AccountLink {

    /** Shown instead of "Get it back" while a convoy is running on this phone. */
    const val CONVOY_RUNNING = "End or leave the convoy first, then get your account back."

    /**
     * Whether a convoy on this phone stops "Get it back": switching accounts mid-convoy would
     * leave it, or record attendance, as the wrong driver. (Not [ConvoySession.wantsLocation]
     * alone: the practice convoy shown at launch counts there too.)
     */
    fun convoyBlocksSwitch(): Boolean = ConvoySession.isLive || ConvoySession.isAnyRunning()

    /**
     * Step 1 of linking: mails a code to [email] for the account on this phone. If the account
     * turns out to be linked to [email] already (the project confirmed it without a code, or this
     * phone's copy was out of date), it is shown as linked straight away: check
     * [Account.isLinked] after a null answer, and skip the code step.
     */
    suspend fun sendLinkCodeNow(email: String): String? {
        val c = MeetStore.cloud ?: return NOT_READY
        if (!AccountEmail.looksValid(email)) return AccountEmail.BAD_EMAIL
        val clean = AccountEmail.clean(email)
        return attempt(EmailStep.LINK) {
            val user = try {
                c.sendLinkCode(clean)
            } catch (e: RestException) {
                // "Already used": maybe by this very account, linked on another phone.
                if (e.error in EMAIL_TAKEN && c.refreshedLinkedEmail().equals(clean, ignoreCase = true)) {
                    MeetStore.emailLinked(AccountEmail.mask(clean))
                    return@attempt
                }
                throw e
            }
            when {
                user.email.equals(clean, ignoreCase = true) -> MeetStore.emailLinked(AccountEmail.mask(clean))
                user.newEmail.isNullOrBlank() -> throw LinkNotSetUp()
            }
        }
    }

    /** Step 2 of linking: checks the code. The account keeps its id; only the email is added. */
    suspend fun confirmLinkCodeNow(email: String, code: String): String? {
        val c = MeetStore.cloud ?: return NOT_READY
        if (!AccountEmail.codeReady(code)) return AccountEmail.SHORT_CODE
        val clean = AccountEmail.clean(email)
        return attempt(EmailStep.CONFIRM) {
            c.confirmLinkCode(clean, AccountEmail.cleanCode(code))
            MeetStore.emailLinked(AccountEmail.mask(c.linkedEmail() ?: clean))
        }
    }

    /** Step 1 of getting an account back: mails a code, only if an account already uses [email]. */
    suspend fun sendRecoveryCodeNow(email: String): String? {
        if (convoyBlocksSwitch()) return CONVOY_RUNNING
        val c = MeetStore.cloud ?: return NOT_READY
        if (!AccountEmail.looksValid(email)) return AccountEmail.BAD_EMAIL
        return attempt(EmailStep.RECOVER) { c.sendRecoveryCode(AccountEmail.clean(email)) }
    }

    /**
     * Step 2 of getting an account back: checks the code, signs this phone in to that account and
     * loads its name, car and meets. The account that was on this phone is left behind. Refused
     * while a convoy is running here (checked again just before the code is checked).
     */
    suspend fun confirmRecoveryCodeNow(email: String, code: String): String? {
        if (convoyBlocksSwitch()) return CONVOY_RUNNING
        val c = MeetStore.cloud ?: return NOT_READY
        if (!AccountEmail.codeReady(code)) return AccountEmail.SHORT_CODE
        return attempt(EmailStep.CONFIRM) {
            if (convoyBlocksSwitch()) throw ConvoyRunning()
            c.confirmRecoveryCode(AccountEmail.clean(email), AccountEmail.cleanCode(code))
            MeetStore.switchedAccount()
        }
    }

    /**
     * Signs this account out on every other phone (a lost one stops working; it keeps nothing it
     * can sign back in with). This phone stays signed in.
     */
    suspend fun signOutOtherPhonesNow(): String? {
        val c = MeetStore.cloud ?: return NOT_READY
        return attempt(EmailStep.SIGN_OUT) { c.signOutOtherPhones() }
    }

    /** What getting another account back would leave behind on this phone, or null if nothing. */
    fun leaveBehindWarning(): String? {
        val mine = MeetStore.current().filter { !it.demo }
        val organised = mine.count { MeetStore.isMine(it) }
        val answered = mine.count { !MeetStore.isMine(it) && MeetStore.myRsvp(it) != null }
        return leaveBehindWarning(MeetStore.currentAccount(), organised, answered)
    }

    fun sendLinkCode(email: String, onDone: (String?) -> Unit) {
        sharedScope.launch { onDone(sendLinkCodeNow(email)) }
    }

    fun confirmLinkCode(email: String, code: String, onDone: (String?) -> Unit) {
        sharedScope.launch { onDone(confirmLinkCodeNow(email, code)) }
    }

    fun sendRecoveryCode(email: String, onDone: (String?) -> Unit) {
        sharedScope.launch { onDone(sendRecoveryCodeNow(email)) }
    }

    fun confirmRecoveryCode(email: String, code: String, onDone: (String?) -> Unit) {
        sharedScope.launch { onDone(confirmRecoveryCodeNow(email, code)) }
    }

    fun signOutOtherPhones(onDone: (String?) -> Unit) {
        sharedScope.launch { onDone(signOutOtherPhonesNow()) }
    }

    private const val NOT_READY = "Still connecting. Try again in a moment."
    private val EMAIL_TAKEN = setOf("email_exists", "user_already_exists", "identity_already_exists")

    private suspend fun attempt(step: EmailStep, block: suspend () -> Unit): String? = try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        problemFor(e, step)
    }
}

/** Linking gave neither a linked email nor one waiting for its code: "Confirm email" is off or email is turned off. */
internal class LinkNotSetUp : Exception("Email linking isn't set up")

internal class ConvoyRunning : Exception(AccountLink.CONVOY_RUNNING)

/** Which part of linking or getting an account back failed, so the words can fit. */
internal enum class EmailStep { LINK, RECOVER, CONFIRM, SIGN_OUT }

/** Plain checks and words for emails and codes, shared so both phones say the same. */
object AccountEmail {
    /** Supabase's emailed codes are 6 digits by default; the project may be set to up to 10. */
    const val CODE_LENGTH = 6
    private const val MAX_CODE_LENGTH = 10

    internal const val BAD_EMAIL = "That email address doesn't look right. Check it and try again."
    internal const val SHORT_CODE = "Type the 6-digit code from the email."

    private val emailShape = Regex("^[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+$")

    /** The email as it is sent: no spaces around it, lower case. */
    fun clean(input: String): String = input.trim().lowercase()

    /** Whether [input] looks like an email address (the email itself decides the rest). */
    fun looksValid(input: String): Boolean {
        val email = clean(input)
        return email.length <= 254 && emailShape.matches(email)
    }

    /** Just the digits of a typed or pasted code ("123 456" -> "123456"). */
    fun cleanCode(input: String): String = input.filter { it in '0'..'9' }.take(MAX_CODE_LENGTH)

    /** Whether enough digits have been typed to check the code. */
    fun codeReady(input: String): Boolean = cleanCode(input).length >= CODE_LENGTH

    /** The email as the app shows it: "kai@example.com" -> "k•••@example.com". */
    fun mask(email: String): String {
        val e = email.trim()
        val at = e.lastIndexOf('@')
        if (at <= 0 || at == e.lastIndex) return "•••"
        return e.first() + "•••" + e.substring(at)
    }
}

/**
 * What switching to another account leaves behind on this phone: null when there is nothing to
 * lose (a brand-new guest), otherwise a warning to show before the code is sent.
 */
internal fun leaveBehindWarning(account: Account, organisedMeets: Int, answeredMeets: Int = 0): String? {
    account.maskedEmail?.let {
        return "You'll switch from the account linked to $it. You can get it back later with that email."
    }
    if (account.needsProfile && organisedMeets == 0 && answeredMeets == 0) return null
    val name = account.me.name.takeIf { !account.needsProfile && it.isNotBlank() }
    val who = name?.let { " ($it)" }.orEmpty()
    val meets = if (organisedMeets > 0) {
        val n = if (organisedMeets == 1) "1 meet" else "$organisedMeets meets"
        " It organises $n: they stay for the drivers going, but nobody will be able to change or cancel them."
    } else {
        ""
    }
    val answers = if (answeredMeets > 0) {
        val n = if (answeredMeets == 1) "1 other meet" else "$answeredMeets other meets"
        " Its answers to $n stay${name?.let { " under the name $it" }.orEmpty()}."
    } else {
        ""
    }
    return "The guest account on this phone$who will be left behind for good, as it has no email linked.$meets$answers" +
        " To keep it, use Keep my account first."
}

/** A failed request in plain words. */
internal fun problemFor(e: Throwable, step: EmailStep): String {
    if (e is ConvoyRunning) return AccountLink.CONVOY_RUNNING
    if (e is LinkNotSetUp) return "Linking an email isn't ready yet on Karte's side. Please try again later."
    val rest = e as? RestException
    // TokenExpiredException: the sign-in ran out while offline and couldn't be renewed.
    val network = e is HttpRequestException || e is TokenExpiredException || rest == null && isNetworkMessage(e.message.orEmpty())
    return emailProblem(rest?.error, rest?.statusCode, e.message.orEmpty(), network, step)
}

private fun isNetworkMessage(text: String) =
    listOf("Unable to resolve host", "timeout", "timed out", "Network is unreachable", "offline", "Failed to connect")
        .any { text.contains(it, ignoreCase = true) }

/**
 * The words for an auth error. [code] is Supabase's error code (such as "otp_expired"); kept
 * apart from the exception types so it can be tested.
 */
internal fun emailProblem(code: String?, status: Int?, message: String, network: Boolean, step: EmailStep): String {
    if (network) return "No signal. Check your connection and try again."
    val waitSeconds = Regex("after (\\d+) seconds?").find(message)?.groupValues?.get(1)?.toIntOrNull()
    return when {
        code == "otp_expired" || message.contains("expired or is invalid", ignoreCase = true) ->
            "That code didn't work. Check the numbers, or send a new code: each code works for one hour."
        waitSeconds != null -> "Wait $waitSeconds seconds before asking for another code."
        code == "over_email_send_rate_limit" ->
            "Too many emails sent. Karte can only send a few an hour, so please try again later."
        code == "over_request_rate_limit" || status == 429 -> "Too many tries. Wait a few minutes and try again."
        code == "email_exists" || code == "user_already_exists" || code == "identity_already_exists" ->
            "Another Karte account already uses this email. To switch to it, use Get it back instead."
        step == EmailStep.RECOVER && (code == "otp_disabled" || code == "signup_disabled" || code == "user_not_found" ||
            message.contains("Signups not allowed", ignoreCase = true)) ->
            "No Karte account is linked to that email. Check the spelling."
        code == "email_address_invalid" || code == "validation_failed" -> AccountEmail.BAD_EMAIL
        code == "email_address_not_authorized" -> "Karte can't send email to that address yet. Please try again later."
        code == "email_provider_disabled" || code == "otp_disabled" -> "Email codes aren't turned on yet. Please try again later."
        else -> "Something went wrong (${plain(Exception(message))}). Try again."
    }
}

// The calls to Supabase. Cloud.kt keeps the client private and lends its auth here.

/** The email linked to the account on this phone, or null for a guest account. */
internal fun Cloud.linkedEmail(): String? = auth.currentUserOrNull()?.email?.takeIf { it.isNotBlank() }

/**
 * The linked email as the server has it now (another phone may have linked one), saved on this
 * phone too. Falls back to this phone's copy when the server can't be reached.
 */
internal suspend fun Cloud.refreshedLinkedEmail(): String? {
    val fresh = try {
        auth.retrieveUserForCurrentSession(updateSession = true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        return linkedEmail()
    }
    return fresh.email?.takeIf { it.isNotBlank() }
}

/** Asks for the code; the answer says whether the email now waits for it ([UserInfo.newEmail]). */
internal suspend fun Cloud.sendLinkCode(email: String): UserInfo = auth.updateUser { this.email = email }

internal suspend fun Cloud.signOutOtherPhones() {
    auth.signOut(SignOutScope.OTHERS)
}

internal suspend fun Cloud.confirmLinkCode(email: String, code: String) {
    auth.verifyEmailOtp(type = OtpType.Email.EMAIL_CHANGE, email = email, token = code)
}

internal suspend fun Cloud.sendRecoveryCode(email: String) {
    auth.signInWith(OTP) {
        this.email = email
        createUser = false
    }
}

internal suspend fun Cloud.confirmRecoveryCode(email: String, code: String) {
    auth.verifyEmailOtp(type = OtpType.Email.EMAIL, email = email, token = code)
}
