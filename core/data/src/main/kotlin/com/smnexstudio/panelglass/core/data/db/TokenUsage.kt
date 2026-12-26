package com.smnexstudio.panelglass.core.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * One engine call's usage, as the provider reported it.
 *
 * Only calls that say something are written: a local engine that reports no usage is simply absent from the record,
 * never a zero. The model is the id the provider was asked for, which is what he asked to see - a real model id, never
 * "Custom AI 3".
 */
@Entity(tableName = "token_usage", indices = [Index("at"), Index("model")])
data class TokenUsageRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** When the call finished, epoch millis. */
    val at: Long,
    /** The engine that made the call (EngineId's name), for a row that has to say where it went. */
    val engine: String,
    /** The model id the provider was asked for. */
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
    /** The part of the output the model spent thinking, when the provider says; 0 when it says nothing. */
    val reasoningTokens: Int = 0,
)

/**
 * A model he hid from the usage window.
 *
 * Hiding is a flag on the model, never a delete: the rows stay, so the total for a period still includes what the model
 * spent, and the window only stops listing it.
 */
@Entity(tableName = "token_usage_hidden")
data class TokenUsageHidden(@PrimaryKey val model: String)

/** One model's spend in a period: what the window lists, highest first. */
data class TokenUsageTotal(val model: String, val inputTokens: Long, val outputTokens: Long, val reasoningTokens: Long) {
    /** What "consumption" means here: everything the call was billed for. */
    val total: Long get() = inputTokens + outputTokens
}

@Dao
interface TokenUsageDao {
    @Insert
    suspend fun record(row: TokenUsageRow)

    /** Per-model totals since [since], models he hid left out, highest consumption first. */
    @Query(
        """
        SELECT model,
               SUM(inputTokens) AS inputTokens,
               SUM(outputTokens) AS outputTokens,
               SUM(reasoningTokens) AS reasoningTokens
        FROM token_usage
        WHERE at >= :since
          AND model NOT IN (SELECT model FROM token_usage_hidden)
        GROUP BY model
        ORDER BY (SUM(inputTokens) + SUM(outputTokens)) DESC
        """,
    )
    suspend fun totals(since: Long): List<TokenUsageTotal>

    /** The whole period's total, hidden models included: hiding a row never changes the arithmetic. */
    @Query("SELECT SUM(inputTokens) + SUM(outputTokens) FROM token_usage WHERE at >= :since")
    suspend fun periodTotal(since: Long): Long?

    @Query("SELECT model FROM token_usage_hidden ORDER BY model")
    suspend fun hidden(): List<String>

    /**
     * Hides a model. IGNORE, because hiding is a state and not an event: a second tap on the same row arrives before the
     * list has redrawn, and an ABORT there would throw a constraint failure inside the view model and take the app down.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun hide(row: TokenUsageHidden)

    @Query("DELETE FROM token_usage_hidden WHERE model = :model")
    suspend fun unhide(model: String)

    /** Rows older than [before] are dropped: the longest period the window offers is three months. */
    @Query("DELETE FROM token_usage WHERE at < :before")
    suspend fun prune(before: Long)
}
