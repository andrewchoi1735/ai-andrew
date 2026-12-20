package me.andrew.assistant.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class GlanceTest {
    @Test fun until() {
        val now = 1_000_000_000L
        fun at(min: Long) = Glance("x", now + min * 60_000, 0).until(now)
        assertEquals(listOf("곧", "곧", "5분 뒤", "59분 뒤", "1시간 뒤", "2시간 36분 뒤"), listOf(-3L, 0, 5, 59, 60, 156).map(::at))
        assertEquals(listOf("—", "3,120"), listOf(-1L, 3_120).map { Glance("", 0, it).stepsText })
    }
}
