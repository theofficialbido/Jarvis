package app.jarvis.agent

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DispatcherTest {

    private class FakeTool(
        name: String = "fake",
        risk: Risk = Risk.AUTO,
        schema: String = """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}""",
        private val precheckResult: String? = null,
        private val precheckThrows: Throwable? = null,
        private val runThrows: Throwable? = null,
        private val describeText: String? = null,
        override val editableField: String? = null,
    ) : JarvisTool(name, "desc", schema, risk) {
        var runs = 0
        var lastInput: JSONObject? = null

        override suspend fun run(input: JSONObject): String {
            runs++
            lastInput = input
            runThrows?.let { throw it }
            return "done:${input.optString("text")}"
        }

        override suspend fun precheck(input: JSONObject): String? {
            precheckThrows?.let { throw it }
            return precheckResult
        }

        override fun describe(input: JSONObject): String = describeText ?: super.describe(input)
    }

    private fun ran(d: Dispatch) = d as Dispatch.Ran
    private fun pending(d: Dispatch) = (d as Dispatch.Pending).action

    @Test
    fun autoToolRunsImmediately() = runTest {
        val tool = FakeTool()
        val d = Dispatcher(listOf(tool)).dispatch("fake", """{"text":"hi"}""")
        assertEquals(Dispatch.Ran("done:hi", false), d)
        assertEquals(1, tool.runs)
    }

    @Test
    fun confirmToolNeverRunsOnDispatchAndRunsOnceOnExecute() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM)
        val dispatcher = Dispatcher(listOf(tool))
        val action = pending(dispatcher.dispatch("fake", """{"text":"hi"}"""))
        assertEquals(0, tool.runs)
        val result = dispatcher.execute(action)
        assertEquals(1, tool.runs)
        assertEquals(Dispatch.Ran("done:hi", false), result)
    }

    @Test
    fun aSecondApprovalOfTheSameCardDoesNothing() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM)
        val dispatcher = Dispatcher(listOf(tool))
        val action = pending(dispatcher.dispatch("fake", """{"text":"hi"}"""))
        dispatcher.execute(action)
        assertTrue(dispatcher.execute(action).isError)
        assertEquals(1, tool.runs)
    }

    @Test
    fun badArgumentsNeverReachTheTool() = runTest {
        for (risk in Risk.values()) {
            val tool = FakeTool(risk = risk)
            val d = ran(Dispatcher(listOf(tool)).dispatch("fake", """{"text":"hi","_key":"x"}"""))
            assertTrue(d.isError)
            assertTrue(d.result.contains("_key"))
            assertEquals(0, tool.runs)
        }
    }

    @Test
    fun executeWithEditedReplacesEditableField() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM, editableField = "text")
        val dispatcher = Dispatcher(listOf(tool))
        val action = pending(dispatcher.dispatch("fake", """{"text":"old"}"""))
        assertEquals("old", action.editableValue)
        val result = dispatcher.execute(action, "new")
        assertEquals("done:new", result.result)
        assertEquals("new", tool.lastInput!!.getString("text"))
    }

    @Test
    fun executeEditedIgnoredWithoutEditableField() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM)
        val dispatcher = Dispatcher(listOf(tool))
        val action = pending(dispatcher.dispatch("fake", """{"text":"old"}"""))
        assertEquals("done:old", dispatcher.execute(action, "new").result)
    }

    @Test
    fun precheckMessageBecomesErrorWithoutPending() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM, precheckResult = "No such chat")
        val d = Dispatcher(listOf(tool)).dispatch("fake", """{"text":"hi"}""")
        assertEquals(Dispatch.Ran("No such chat", true), d)
        assertEquals(0, tool.runs)
    }

    @Test
    fun precheckToolErrorBecomesErrorResult() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM, precheckThrows = ToolError("Ambiguous contact"))
        val d = ran(Dispatcher(listOf(tool)).dispatch("fake", """{"text":"hi"}"""))
        assertTrue(d.isError)
        assertEquals("Ambiguous contact", d.result)
        assertEquals(0, tool.runs)
    }

    @Test
    fun unknownToolIsError() = runTest {
        val d = ran(Dispatcher(listOf(FakeTool())).dispatch("nope", "{}"))
        assertTrue(d.isError)
        assertTrue(d.result.contains("nope"))
    }

    @Test
    fun invalidJsonIsErrorAndDoesNotRun() = runTest {
        val tool = FakeTool()
        val d = ran(Dispatcher(listOf(tool)).dispatch("fake", "{not json"))
        assertTrue(d.isError)
        assertEquals(0, tool.runs)
    }

    @Test
    fun missingRequiredFieldListsField() = runTest {
        val tool = FakeTool()
        val d = ran(Dispatcher(listOf(tool)).dispatch("fake", "{}"))
        assertTrue(d.isError)
        assertTrue(d.result.contains("text"))
        assertEquals(0, tool.runs)
    }

    @Test
    fun blankAndNullRequiredFieldsAreMissing() = runTest {
        val tool = FakeTool(schema = """{"type":"object","required":["a","b"]}""")
        val d = ran(Dispatcher(listOf(tool)).dispatch("fake", """{"a":"  ","b":null}"""))
        assertTrue(d.isError)
        assertTrue(d.result.contains("a"))
        assertTrue(d.result.contains("b"))
        assertEquals(0, tool.runs)
    }

    @Test
    fun missingFieldOnConfirmToolDoesNotBecomePending() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM)
        val d = Dispatcher(listOf(tool)).dispatch("fake", "{}")
        assertTrue(d is Dispatch.Ran)
        assertTrue((d as Dispatch.Ran).isError)
    }

    @Test
    fun runThrowingToolErrorGivesMessage() = runTest {
        val tool = FakeTool(runThrows = ToolError("Calendar permission isn't granted"))
        val d = ran(Dispatcher(listOf(tool)).dispatch("fake", """{"text":"x"}"""))
        assertTrue(d.isError)
        assertEquals("Calendar permission isn't granted", d.result)
    }

    @Test
    fun runThrowingRuntimeExceptionGivesErrorWithMessage() = runTest {
        val tool = FakeTool(runThrows = RuntimeException("boom"))
        val d = ran(Dispatcher(listOf(tool)).dispatch("fake", """{"text":"x"}"""))
        assertTrue(d.isError)
        assertTrue(d.result.contains("boom"))
    }

    @Test
    fun executeRuntimeExceptionGivesError() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM, runThrows = IllegalStateException("bad"))
        val dispatcher = Dispatcher(listOf(tool))
        val action = pending(dispatcher.dispatch("fake", """{"text":"x"}"""))
        val r = dispatcher.execute(action)
        assertTrue(r.isError)
        assertTrue(r.result.contains("bad"))
        assertEquals(1, tool.runs)
    }

    @Test
    fun describeIsUsedAsPendingSummary() = runTest {
        val tool = FakeTool(risk = Risk.CONFIRM, describeText = "Send hi to Sam")
        val action = pending(Dispatcher(listOf(tool)).dispatch("fake", """{"text":"hi"}"""))
        assertEquals("Send hi to Sam", action.summary)
        assertFalse(action.id.isBlank())
    }
}
