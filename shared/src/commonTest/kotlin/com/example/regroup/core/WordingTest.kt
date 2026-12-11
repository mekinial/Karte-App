package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals

class WordingTest {
    @Test
    fun carCountsReadNaturally() {
        assertEquals("1 car", cars(1))
        assertEquals("3 cars", cars(3))
        assertEquals("0 cars", cars(0))
    }
}
