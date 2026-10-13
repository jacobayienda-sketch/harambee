package com.harambee.tracker.sync

import com.harambee.tracker.data.CreateSharedResponse
import com.harambee.tracker.data.JoinResponse
import com.harambee.tracker.data.RemoteCampaignInfo
import com.harambee.tracker.data.SyncRequest
import com.harambee.tracker.data.SyncResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ShareException(message: String) : IOException(message)

/** Talks to the sharing server (see server/README.md). */
class ShareClient(private val server: String) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val base = server.trim().trimEnd('/')

    @Serializable private data class CreateBody(val campaign: RemoteCampaignInfo)
    @Serializable private data class JoinBody(val id: String, val key: String)

    suspend fun create(info: RemoteCampaignInfo): CreateSharedResponse =
        json.decodeFromString(post("/api/campaigns", json.encodeToString(CreateBody.serializer(), CreateBody(info)), null))

    suspend fun join(id: String, key: String): JoinResponse =
        json.decodeFromString(post("/api/join", json.encodeToString(JoinBody.serializer(), JoinBody(id, key)), null))

    suspend fun sync(id: String, key: String, request: SyncRequest): SyncResponse =
        json.decodeFromString(post("/api/campaigns/$id/sync", json.encodeToString(SyncRequest.serializer(), request), key))

    fun publicLink(publicId: String) = "$base/c/$publicId"

    private suspend fun post(path: String, body: String, key: String?): String = withContext(Dispatchers.IO) {
        if (!base.startsWith("https://") && !base.startsWith("http://")) throw ShareException("Set the sharing server address in Settings first")
        val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("content-type", "application/json")
            if (key != null) setRequestProperty("authorization", "Bearer $key")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            when {
                code in 200..299 -> text
                code == 403 -> throw ShareException("The team code or key is not valid")
                else -> throw ShareException(Regex("\"error\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: "Sharing server error ($code)")
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /** Team code: "<server>#<id>.<key>" (or just "<id>.<key>" when the server is already set). */
        fun teamCode(server: String, id: String, key: String) = "${server.trim().trimEnd('/')}#$id.$key"

        data class ParsedCode(val server: String?, val id: String, val key: String)

        fun parseCode(code: String): ParsedCode? {
            val trimmed = code.trim()
            val server = trimmed.substringBefore('#', "").ifBlank { null }
            val rest = trimmed.substringAfter('#')
            val id = rest.substringBefore('.')
            val key = rest.substringAfter('.', "")
            if (!Regex("[0-9a-f]{16}").matches(id) || !Regex("[at]_[0-9a-f]{32}").matches(key)) return null
            return ParsedCode(server, id, key)
        }
    }
}
