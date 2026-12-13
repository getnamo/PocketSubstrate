package dev.pocketsubstrate

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class PublisherE2eTest {
    private fun await(condition: () -> Boolean) { val deadline = System.currentTimeMillis() + 25000; while (!condition()) { if (System.currentTimeMillis() > deadline) fail("E2E condition timed out"); Thread.sleep(100) } }
    private fun studioRoundTrip(link: String, model: String? = null) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.controller.unpair()
                it.controller.configure(if (model == null) "" else link, model.orEmpty())
                if (model == null) it.controller.pair(link)
            }
            await { var ready = false; scenario.onActivity { ready = it.controller.studio != null }; ready }
            var id = ""
            for (expected in listOf(42, 43)) {
                scenario.onActivity { it.controller.generate(
                    "Make a tiny app named Answer. Export module.exports = { async answer() { return $expected } }. " +
                    "On load call substrate.backend.call('answer') and display the result in a div with id result. No permissions. Keep it minimal.",
                    id.ifEmpty { null }) }
                val deadline = System.currentTimeMillis() + 190000
                while (true) {
                    var received = false
                    scenario.onActivity {
                        val host = it.controller
                        val state = host.studio
                        assertNotEquals(state?.optString("detail"), "failed", state?.optString("state"))
                        val appId = state?.optString("appId").orEmpty()
                        val pending = host.store.app(appId)?.pending
                        if (pending != null && state?.optString("state") == "sent") {
                            if (id.isNotEmpty()) assertEquals(id, appId)
                            id = appId
                            host.approve(id, emptySet(), pending)
                            received = true
                        }
                    }
                    if (received) break
                    assertTrue("Delivery timeout", System.currentTimeMillis() < deadline)
                    Thread.sleep(200)
                }
                await { var ready = false; scenario.onActivity { ready = it.controller.runtimeStatus.startsWith("Running") }; ready }
                await {
                    val value = CompletableFuture<String>()
                    scenario.onActivity { it.controller.runtime!!.webView.evaluateJavascript("document.getElementById('result')?.textContent") { text -> value.complete(text) } }
                    value.get(5, TimeUnit.SECONDS).contains(expected.toString())
                }
                scenario.onActivity { it.controller.runtime!!.webView.evaluateJavascript("substrate.backend.call('answer').then(x => window.__answer = x)", null) }
                await {
                    val value = CompletableFuture<String>()
                    scenario.onActivity { it.controller.runtime!!.webView.evaluateJavascript("window.__answer") { text -> value.complete(text) } }
                    value.get(5, TimeUnit.SECONDS) == expected.toString()
                }
                scenario.onActivity { it.controller.exitApp() }
            }
            if (model != null) {
                scenario.onActivity {
                    val host = it.controller
                    val app = host.store.app(id)!!
                    host.enqueue(app, "Change the answer to 44", "Edit")
                    host.enqueue(app, "Change the answer to 45", "Edit")
                    host.enqueue(app, "Which method returns the number?", "Ask")
                    host.enqueue(app, "Cancel me", "Ask")
                    host.cancel(host.tasks.first())
                    assertEquals("Cancelled", host.tasks.first().status)
                }
                // Destroy the UI while WorkManager finishes an edit and a question.
                scenario.moveToState(Lifecycle.State.DESTROYED)
                await {
                    var done = false
                    val instrumentation = InstrumentationRegistry.getInstrumentation()
                    instrumentation.runOnMainSync {
                        val host = HostController.get(instrumentation.targetContext)
                        assertFalse(host.foreground)
                        val jobs = host.tasks
                        done = jobs[1].status == "Answered" && jobs[2].status == "Awaiting review" && jobs[3].status == "Ready"
                    }
                    done
                }
                ActivityScenario.launch(MainActivity::class.java).use { reopened ->
                reopened.onActivity { it.controller.discard(id) }
                await {
                    var ready = false
                    reopened.onActivity { ready = it.controller.tasks[2].status == "Ready" }
                    ready
                }
                reopened.onActivity { assertNotNull(it.controller.store.app(id)?.previous) }
                }
                return
            }
            scenario.onActivity { assertNotNull(it.controller.store.app(id)?.previous); it.controller.unpair() }
        }
    }
    @Test fun publisherRoundTrip() {
        val args = InstrumentationRegistry.getArguments()
        args.getString("directBase")?.let { return studioRoundTrip(it, args.getString("model")!!) }
        val link = args.getString("pairingLink"); assumeNotNull(link)
        if (args.getString("studio") == "true") return studioRoundTrip(link!!)
        val first = args.getString("firstRevision")!!; val second = args.getString("secondRevision")!!; val third = args.getString("thirdRevision")!!
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val host = activity.controller
                host.exitApp(); host.unpair(); host.configure("", "")
                if (host.store.app("e2e-game") != null) host.delete("e2e-game")
                host.pair(link!!)
            }
            await { var found = false; scenario.onActivity { found = it.controller.store.app("e2e-game")?.pending == first }; found }
            scenario.onActivity { it.controller.setLive("e2e-game", true); it.controller.approve("e2e-game", setOf("storage", "haptics", "motion")) }
            await { var found = false; scenario.onActivity { val app = it.controller.store.app("e2e-game"); found = app?.active == second && app.pending == third && it.controller.runtimeStatus.startsWith("Running") }; found }
            scenario.onActivity {
                val app = it.controller.store.app("e2e-game")!!
                assertFalse(app.grants.contains("location"))
                assertEquals(first, app.previous)
                it.controller.rollback(app.id)
            }
            await { var ready = false; scenario.onActivity { ready = it.controller.runtimeStatus.startsWith("Running") && it.controller.store.app("e2e-game")?.active == first }; ready }
            val result = CompletableFuture<String>()
            scenario.onActivity { it.controller.runtime!!.webView.evaluateJavascript("substrate.backend.call('state').then(value=>window.__state=value)", null) }
            await {
                val value = CompletableFuture<String>()
                scenario.onActivity { it.controller.runtime!!.webView.evaluateJavascript("JSON.stringify(window.__state || null)") { text -> value.complete(text) } }
                val raw = value.get(5, TimeUnit.SECONDS)
                if (raw != "\"null\"") { result.complete(raw); true } else false
            }
            val state = JSONObject(JSONTokener(result.get()).nextValue() as String)
            assertEquals(10, state.getInt("pointsPerTap"))
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.onActivity { assertNull(it.controller.runtime) }
            scenario.moveToState(Lifecycle.State.RESUMED)
            await { var ready = false; scenario.onActivity { ready = it.controller.runtimeStatus.startsWith("Running") && it.controller.runtime != null }; ready }
            scenario.recreate()
            scenario.onActivity { assertEquals(first, it.controller.store.app("e2e-game")?.active); assertEquals(third, it.controller.store.app("e2e-game")?.pending); it.controller.unpair() }
        }
    }
}
