package app.jarvis.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardsForYesTest {
    private val tool = object : JarvisTool("fake", "desc", "{}", Risk.CONFIRM) {
        override suspend fun run(input: JSONObject) = "done"
    }
    private val old = PendingAction(tool, JSONObject(), "old", "old")
    private val new = PendingAction(tool, JSONObject(), "new", "new")

    @Test
    fun yesCoversOnlyTheLatestTurn() =
        assertEquals(listOf(new), Conversation.cardsForYes(listOf(old, new), setOf("new"), 1_000))

    @Test
    fun yesToSomethingElseLeavesOlderCardsAlone() =
        assertEquals(emptyList<PendingAction>(), Conversation.cardsForYes(listOf(old), emptySet(), 1_000))

    @Test
    fun yesAfterTheIdleTimeApprovesNothing() =
        assertNull(Conversation.cardsForYes(listOf(old), setOf("old"), Conversation.IDLE_RESET_MS + 1))

    private fun card(id: String, text: String) = PendingAction(tool, JSONObject().put("text", text), text, id)

    @Test
    fun aRepeatedRequestLeavesOneCard() {
        val first = card("1", "Pay 5"); val other = card("2", "Pay 6"); val again = card("3", "Pay 5")
        assertEquals(listOf(other, again), Conversation.mergeCards(listOf(first, other), listOf(again), emptySet()))
    }

    @Test
    fun anEditedCardIsKept() {
        val first = card("1", "Pay 5"); val again = card("3", "Pay 5")
        assertEquals(listOf(first, again), Conversation.mergeCards(listOf(first), listOf(again), setOf("1")))
    }
}
