package dev.pocketsubstrate

import android.content.Context
import android.util.Base64
import dev.pocketsubstrate.bundles.sha256
import dev.pocketsubstrate.sync.NetworkBridge
import org.json.JSONArray
import org.json.JSONObject

class DirectStudio(private val context: Context) {
    private val contract by lazy {
        context.assets.open("contract.json").bufferedReader().use { JSONObject(it.readText()) }
    }

    suspend fun request(base: String, model: String, prompt: String, previous: JSONObject?): JSONObject {
        val input = JSONObject().put("prompt", prompt).put("previous", previous)
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", contract.getString("instructions")))
            .put(JSONObject().put("role", "user").put("content", input.toString()))
        val schema = JSONObject().put("name", "pocket_app").put("strict", true).put("schema", contract.getJSONObject("schema"))
        val body = JSONObject().put("messages", messages).put("model", model)
            .put("response_format", JSONObject().put("type", "json_schema").put("json_schema", schema))
            .put("max_tokens", 16000).put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        return NetworkBridge.get(context).generate(base, body.toString())
    }

    fun pack(id: String, source: JSONObject): JSONObject {
        fun field(key: String) = source.getString(key).also { require(it.isNotBlank()) { "Missing $key" } }
        val html = field("html")
        require(!Regex("""<script\b|\son\w+\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(html)) { "Unexpected inline script" }
        val backend = field("backend")
        require(Regex("""module\.exports\s*=""").containsMatchIn(backend)) { "Invalid Node backend" }
        val manifest = JSONObject().put("id", id).put("schemaVersion", 1).put("apiVersion", 1)
            .put("name", field("name")).put("description", field("description"))
            .put("frontend", "web/index.html").put("backend", "backend/main.cjs")
            .put("capabilities", source.getJSONArray("capabilities"))
        val page = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="style.css"><script defer src="/__substrate.js"></script><script defer src="app.js"></script></head><body>$html</body></html>"""
        fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val files = JSONObject().put("web/index.html", encode(page.toByteArray()))
            .put("web/style.css", encode(field("css").toByteArray()))
            .put("web/app.js", encode(field("javascript").toByteArray()))
            .put("backend/main.cjs", encode(backend.toByteArray()))
        val bytes = JSONObject().put("manifest", manifest).put("files", files).toString().toByteArray()
        val digest = sha256(bytes)
        return JSONObject().put("protocol", 1).put("type", "publish").put("digest", digest)
            .put("deliveryId", digest).put("payload", encode(bytes))
    }
}
