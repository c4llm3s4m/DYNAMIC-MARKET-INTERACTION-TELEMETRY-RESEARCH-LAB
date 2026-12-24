package com.siam.dmiatrl.rule

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Strict round-trip JSON codec for the canonical [ResearchRule].
 *
 * `ignoreUnknownKeys = false` guarantees unknown fields or conditions are rejected with
 * actionable errors instead of being silently discarded.
 */
object RuleJsonCodec {

    private val strictJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = false
        explicitNulls = false
    }

    sealed interface DecodeResult {
        data class Ok(val rule: ResearchRule) : DecodeResult
        data class Error(val issues: List<RuleValidationIssue>) : DecodeResult
    }

    fun encode(rule: ResearchRule): String = strictJson.encodeToString(rule)

    fun decodeAndValidate(rawJson: String): DecodeResult {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return DecodeResult.Error(listOf(RuleValidationIssue("root", "JSON input is empty")))
        }
        val parsed = try {
            strictJson.decodeFromString<ResearchRule>(trimmed)
        } catch (e: SerializationException) {
            return DecodeResult.Error(
                listOf(RuleValidationIssue("json", e.message?.lineSequence()?.firstOrNull() ?: "Invalid JSON structure"))
            )
        } catch (e: IllegalArgumentException) {
            return DecodeResult.Error(
                listOf(RuleValidationIssue("json", e.message ?: "Invalid JSON argument"))
            )
        }
        val validation = RuleValidator.validate(parsed)
        return if (validation.isValid) {
            DecodeResult.Ok(parsed)
        } else {
            DecodeResult.Error(validation.issues)
        }
    }
}
