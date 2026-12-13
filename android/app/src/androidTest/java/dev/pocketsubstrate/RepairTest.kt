package dev.pocketsubstrate

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test

class RepairTest {
    @Test fun repairBrokenCounter() = checkRepair(false)
    @Test fun repairWrongColor() = checkRepair(true)

    private fun checkRepair(visual: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        val base = args.getString("directBase")
        assumeNotNull(base)
        val id = "studio-repair-test"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var task: HostController.Task
            var original = ""
            scenario.onActivity {
                val host = it.controller
                host.configure(base!!, args.getString("model")!!)
                if (host.store.app(id) != null) host.delete(id)
                val source = JSONObject("""{"name":"Counter","description":"Increment by one","html":"<button id='plus'>Plus</button><div id='count'>0</div>","css":"body{color:black}","javascript":"document.querySelector('#plus').onclick=async()=>{document.querySelector('#count').textContent=await substrate.backend.call('increment')}","backend":"let n=0; module.exports={increment(){return n+=2}}","capabilities":[]}""")
                source.put("css", "body{font: bold 60px sans-serif;text-align:center}button{font-size:40px}")
                if (visual) {
                    source.put("name", "Color panel").put("description", "Blue screen")
                        .put("html", "<main id='panel'>Welcome</main>")
                        .put("css", "body{background:red;color:white;text-align:center;font: bold 52px sans-serif}")
                        .put("javascript", "void 0;").put("backend", "module.exports={}")
                }
                val envelope = DirectStudio(it).pack(id, source)
                original = envelope.getString("digest")
                host.store.stage(envelope, "direct-studio")
                host.store.approve(id, emptySet())
                host.store.confirm(id)
                host.refresh()
                val prompt = if (visual) "Assert #panel is visible. In the screenshot verify the background is bright blue."
                    else "Click #plus once and assert #count equals 1. It currently increments by two."
                host.enqueue(host.store.app(id), prompt, "Test & fix")
                task = host.tasks.first()
            }
            val end = System.currentTimeMillis()+120000
            while (task.active && System.currentTimeMillis()<end) Thread.sleep(200)
            scenario.onActivity {
                val app = it.controller.store.app(id)!!
                assertEquals(original, app.active)
                assertEquals(task.output, "Ready", task.status)
                assertTrue(task.output, task.output.contains(if (visual) "Visual check (fail)" else "Observed 2"))
                assertTrue(task.output, task.output.contains("Visual check (pass)"))
                assertTrue(task.output, task.output.contains("Retest passed"))
                assertNotNull(app.pending)
                assertEquals(task.revision, app.pending)
                it.controller.delete(id)
            }
        }
    }
}
