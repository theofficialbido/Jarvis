package com.bido.jarvis.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageTest {
    private val m = 1_000_000L

    @Test
    fun sonnetInputPlusOutput() {
        assertEquals(12_000_000L, Usage.costMicros("claude-sonnet-5-5", m, m, 0, 0))
    }

    @Test
    fun haikuInput() {
        assertEquals(100_000L, Usage.costMicros("claude-haiku-5-5", m, 0, 0, 0))
    }

    @Test
    fun unknownModelFallsBackToSonnet() {
        assertEquals(
            Usage.costMicros("claude-sonnet-5-5", m, m, m, m),
            Usage.costMicros("mystery-model", m, m, m, m),
        )
    }

    @Test
    fun zeroTokensCostNothing() {
        assertEquals(0L, Usage.costMicros("claude-sonnet-5-5", 0, 0, 0, 0))
    }
}
