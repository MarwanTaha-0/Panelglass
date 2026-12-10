package com.smnexstudio.panelglass.feature.studio.cover

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/** One cover AniList offers for a title: the entry it belongs to, its name there, and the image. */
data class CoverCandidate(val id: Int, val title: String, val url: String)

/**
 * The three web covers the cover screen offers, from AniList's public GraphQL API (no key).
 *
 * Two things it has to survive: their rate limit, which answers 429 when the app asks too often (one retry, then an
 * empty list rather than a stall), and a title that matches several entries - which is why the answer keeps the entry's
 * own name beside every cover instead of picking the first result and calling it his series.
 */
@Singleton
class AniListCovers @Inject constructor(
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    /** Up to [limit] covers for [title]; empty when AniList has no answer, is rate limiting, or is unreachable. */
    suspend fun search(title: String, limit: Int = 3): List<CoverCandidate> = withContext(Dispatchers.IO) {
        val query = """
            query (${'$'}search: String) {
              Page(perPage: 6) {
                media(search: ${'$'}search, type: MANGA, sort: SEARCH_MATCH) {
                  id
                  title { romaji english native }
                  coverImage { large extraLarge }
                }
              }
            }
        """.trimIndent()
        val payload = buildJsonObject {
            put("query", JsonPrimitive(query))
            putJsonObject("variables") { put("search", JsonPrimitive(title)) }
        }.toString()
        val request = Request.Builder()
            .url(ENDPOINT)
            .post(payload.toRequestBody(JSON_TYPE))
            .build()
        var answer = runCatching { client.newCall(request).execute() }.getOrNull()
        if (answer?.code == 429) {
            answer.close()
            delay(RATE_LIMIT_WAIT_MS)
            answer = runCatching { client.newCall(request).execute() }.getOrNull()
        }
        answer?.use { response ->
            if (!response.isSuccessful) return@withContext emptyList()
            parse(response.body?.string().orEmpty()).take(limit)
        } ?: emptyList()
    }

    /** The covers in an AniList answer, in their order, keeping each entry's name so a doubtful match is visible. */
    internal fun parse(body: String): List<CoverCandidate> = runCatching {
        val media = json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
            ?.get("Page")?.jsonObject?.get("media")?.jsonArray ?: return emptyList()
        media.mapNotNull { entry ->
            val obj = entry.jsonObject
            val id = obj.text("id")?.toIntOrNull() ?: return@mapNotNull null
            val titles = obj["title"]?.jsonObject
            val name = titles?.text("english") ?: titles?.text("romaji") ?: titles?.text("native").orEmpty()
            val cover = obj["coverImage"]?.jsonObject
            val url = cover?.text("extraLarge") ?: cover?.text("large") ?: return@mapNotNull null
            CoverCandidate(id, name, url)
        }
    }.getOrDefault(emptyList())

    private companion object {
        const val ENDPOINT = "https://graphql.anilist.co"
        const val RATE_LIMIT_WAIT_MS = 1_000L
        val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/** A field's text, or null when it is missing, null, or blank: AniList writes null for a name it does not have. */
private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
