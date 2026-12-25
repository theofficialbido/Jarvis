package app.jarvis.data

import app.jarvis.agent.ToolError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemoryTest {
    @get:Rule val dir = TemporaryFolder()

    @Test
    fun factsAreAddedOnceAndOnOneLine() {
        val m = Memory(File(dir.root, "memory.txt"))
        assertEquals("", m.read())
        m.append("Sam is my brother"); m.append("sam is my brother "); m.append("Rent\nis due\r\non the 1st")
        assertEquals("Sam is my brother\nRent is due on the 1st\n", m.read())
        m.write("")
        assertEquals("", m.read())
        assertEquals(listOf("memory.txt"), dir.root.list()!!.toList())
    }

    @Test
    fun longFactsAndAFullMemoryAreRefused() {
        val m = Memory(File(dir.root, "memory.txt"))
        assertThrows(ToolError::class.java) { m.append("x".repeat(Memory.MAX_FACT + 1)) }
        val full = "y".repeat(Memory.MAX_TOTAL)
        m.write(full)
        assertThrows(ToolError::class.java) { m.append("one more") }
        assertEquals(full + "\n", m.read())
    }

    @Test
    fun factsSavedWhileEditingAreKept() =
        assertEquals("Sam is my cousin\nRent is due on the 1st", Memory.merge("Sam is my cousin\n", "Sam is my brother\n", "Sam is my brother\nRent is due on the 1st\n"))

    @Test
    fun removedFactsStayRemoved() = assertEquals("a", Memory.merge("a\n", "a\nb\n", "a\nb\n"))
}
