package com.example.regroup.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CarLookTest {
    @Test
    fun guessesTheShapeFromTheCarName() {
        assertEquals(CarBody.CONVERTIBLE, CarLook.guessBody("Mazda MX-5"))
        assertEquals(CarBody.HATCHBACK, CarLook.guessBody("Honda Civic Type R"))
        assertEquals(CarBody.HATCHBACK, CarLook.guessBody("VW Golf GTI"))
        assertEquals(CarBody.COUPE, CarLook.guessBody("Toyota GR86"))
        assertEquals(CarBody.COUPE, CarLook.guessBody("BMW M2"))
        assertEquals(CarBody.SUV, CarLook.guessBody("Honda Vezel"))
        assertEquals(CarBody.SUV, CarLook.guessBody("Mini Countryman"))
        assertEquals(CarBody.SUV, CarLook.guessBody("Mazda CX-5"))
        assertEquals(CarBody.PICKUP, CarLook.guessBody("Toyota Hilux"))
        assertEquals(CarBody.VAN, CarLook.guessBody("Toyota Alphard"))
        assertEquals(CarBody.WAGON, CarLook.guessBody("BMW 330i Touring"))
        assertEquals(CarBody.MOTORBIKE, CarLook.guessBody("Ducati Monster"))
        assertEquals(CarBody.SEDAN, CarLook.guessBody("Toyota Corolla Altis"))
        assertEquals(CarBody.SEDAN, CarLook.guessBody(""))
        assertEquals(CarBody.SEDAN, CarLook.guessBody("My car"))
    }

    @Test
    fun aModelNameInsideAnotherWordDoesNotCount() {
        // "rx" (a Lexus SUV) must not make an RX-7 an SUV, nor "van" make a "Vanquish" a van.
        assertEquals(CarBody.COUPE, CarLook.guessBody("Mazda RX-7"))
        assertEquals(CarBody.SEDAN, CarLook.guessBody("Aston Martin Vanquish"))
    }

    @Test
    fun picksUpANamedColour() {
        assertEquals(CarLook(CarBody.HATCHBACK, CarPaint.RED), CarLook.guess("red Honda Jazz"))
        assertEquals(CarPaint.GREY, CarLook.guessPaint("Gunmetal Grey Subaru WRX"))
        assertNull(CarLook.guessPaint("Subaru WRX"))
    }

    @Test
    fun aLookGoesOverTheChannelAndBack() {
        val look = CarLook(CarBody.SUV, CarPaint.GREEN)
        assertEquals("suv:green", look.encode())
        assertEquals(look, CarLook.decode(look.encode()))
        assertEquals(CarLook(CarBody.SEDAN), CarLook.decode("sedan:"))
        listOf("", "suv", "tank:green", "suv:plaid", "suv:green:x", "a".repeat(300)).forEach {
            assertNull(CarLook.decode(it), it)
        }
    }

    @Test
    fun aDriversLookReachesTheOthersMapsButNotTheirMessages() = runTest {
        val meet = SampleMeets.sundayRun(0)
        val backend = InMemoryConvoyBackend()
        val green = CarLook(CarBody.SUV, CarPaint.GREEN)
        val aisha = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 0L }, myCarId = "Aisha", myName = "Aisha", myLook = green)
        val ben = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 0L }, myCarId = "Ben", myName = "Ben")
        ben.start()
        runCurrent()
        // Before Aisha's look arrives, Ben's map guesses her shape from "Honda Civic Type R".
        assertEquals(CarBody.HATCHBACK, ben.state.value.looks["Aisha"]?.body)
        aisha.start()
        runCurrent()
        assertEquals(green, ben.state.value.looks["Aisha"])
        assertTrue(ben.state.value.messages.isEmpty(), "a look is not a chat message")
        assertEquals(green, aisha.state.value.looks["Aisha"])
    }

    @Test
    fun aLookCannotBeSentForSomeoneElse() = runTest {
        val meet = SampleMeets.sundayRun(0)
        val backend = InMemoryConvoyBackend()
        val ben = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 0L }, myCarId = "Ben", myName = "Ben", myLook = CarLook(CarBody.COUPE, CarPaint.BLUE))
        ben.start()
        runCurrent()
        // Someone else's phone claiming to set Ben's look on Ben's own map: ignored.
        backend.send("c1", ConvoyMessage("X", "van:purple", 0L, ConvoyMessage.LOOK, "Ben"))
        runCurrent()
        assertEquals(CarLook(CarBody.COUPE, CarPaint.BLUE), ben.state.value.looks["Ben"])
        assertFalse(ben.state.value.looks.values.any { it.paint == CarPaint.PURPLE })
    }
}
