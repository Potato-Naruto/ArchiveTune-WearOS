/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import moe.rukamori.archivetune.desktop.account.DesktopSettings
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Where one romanization request goes. A blank [endpoint] means OpenRouter. */
data class AiLyricsConfig(
    val endpoint: String,
    val apiKey: String,
    val model: String,
) {
    val isUsable: Boolean get() = apiKey.isNotBlank() && model.isNotBlank()

    companion object {
        fun fromSettings(settings: DesktopSettings): AiLyricsConfig =
            AiLyricsConfig(
                endpoint = settings.aiBaseUrl.trim(),
                apiKey = settings.aiApiKey.trim(),
                model = settings.aiModel.trim(),
            )
    }
}

/**
 * Romanizes lyric lines with an OpenAI-compatible chat endpoint.
 *
 * The same prompt the phone's `AiTextService.romanizeLines` uses, because a line read on the phone
 * and on the desktop should be spelled the same way. Kept on the JDK's HTTP client rather than
 * adding ktor to this module: one POST and a JSON reply do not need a client stack.
 */
object DesktopLyricsAi {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val client by lazy {
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build()
    }

    private const val SYSTEM_PROMPT =
        "You are an expert lyrics romanisation (transliteration) assistant.\n" +
            "Transliterate each input string into the Latin alphabet exactly as it is sung.\n" +
            "DO NOT TRANSLATE. Never convey meaning — only how the words sound.\n" +
            "Use the standard scheme for the script: Hepburn for Japanese, Revised Romanization\n" +
            "for Korean, Hanyu Pinyin without tone marks for Chinese, IAST-style for Devanagari,\n" +
            "and the common romanisation otherwise.\n" +
            "Keep the original word order, punctuation and casing style.\n" +
            "If a line is already written in the Latin alphabet, return it unchanged.\n" +
            "Do not add timestamps, IDs, XML, markdown, explanations, or extra lines.\n" +
            "Return only a JSON array of strings with exactly the same number of items, in the\n" +
            "same order as the input."

    /**
     * One request for the whole lyric sheet, not one per line: the lines are timed against the
     * song, so a request that loses or reorders one would put the wrong words on the beat.
     */
    suspend fun romanize(
        config: AiLyricsConfig,
        lines: List<String>,
    ): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(config.isUsable) { "Add an AI model and API key in Settings > Lyrics AI" }
                val body =
                    buildJsonObject {
                        put("model", config.model)
                        put("temperature", 0.0)
                        put(
                            "messages",
                            buildJsonArray {
                                addJsonObject {
                                    put("role", "system")
                                    put("content", SYSTEM_PROMPT)
                                }
                                addJsonObject {
                                    put("role", "user")
                                    put("content", json.encodeToString(ListSerializer(String.serializer()), lines))
                                }
                            },
                        )
                    }
                val request =
                    HttpRequest
                        .newBuilder(URI.create(completionEndpoint(config.endpoint)))
                        .timeout(Duration.ofSeconds(90))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer ${config.apiKey}")
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                        .build()
                val response = client.send(request, HttpResponse.BodyHandlers.ofString())
                if (response.statusCode() !in 200..299) {
                    error("AI endpoint returned HTTP ${response.statusCode()}")
                }
                val content =
                    json.parseToJsonElement(response.body())
                        .jsonObject["choices"]
                        ?.jsonArray
                        ?.firstOrNull()
                        ?.jsonObject
                        ?.get("message")
                        ?.jsonObject
                        ?.get("content")
                        ?.jsonPrimitive
                        ?.content
                        ?: error("AI endpoint returned no text")
                val parsed = parseRomanizedArray(content)
                require(parsed.size == lines.size) {
                    "AI changed the line count (${parsed.size} for ${lines.size})"
                }
                parsed
            }
        }

    /** Mirrors the phone's endpoint heuristics, so a custom base URL behaves the same way. */
    private fun completionEndpoint(baseUrl: String): String {
        val value = baseUrl.trim().trimEnd('/')
        return when {
            value.isBlank() -> "https://openrouter.ai/api/v1/chat/completions"
            value.endsWith("/chat/completions") -> value
            value.endsWith("/v1") -> "$value/chat/completions"
            else -> "$value/v1/chat/completions"
        }
    }

    /**
     * A JSON array out of a chat reply that may be fenced or padded with a sentence.
     *
     * Local models routinely answer ```json […] ``` even when asked for bare JSON, and refusing
     * those would make the toggle look broken on the setups most likely to be used offline.
     */
    internal fun parseRomanizedArray(content: String): List<String> {
        val start = content.indexOf('[')
        val end = content.lastIndexOf(']')
        require(start >= 0 && end > start) { "AI reply was not a JSON array" }
        return json.decodeFromString(ListSerializer(String.serializer()), content.substring(start, end + 1))
    }
}
