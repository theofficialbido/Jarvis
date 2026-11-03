package com.bido.jarvis.agent

import com.bido.jarvis.agent.YesNo.Answer
import org.junit.Assert.assertEquals
import org.junit.Test

class YesNoTest {
    private fun check(expected: Answer, vararg inputs: String) {
        for (s in inputs) assertEquals("for \"$s\"", expected, YesNo.classify(s))
    }

    @Test
    fun yes() = check(Answer.YES, "yes", "Yes please", "yeah send it", "ok", "go ahead", "confirm", "do it.")

    @Test
    fun no() = check(Answer.NO, "no", "cancel", "cancel that", "never mind", "don't send it")

    @Test
    fun other() = check(
        Answer.OTHER,
        "yes but change the time to 5",
        "no wait, tell her 6pm instead",
        "what's on my calendar",
        "send it to Sam instead",
    )
}
