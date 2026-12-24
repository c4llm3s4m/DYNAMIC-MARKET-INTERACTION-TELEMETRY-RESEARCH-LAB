package com.siam.dmiatrl.rule

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * WAL-mode SQLite persistence for [ResearchRule] PLUS an immutable `rule_revisions` snapshot
 * table keyed by `(rule_id, revision)` so past triggers always reference exact active conditions.
 */
class SqliteRuleStore(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "dmiatrl_rules.db"
        private const val DB_VERSION = 2
        private const val TABLE = "research_rules"
        private const val TABLE_REV = "rule_revisions"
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
                enabled INTEGER NOT NULL DEFAULT 0,
                schema_version INTEGER NOT NULL,
                revision INTEGER NOT NULL,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                payload_json TEXT NOT NULL
            ) WITHOUT ROWID
            """.trimIndent()
        )
        createRevisionsTable(db)
    }

    private fun createRevisionsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_REV (
                rule_id TEXT NOT NULL,
                revision INTEGER NOT NULL,
                saved_at_ms INTEGER NOT NULL,
                payload_json TEXT NOT NULL,
                PRIMARY KEY (rule_id, revision)
            ) WITHOUT ROWID
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE $TABLE ADD COLUMN enabled INTEGER NOT NULL DEFAULT 0") }
            createRevisionsTable(db)
        }
    }

    suspend fun listRules(): List<SavedRuleRecord> = withContext(Dispatchers.IO) {
        val out = ArrayList<SavedRuleRecord>()
        readableDatabase.rawQuery(
            "SELECT id, name, revision, enabled, updated_at_ms, payload_json FROM $TABLE ORDER BY updated_at_ms DESC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1)
                val rev = cursor.getInt(2)
                val enabled = cursor.getInt(3) != 0
                val updated = cursor.getLong(4)
                val payload = cursor.getString(5)
                when (val decoded = RuleJsonCodec.decodeAndValidate(payload)) {
                    is RuleJsonCodec.DecodeResult.Ok -> out.add(
                        SavedRuleRecord(id, decoded.rule.name, decoded.rule.revision, decoded.rule.enabled, updated, decoded.rule)
                    )
                    is RuleJsonCodec.DecodeResult.Error -> out.add(
                        SavedRuleRecord(
                            id = id,
                            name = name,
                            revision = rev,
                            enabled = enabled,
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

    suspend fun listRevisions(ruleId: String): List<RuleRevisionSnapshot> = withContext(Dispatchers.IO) {
        val out = ArrayList<RuleRevisionSnapshot>()
        readableDatabase.rawQuery(
            "SELECT revision, saved_at_ms, payload_json FROM $TABLE_REV WHERE rule_id = ? ORDER BY revision DESC",
            arrayOf(ruleId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rev = cursor.getInt(0)
                val savedAt = cursor.getLong(1)
                val payload = cursor.getString(2)
                val decoded = RuleJsonCodec.decodeAndValidate(payload)
                if (decoded is RuleJsonCodec.DecodeResult.Ok) {
                    out.add(RuleRevisionSnapshot(ruleId, rev, savedAt, decoded.rule))
                }
            }
        }
        out
    }

    suspend fun getRevision(ruleId: String, revision: Int): RuleRevisionSnapshot? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT saved_at_ms, payload_json FROM $TABLE_REV WHERE rule_id = ? AND revision = ?",
            arrayOf(ruleId, revision.toString())
        ).use { c ->
            if (!c.moveToFirst()) return@withContext null
            val savedAt = c.getLong(0)
            val payload = c.getString(1)
            val decoded = RuleJsonCodec.decodeAndValidate(payload)
            if (decoded is RuleJsonCodec.DecodeResult.Ok) {
                RuleRevisionSnapshot(ruleId, revision, savedAt, decoded.rule)
            } else null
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
        val existingRev = queryExistingRevision(rule.id)
        if (existingRev != null && !allowUpdateExisting) {
            return@withContext SaveResult.Rejected("Rule '${rule.id}' already exists. Open to edit or duplicate it.")
        }
        val nextRule = if (existingRev != null) {
            rule.copy(revision = existingRev + 1, updatedAtMs = nowMs)
        } else {
            rule.copy(revision = 1, enabled = false, createdAtMs = nowMs, updatedAtMs = nowMs)
        }
        val encoded = RuleJsonCodec.encode(nextRule)
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val stmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE (
                    id, name, direction, enabled, schema_version, revision,
                    created_at_ms, updated_at_ms, payload_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            stmt.bindString(1, nextRule.id)
            stmt.bindString(2, nextRule.name)
            stmt.bindString(3, nextRule.direction.name)
            stmt.bindLong(4, if (nextRule.enabled) 1L else 0L)
            stmt.bindLong(5, nextRule.schemaVersion.toLong())
            stmt.bindLong(6, nextRule.revision.toLong())
            stmt.bindLong(7, nextRule.createdAtMs)
            stmt.bindLong(8, nextRule.updatedAtMs)
            stmt.bindString(9, encoded)
            stmt.executeInsert()
            stmt.close()

            // Immutable revision snapshot (INSERT OR IGNORE guarantees history is never overwritten).
            val revStmt = db.compileStatement(
                "INSERT OR IGNORE INTO $TABLE_REV (rule_id, revision, saved_at_ms, payload_json) VALUES (?, ?, ?, ?)"
            )
            revStmt.bindString(1, nextRule.id)
            revStmt.bindLong(2, nextRule.revision.toLong())
            revStmt.bindLong(3, nowMs)
            revStmt.bindString(4, encoded)
            revStmt.executeInsert()
            revStmt.close()

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        SaveResult.Saved(nextRule)
    }

    suspend fun setRuleEnabled(id: String, enabled: Boolean, nowMs: Long = System.currentTimeMillis()): SaveResult =
        withContext(Dispatchers.IO) {
            val rec = listRules().firstOrNull { it.id == id }?.rule
                ?: return@withContext SaveResult.Rejected("Rule not found")
            if (enabled && rec.activeConditionCount == 0) {
                return@withContext SaveResult.Rejected("Add at least one active condition before enabling monitoring.")
            }
            val updated = rec.copy(enabled = enabled, updatedAtMs = nowMs)
            val encoded = RuleJsonCodec.encode(updated)
            val db = writableDatabase
            db.beginTransactionNonExclusive()
            try {
                db.execSQL(
                    "UPDATE $TABLE SET enabled = ?, updated_at_ms = ?, payload_json = ? WHERE id = ?",
                    arrayOf<Any>(if (enabled) 1 else 0, nowMs, encoded, id)
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            SaveResult.Saved(updated)
        }

    suspend fun duplicateRule(sourceId: String, nowMs: Long = System.currentTimeMillis()): SaveResult =
        withContext(Dispatchers.IO) {
            val src = listRules().firstOrNull { it.id == sourceId }?.rule
                ?: return@withContext SaveResult.Rejected("Cannot duplicate missing or malformed rule.")
            val copy = src.copy(
                id = UUID.randomUUID().toString(),
                name = "${src.name} (Copy)",
                revision = 1,
                enabled = false,
                createdAtMs = nowMs,
                updatedAtMs = nowMs
            )
            saveRule(copy, allowUpdateExisting = false, nowMs = nowMs)
        }

    suspend fun deleteRule(id: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete(TABLE, "id = ?", arrayOf(id)) > 0
    }

    private fun queryExistingRevision(id: String): Int? =
        readableDatabase.rawQuery("SELECT revision FROM $TABLE WHERE id = ?", arrayOf(id))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else null }
}
