package io.stamethyst.ui.aimod

import android.database.sqlite.SQLiteDatabase
import io.stamethyst.backend.llm.AgentExecutionStep
import io.stamethyst.backend.llm.AgentStepKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

internal data class EditorTokenUsage(val tokens: Long = 0, val firstUseMs: Long? = null) {
    operator fun plus(other: EditorTokenUsage) = EditorTokenUsage(
        tokens + other.tokens, listOfNotNull(firstUseMs, other.firstUseMs).minOrNull(),
    )
}

/** Stored inside the conversation transaction. Receipts have no transcript content or cascading FK. */
internal object EditorTokenLedger {
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()

    fun create(db: SQLiteDatabase) = db.execSQL("""
        CREATE TABLE IF NOT EXISTS editor_token_receipts (
            message_id INTEGER NOT NULL, step_id TEXT NOT NULL,
            input_tokens INTEGER NOT NULL, output_tokens INTEGER NOT NULL, used_at INTEGER NOT NULL,
            PRIMARY KEY(message_id, step_id)
        ) WITHOUT ROWID
    """.trimIndent())

    fun record(db: SQLiteDatabase, messageId: Long, step: AgentExecutionStep) {
        if (step.kind != AgentStepKind.MODEL && step.kind != AgentStepKind.COMPACTION) return
        val input = (step.inputTokens ?: 0L).coerceAtLeast(0L)
        val output = (step.outputTokens ?: 0L).coerceAtLeast(0L)
        if (input == 0L && output == 0L) return
        val time = step.startedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis()
        val inserted = db.compileStatement("INSERT OR IGNORE INTO editor_token_receipts VALUES (?, ?, ?, ?, ?)").use {
            it.bindLong(1, messageId)
            it.bindString(2, step.id)
            it.bindLong(3, input)
            it.bindLong(4, output)
            it.bindLong(5, time)
            it.executeUpdateDelete()
        }
        // Merge later reports for the same request, including a previously unknown input or output.
        if (inserted == 0) {
            val updated = db.compileStatement("""
                UPDATE editor_token_receipts
                SET input_tokens = MAX(input_tokens, ?1), output_tokens = MAX(output_tokens, ?2)
                WHERE message_id = ?3 AND step_id = ?4 AND (input_tokens < ?1 OR output_tokens < ?2)
            """.trimIndent()).use {
                it.bindLong(1, input)
                it.bindLong(2, output)
                it.bindLong(3, messageId)
                it.bindString(4, step.id)
                it.executeUpdateDelete()
            }
            if (updated == 0) return
        }
        revision.update { it + 1 }
    }

    fun read(db: SQLiteDatabase): EditorTokenUsage =
        db.rawQuery("SELECT COALESCE(SUM(input_tokens + output_tokens), 0), MIN(used_at) FROM editor_token_receipts", null).use {
            it.moveToFirst()
            EditorTokenUsage(it.getLong(0), if (it.isNull(1)) null else it.getLong(1))
        }

    fun acrossMods(root: File): EditorTokenUsage =
        root.listFiles { file -> file.isDirectory }.orEmpty().fold(EditorTokenUsage()) { total, mod ->
            total + AiConversationStore(mod).tokenUsage()
        }
}
