package dev.pocketsubstrate.network

import org.junit.Assert.*
import org.junit.Test

class StudioRequestTest {
    @Test fun keyIsOnlyInBearerHeader() {
        val request = studioRequest("https://model.example/v1", "{}", "test-token")
        assertEquals("https://model.example/v1/chat/completions", request.url.toString())
        assertEquals("Bearer test-token", request.header("Authorization"))
        assertEquals("{}", okio.Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
    }

    @Test fun keylessLanStillWorks() {
        for (url in listOf("http://192.168.0.1:8080/v1", "http://172.16.0.1/v1", "https://model.example/v1")) {
            assertNull(studioRequest(url, "{}", "").header("Authorization"))
        }
    }

    @Test fun rejectInsecureOrAmbiguousDestinationsAndHeaderInjection() {
        for (url in listOf("http://model.example/v1", "http://172.32.0.1/v1", "https://user@model.example/v1",
            "https://model.example/v1?key=value", "https://model.example/v1#fragment", "https://model.example/v1/../v1")) {
            assertThrows(IllegalArgumentException::class.java) { studioRequest(url, "{}", "") }
        }
        assertThrows(IllegalArgumentException::class.java) { studioRequest("http://192.168.0.1/v1", "{}", "test-token") }
        assertThrows(IllegalArgumentException::class.java) { studioRequest("https://model.example/v1", "{}", "x\r\nX: y") }
    }
}
