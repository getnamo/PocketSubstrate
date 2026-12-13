package dev.pocketsubstrate.ipc

import java.net.URI

object StudioEndpoint {
    fun valid(base: String, authenticated: Boolean): Boolean {
        val url = runCatching { URI(base) }.getOrNull() ?: return false
        val host = url.host ?: return false
        if (url.rawAuthority.endsWith(":") || url.rawUserInfo != null || url.rawQuery != null ||
            url.rawFragment != null || url.rawPath != "/v1" || url.port != -1 && url.port !in 1..65535) return false
        if (url.scheme == "https") return true
        if (url.scheme != "http" || authenticated) return false
        val parts = host.split('.')
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.size != 4 || octets.any { it !in 0..255 } || octets.joinToString(".") != host) return false
        return octets[0] == 10 || octets[0] == 192 && octets[1] == 168 ||
            octets[0] == 172 && octets[1] in 16..31
    }

    fun validKey(value: String) = value.length <= 4096 && value.all { it.code in 33..126 }
}
