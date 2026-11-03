package com.bido.jarvis.agent

import com.bido.jarvis.JarvisApp
import com.bido.jarvis.data.Settings
import com.bido.jarvis.data.UsageDay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

/** Tracks token use and an estimated cost per day. Prices are US dollars per million tokens. */
object Usage {
    private class Price(val input: Double, val output: Double, val cacheRead: Double) {
        val cacheWrite get() = input * 1.25
    }

    private val prices = mapOf(
        Settings.MODEL_SONNET to Price(2.0, 10.0, 0.20),
        Settings.MODEL_OPUS to Price(4.0, 20.0, 0.20),
        Settings.MODEL_HAIKU to Price(0.10, 0.50, 0.01),
    )
    private val lock = Mutex()

    fun costMicros(model: String, input: Long, output: Long, cacheRead: Long, cacheWrite: Long): Long {
        val p = prices[model] ?: prices.getValue(Settings.MODEL_SONNET)
        val dollars = (input * p.input + output * p.output + cacheRead * p.cacheRead + cacheWrite * p.cacheWrite) / 1e6
        return Math.round(dollars * 1e6)
    }

    suspend fun record(app: JarvisApp, model: String, usage: com.anthropic.models.messages.Usage) {
        val input = usage.inputTokens()
        val output = usage.outputTokens()
        val read = usage.cacheReadInputTokens().orElse(0L)
        val write = usage.cacheCreationInputTokens().orElse(0L)
        val cost = costMicros(model, input, output, read, write)
        lock.withLock {
            val day = LocalDate.now().toString()
            val dao = app.db.usage()
            val u = dao.get(day) ?: UsageDay(day)
            dao.put(
                u.copy(
                    inputTokens = u.inputTokens + input, outputTokens = u.outputTokens + output,
                    cacheReadTokens = u.cacheReadTokens + read, cacheWriteTokens = u.cacheWriteTokens + write,
                    costMicros = u.costMicros + cost,
                )
            )
        }
    }
}
