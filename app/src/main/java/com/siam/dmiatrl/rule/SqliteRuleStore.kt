package com.siam.dmiatrl.rule

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * WAL-mode SQLite persistence for canonical [ResearchRule] definitions.
 *
 * Guarantees:
 * - Increments `revision` monotonically on saved edits.
 * - Refuses silent overwrite when saving a new rule whose ID already exists.
 * - Quarantines malformed or unsupported stored JSON safely without crashing.
 * - Saving a rule never activates background monitoring or execution.
 */
class SqliteRuleStore(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "dmiatrl_rules.db"
        private const val DB_VERSION = 1
        private const val TABLE = "research_rules"
    }

    sealed interface SaveResult {
        data class Saved(val rule: ResearchRule) : SaveResult
        data class Rejected(val message: String) : SaveResult
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                direction TEXT NOT NULL,
                schema_version INTEGER NOT NULL,
                revision INTEGER NOT NULL,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                payload_json TEXT NOT NULL
            ) WITHOUT ROWID
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Explicit migration policy will be added before bumping DB_VERSION.
        onCreate(db)
    }

    suspend fun listRules(): List<SavedRuleRecord> = withContext(Dispatchers.IO) {
        val out = ArrayList<SavedRuleRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, name, revision, updated_at_ms, payload_json
            FROM $TABLE
            ORDER BY updated_at_ms DESC
            """.trimIndent(),
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1)
                val rev = cursor.getInt(2)
                val updated = cursor.getLong(3)
                val payload = cursor.getString(4)
                when (val decoded = RuleJsonCodec.decodeAndValidate(payload)) {
                    is RuleJsonCodec.DecodeResult.Ok -> out.add(
                        SavedRuleRecord(id, decoded.rule.name, decoded.rule.revision, updated, decoded.rule)
                    )
                    is RuleJsonCodec.DecodeResult.Error -> out.add(
                        SavedRuleRecord(
                            id = id,
                            name = name,
                            revision = rev,
                            updatedAtMs = updated,
                            rule = null,
                            parseError = decoded.issues.joinToString("; ") { "${it.path}: ${it.message}" }
                        )
                    )
                }
            }
        }
        out
    }

    suspend fun getRule(id: String): SavedRuleRecord? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            """
            SELECT id, name, revision, updated_at_ms, payload_json
            FROM $TABLE WHERE id = ?
            """.trimIndent(),
            arrayOf(id)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@withContext null
            val rId = cursor.getString(0)
            val name = cursor.getString(1)
            val rev = cursor.getInt(2)
            val updated = cursor.getLong(3)
            val payload = cursor.getString(4)
            when (val decoded = RuleJsonCodec.decodeAndValidate(payload)) {
                is RuleJsonCodec.DecodeResult.Ok ->
                    SavedRuleRecord(rId, decoded.rule.name, decoded.rule.revision, updated, decoded.rule)
                is RuleJsonCodec.DecodeResult.Error ->
                    SavedRuleRecord(rId, name, rev, updated, null, decoded.issues.joinToString("; ") { it.message })
            }
        }
    }

    suspend fun saveRule(
        rule: ResearchRule,
        allowUpdateExisting: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): SaveResult = withContext(Dispatchers.IO) {
        val validation = RuleValidator.validate(rule)
        if (!validation.isValid) {
            return@withContext SaveResult.Rejected(
                validation.issues.joinToString("; ") { "${it.path}: ${it.message}" }
            )
        }

        val existingRevision = queryExistingRevision(rule.id)
        if (existingRevision != null && !allowUpdateExisting) {
            return@withContext SaveResult.Rejected(
                "A rule with id '${rule.id}' already exists. Open it to edit or duplicate it instead."
            )
        }

        val nextRule = if (existingRevision != null) {
            rule.copy(revision = existingRevision + 1, updatedAtMs = nowMs)
        } else {
            rule.copy(revision = rule.revision.coerceAtLeast(1), createdAtMs = nowMs, updatedAtMs = nowMs)
        }
        val encoded = RuleJsonCodec.encode(nextRule)
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val stmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE (
                    id, name, direction, schema_version, revision,
                    created_at_ms, updated_at_ms, payload_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            stmt.bindString(1, nextRule.id)
            stmt.bindString(2, nextRule.name)
            stmt.bindString(3, nextRule.direction.name)
            stmt.bindLong(4, nextRule.schemaVersion.toLong())
            stmt.bindLong(5, nextRule.revision.toLong())
            stmt.bindLong(6, nextRule.createdAtMs)
            stmt.bindLong(7, nextRule.updatedAtMs)
            stmt.bindString(8, encoded)
            stmt.executeInsert()
            stmt.close()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        SaveResult.Saved(nextRule)
    }

    suspend fun duplicateRule(
        sourceId: String,
        nowMs: Long = System.currentTimeMillis()
    ): SaveResult = withContext(Dispatchers.IO) {
        val existing = getRule(sourceId)?.rule
            ?: return@withContext SaveResult.Rejected("Cannot duplicate missing or malformed rule '$sourceId'")
        val copy = existing.copy(
            id = UUID.randomUUID().toString(),
            name = "${existing.name} (Copy)",
            revision = 1,
            createdAtMs = nowMs,
            updatedAtMs = nowMs
        )
        saveRule(copy, allowUpdateExisting = false, nowMs = nowMs)
    }

    suspend fun deleteRule(id: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete(TABLE, "id = ?", arrayOf(id)) > 0
    }

    private fun queryExistingRevision(id: String): Int? =
        readableDatabase.rawQuery(
            "SELECT revision FROM $TABLE WHERE id = ?",
            arrayOf(id)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else null }
}
