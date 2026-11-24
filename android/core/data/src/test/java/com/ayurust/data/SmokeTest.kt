package com.ayurust.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Guards the JVM unit-test task itself; no Android or native dependencies. */
class SmokeTest {
    @Test
    fun toolchainWorks() {
        assertEquals(4, 2 + 2)
    }
}
