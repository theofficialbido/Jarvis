package app.jarvis.agent

import app.jarvis.JarvisApp
import app.jarvis.agent.tools.WhatsAppReply
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class WhatsAppReplyTest {
    @Test
    fun cardNamesTheAppTheReplyGoesTo() {
        val input = JSONObject().put("_chat", "Sam").put("_app", "Telegram").put("message", "On my way")
        assertEquals("Reply to Sam on Telegram: \"On my way\"", WhatsAppReply(JarvisApp()).describe(input))
    }
}
