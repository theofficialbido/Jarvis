package app.jarvis.agent

import com.anthropic.core.jsonMapper
import com.anthropic.models.messages.Message
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackReplyTest {
    @Test
    fun anAnswerFromTheFallbackModelCanBeSentBack() {
        val json = """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5","content":[
            {"type":"fallback","from":{"model":"claude-sonnet-5-5"},"to":{"model":"claude-opus-5-5"},"trigger":{"type":"refusal","category":"cyber"}},
            {"type":"thinking","thinking":"hm","signature":"s"},
            {"type":"text","text":"Hello"},{"type":"tool_use","id":"toolu_1","name":"todo_list","input":{}}],
            "stop_reason":"tool_use","stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1}}"""
        val m = jsonMapper().readValue(json, Message::class.java)
        val out = jsonMapper().writeValueAsString(m.toParam())
        assertTrue(out, out.contains("\"fallback\""))
    }
}
