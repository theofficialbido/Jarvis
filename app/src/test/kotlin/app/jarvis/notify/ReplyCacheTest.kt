package app.jarvis.notify

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

@Suppress("DEPRECATION")
class ReplyCacheTest {
    private fun action() = Notification.Action(0, "Reply", null)
    private val pkgs = setOf("pkg.chat")

    @Test
    fun twoChatsWithOneNameKeepTheirOwnReplyBox() {
        val a = action(); val b = action()
        ReplyCache.put("k1", "pkg.chat", "Sam", a)
        ReplyCache.put("k2", "pkg.chat", "Sam", b)
        assertSame(a, ReplyCache.get("k1")!!.action)
        assertSame(b, ReplyCache.get("k2")!!.action)
        assertEquals(setOf("k1", "k2"), ReplyCache.findByChat("sam", pkgs).map { it.key }.toSet())
    }

    @Test
    fun anExactNameWinsAndOtherAppsAreLeftOut() {
        ReplyCache.put("k3", "pkg.chat", "Nora", action())
        ReplyCache.put("k4", "pkg.chat", "Nora's family", action())
        ReplyCache.put("k5", "pkg.other", "Nora", action())
        assertEquals(listOf("k3"), ReplyCache.findByChat("nora", pkgs).map { it.key })
    }

    @Test
    fun oldOnesAreForgotten() {
        ReplyCache.put("k6", "pkg.chat", "Old", action(), now = System.currentTimeMillis() - 25 * 3_600_000L)
        assertNull(ReplyCache.get("k6"))
    }
}
