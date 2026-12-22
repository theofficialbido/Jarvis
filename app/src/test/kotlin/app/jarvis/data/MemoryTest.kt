package app.jarvis.data

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryTest {
    @Test
    fun factsSavedWhileEditingAreKept() =
        assertEquals("Sam is my cousin\nRent is due on the 1st", Memory.merge("Sam is my cousin\n", "Sam is my brother\n", "Sam is my brother\nRent is due on the 1st\n"))

    @Test
    fun removedFactsStayRemoved() = assertEquals("a", Memory.merge("a\n", "a\nb\n", "a\nb\n"))
}
