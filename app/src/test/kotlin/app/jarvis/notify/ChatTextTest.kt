package app.jarvis.notify

import app.jarvis.notify.ChatText.Message
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTextTest {
    @Test
    fun onlyNewMessagesAreKept() {
        assertEquals(listOf("b"), ChatText.fresh(listOf("a", "b"), listOf("a")))
        assertEquals(listOf("c"), ChatText.fresh(listOf("a", "b", "c"), listOf("b", "a")))
        assertEquals(emptyList<String>(), ChatText.fresh(listOf("a", "b"), listOf("a\nb")))
    }

    @Test
    fun partOfAnOlderMessageIsStillNew() = assertEquals(listOf("ok"), ChatText.fresh(listOf("ok"), listOf("ok then\nnot ok")))

    @Test
    fun repeatedMessagesCount() {
        assertEquals(listOf("ok"), ChatText.fresh(listOf("ok", "ok"), listOf("ok")))
        assertEquals(emptyList<String>(), ChatText.fresh(listOf("ok", "ok"), listOf("ok\nok")))
    }

    @Test
    fun ownRepliesAreLeftOut() {
        val messages = listOf(Message("Sam", "hi", false), Message(null, "hello", true))
        assertEquals(listOf("hi"), ChatText.lines(messages, group = false))
        assertEquals(listOf("Sam: hi"), ChatText.lines(messages, group = true))
    }

    @Test
    fun tooLongKeepsTheNewest() = assertEquals("b".repeat(1500), ChatText.join(listOf("a".repeat(1500), "b".repeat(1500))))
}
