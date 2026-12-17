package com.elliottyangzh.rt3

import com.elliottyangzh.rt3.ui.utils.formatElapsedMs
import org.junit.Assert.assertEquals
import org.junit.Test

class TimeFormatTest {

    @Test
    fun formatsUnderOneMinute() {
        assertEquals("00:12.4", formatElapsedMs(12_400L))
    }

    @Test
    fun formatsMinutes() {
        assertEquals("01:05.0", formatElapsedMs(65_000L))
    }

    @Test
    fun formatsHours() {
        assertEquals("1:00:00.0", formatElapsedMs(3_600_000L))
    }

    @Test
    fun negativeOffsetBecomesZero() {
        assertEquals("00:00.0", formatElapsedMs(-5L))
    }
}