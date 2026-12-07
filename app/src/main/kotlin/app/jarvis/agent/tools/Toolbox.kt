package app.jarvis.agent.tools

import app.jarvis.JarvisApp
import app.jarvis.agent.JarvisTool

object Toolbox {
    fun all(app: JarvisApp): List<JarvisTool> = listOf(
        CalendarList(app), CalendarCreate(app), CalendarUpdate(app), CalendarDelete(app),
        TodoList(app), TodoAdd(app), TodoComplete(app), TodoCategories(app),
        ReminderSet(app), ReminderList(app), ReminderCancel(app),
        BudgetSummary(app), BudgetRecent(app), BudgetCategories(app), BudgetAddExpense(app),
        InboxQuery(app), InboxUpdate(app),
        WhatsAppReply(app), WhatsAppSendNew(app),
        Remember(app),
    )
}
