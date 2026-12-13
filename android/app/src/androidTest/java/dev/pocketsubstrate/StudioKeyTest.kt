package dev.pocketsubstrate

import org.junit.Assert.*
import org.junit.Test
import androidx.test.core.app.ActivityScenario

class StudioKeyTest {
    @Test fun settingsRetainReplaceAndRemoveKeys() {
        val args = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue(args.getString("disposableProfile") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                val host = it.controller
                val originalBase = host.endpoint
                val originalModel = host.model
                org.junit.Assume.assumeTrue(!host.hasStudioKey && host.pendingCount == 0)
                val base = "https://model.example/v1"
                fun saved() = dev.pocketsubstrate.bundles.BundleStore(it).setting("studioKey")
                try {
                    host.configure(base, "example", "first")
                    host.configure(base, "another")
                    assertEquals("first", StudioKey.decrypt(base, saved()!!))
                    host.configure(base, "another", "second")
                    assertEquals("second", StudioKey.decrypt(base, saved()!!))
                    host.configure(base, "another", "")
                    assertNull(saved())
                    host.configure(base, "another", "third")
                    host.configure("https://other.example/v1", "another")
                    assertNull(saved())
                    host.configure(base, "example", "fourth")
                    host.configure("", "")
                    assertNull(saved())
                } finally {
                    host.configure(originalBase, originalModel)
                }
            }
        }
    }

    @Test fun encryptedKeyIsRandomizedAndBoundToEndpoint() {
        val base = "https://model.example/v1"
        val token = java.util.UUID.randomUUID().toString()
        val encrypted = StudioKey.encrypt(base, token)
        assertFalse(encrypted.contains(token))
        assertNotEquals(encrypted, StudioKey.encrypt(base, token))
        assertEquals(token, StudioKey.decrypt(base, encrypted))
        assertThrows(IllegalStateException::class.java) { StudioKey.decrypt("https://other.example/v1", encrypted) }
    }
}
