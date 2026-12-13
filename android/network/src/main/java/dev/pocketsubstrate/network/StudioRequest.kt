package dev.pocketsubstrate.network

import dev.pocketsubstrate.ipc.StudioEndpoint
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal fun studioRequest(base: String, body: String, apiKey: String): Request {
    require(StudioEndpoint.valid(base, apiKey.isNotEmpty())) { "Use HTTPS or a keyless private LAN endpoint ending in /v1" }
    require(StudioEndpoint.validKey(apiKey)) { "Invalid API key format" }
    return Request.Builder().url("$base/chat/completions".toHttpUrl())
        .apply { if (apiKey.isNotEmpty()) header("Authorization", "Bearer $apiKey") }
        .post(body.toRequestBody("application/json".toMediaType())).build()
}
