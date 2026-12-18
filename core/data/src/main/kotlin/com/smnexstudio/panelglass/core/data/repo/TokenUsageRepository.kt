package com.smnexstudio.panelglass.core.data.repo

import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.db.TokenUsageHidden
import com.smnexstudio.panelglass.core.data.db.TokenUsageTotal
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The period a usage window shows. Each is a span back from now, and [ALL] is everything still kept (three months, the
 * longest of them). The order is the order the row offers them in.
 */
enum class TokenRange(val millis: Long) {
    ALL(Long.MAX_VALUE),
    M10(10 * 60_000L),
    H1(60 * 60_000L),
    H12(12 * 60 * 60_000L),
    H24(24 * 60 * 60_000L),
    D3(3 * 24 * 60 * 60_000L),
    W1(7 * 24 * 60 * 60_000L),
    M1(30 * 24 * 60 * 60_000L),
    M3(90 * 24 * 60 * 60_000L);

    /** The start of the period, from [now]. */
    fun since(now: Long): Long = if (this == ALL) 0L else now - millis
}

/** One model's line in the window. */
data class TokenModelLine(val model: String, val total: Long, val input: Long, val output: Long, val reasoning: Long)

/** What the window shows for one period: the models that ran, and the period's total including the models he hid. */
data class TokenUsageView(val range: TokenRange, val lines: List<TokenModelLine>, val total: Long, val hidden: List<String>)

/**
 * What the tokens window reads, over the usage rows every paid call writes.
 *
 * Two numbers, and they are different on purpose: [TokenUsageView.lines] leaves out the models he hid, and
 * [TokenUsageView.total] counts everything. Hiding a model stops it being listed; it never changes the arithmetic.
 */
@Singleton
class TokenUsageRepository @Inject constructor(private val db: PanelglassDb) {

    /** The table itself: this app provides its database, not its DAOs. */
    private val dao get() = db.tokenUsage()

    suspend fun view(range: TokenRange, now: Long = System.currentTimeMillis()): TokenUsageView {
        val since = range.since(now)
        val rows: List<TokenUsageTotal> = dao.totals(since)
        return TokenUsageView(
            range = range,
            lines = rows.map { TokenModelLine(it.model, it.total, it.inputTokens, it.outputTokens, it.reasoningTokens) },
            total = dao.periodTotal(since) ?: 0L,
            hidden = dao.hidden(),
        )
    }

    /** Hides a model from the window: the rows stay, and the period's total keeps counting them. */
    suspend fun hide(model: String) {
        if (model.isNotBlank()) dao.hide(TokenUsageHidden(model))
    }

    suspend fun unhide(model: String) = dao.unhide(model)
}
