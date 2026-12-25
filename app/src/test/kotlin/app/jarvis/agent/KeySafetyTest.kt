package app.jarvis.agent

import app.jarvis.data.Settings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeySafetyTest {
    @Test
    fun onlyKeysThatFitInAHeaderAreUsed() {
        assertTrue(Settings.usableKey(" sk-ant-example_1 "))
        for (bad in listOf("", "  ", "sk-ant-\u200bexample", "sk-ant example", "sk-ant-…", "sk-ant-\nexample")) assertFalse(bad, Settings.usableKey(bad))
    }

    @Test
    fun unexpectedErrorsDoNotRepeatTheirDetails() {
        val text = Conversation.errorText(IllegalArgumentException("Unexpected char 0x200b in x-api-key value: sk-ant-example"))
        assertFalse(text, text.contains("sk-ant"))
    }
}
