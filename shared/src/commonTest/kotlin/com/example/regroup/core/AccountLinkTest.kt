package com.example.regroup.core

import io.github.jan.supabase.auth.exception.TokenExpiredException
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountLinkTest {
    @Test
    fun emailsAreMaskedToTheFirstLetterAndDomain() {
        assertEquals("k•••@example.com", AccountEmail.mask("kai.tan@example.com"))
        assertEquals("a•••@example.com", AccountEmail.mask("  a@example.com "))
        assertEquals("•••", AccountEmail.mask("not-an-email"))
        assertEquals("•••", AccountEmail.mask("@example.com"))
        assertEquals("•••", AccountEmail.mask("kai@"))
    }

    @Test
    fun emailShapeIsCheckedBeforeSending() {
        assertTrue(AccountEmail.looksValid("kai@example.com"))
        assertTrue(AccountEmail.looksValid("  Kai.Tan+cars@Mail.Example.com "))
        assertFalse(AccountEmail.looksValid(""))
        assertFalse(AccountEmail.looksValid("kai"))
        assertFalse(AccountEmail.looksValid("kai@example"))
        assertFalse(AccountEmail.looksValid("kai @example.com"))
        assertFalse(AccountEmail.looksValid("kai@@example.com"))
        assertEquals("kai.tan@mail.example.com", AccountEmail.clean("  Kai.Tan@Mail.Example.com "))
    }

    @Test
    fun codesKeepOnlyDigits() {
        assertEquals("123456", AccountEmail.cleanCode("123 456"))
        assertEquals("123456", AccountEmail.cleanCode("12-34-56\n"))
        assertFalse(AccountEmail.codeReady("12345"))
        assertTrue(AccountEmail.codeReady("123456"))
        assertTrue(AccountEmail.codeReady("12345678"))
        assertEquals(10, AccountEmail.cleanCode("1234567890123").length)
    }

    @Test
    fun accountIsLinkedOnlyWithAnEmail() {
        val guest = Account(Profile("Kai", "Civic"))
        assertFalse(guest.isLinked)
        assertTrue(guest.copy(maskedEmail = "k•••@example.com").isLinked)
    }

    @Test
    fun aNewGuestHasNothingToLeaveBehind() {
        assertNull(leaveBehindWarning(Account(Profile("Driver", ""), needsProfile = true), organisedMeets = 0))
    }

    @Test
    fun aGuestWithMeetsIsWarnedWhatGoes() {
        val text = leaveBehindWarning(Account(Profile("Kai", "Civic"), online = true), organisedMeets = 2)!!
        assertTrue("(Kai)" in text, text)
        assertTrue("left behind for good" in text, text)
        assertTrue("2 meets" in text, text)
        assertTrue("Keep my account" in text, text)
        val one = leaveBehindWarning(Account(Profile("Kai", "Civic"), online = true), organisedMeets = 1)!!
        assertTrue("1 meet:" in one, one)
        val none = leaveBehindWarning(Account(Profile("Kai", "Civic"), online = true), organisedMeets = 0)!!
        assertFalse("organises" in none, none)
    }

    @Test
    fun answersLeftBehindAreMentioned() {
        val text = leaveBehindWarning(Account(Profile("Kai", "Civic"), online = true), organisedMeets = 0, answeredMeets = 2)!!
        assertTrue("answers to 2 other meets stay under the name Kai" in text, text)
        val one = leaveBehindWarning(Account(Profile("Kai", "Civic"), online = true), organisedMeets = 1, answeredMeets = 1)!!
        assertTrue("1 meet:" in one && "1 other meet stay" in one, one)
    }

    @Test
    fun gettingAnAccountBackIsRefusedDuringAConvoy() = runTest {
        ConvoySession.startConvoy(SampleMeets.sundayRun(Clock.System.now().toEpochMilliseconds() + 3_600_000))
        try {
            assertTrue(AccountLink.convoyBlocksSwitch())
            // Refused before anything is sent or checked: no backend is needed to get this answer.
            assertEquals(AccountLink.CONVOY_RUNNING, AccountLink.sendRecoveryCodeNow("kai@example.com"))
            assertEquals(AccountLink.CONVOY_RUNNING, AccountLink.confirmRecoveryCodeNow("kai@example.com", "123456"))
        } finally {
            ConvoySession.endConvoy()
        }
    }

    @Test
    fun guardWordsAreTheConvoyMessage() {
        assertEquals(AccountLink.CONVOY_RUNNING, problemFor(ConvoyRunning(), EmailStep.CONFIRM))
        assertTrue(problemFor(LinkNotSetUp(), EmailStep.LINK).startsWith("Linking an email isn't ready"))
    }

    @Test
    fun aLinkedAccountCanBeGotBackLater() {
        val text = leaveBehindWarning(Account(Profile("Kai", ""), maskedEmail = "k•••@example.com"), organisedMeets = 3)!!
        assertTrue("k•••@example.com" in text, text)
        assertFalse("for good" in text, text)
    }

    @Test
    fun errorsAreInPlainWords() {
        fun words(code: String?, message: String = "", status: Int? = 400, step: EmailStep = EmailStep.LINK, network: Boolean = false) =
            emailProblem(code, status, message, network, step)

        assertEquals("No signal. Check your connection and try again.", words(null, network = true))
        assertTrue(words("otp_expired", "Token has expired or is invalid", 403, EmailStep.CONFIRM).startsWith("That code didn't work"))
        assertTrue(words(null, "Token has expired or is invalid", 403, EmailStep.CONFIRM).startsWith("That code didn't work"))
        assertTrue(words("over_email_send_rate_limit", "email rate limit exceeded", 429).startsWith("Too many emails"))
        assertEquals(
            "Wait 42 seconds before asking for another code.",
            words("over_email_send_rate_limit", "For security purposes, you can only request this after 42 seconds.", 429),
        )
        assertTrue(words("over_request_rate_limit", status = 429).startsWith("Too many tries"))
        assertTrue(words("email_exists", "A user with this email address has already been registered", 422).contains("Get it back"))
        assertTrue(words("otp_disabled", "Signups not allowed for otp", 422, EmailStep.RECOVER).startsWith("No Karte account"))
        assertTrue(words("email_address_invalid", status = 400).startsWith("That email address"))
        assertTrue(words("unexpected_failure", "Boom\nmore detail", 500).contains("(Boom)"))
    }

    @Test
    fun networkFailuresWithoutAResponseSayNoSignal() {
        assertEquals("No signal. Check your connection and try again.", problemFor(Exception("Unable to resolve host xyz"), EmailStep.RECOVER))
        // Offline after the sign-in ran out: the library can't renew it.
        assertEquals("No signal. Check your connection and try again.", problemFor(TokenExpiredException(), EmailStep.LINK))
    }
}
