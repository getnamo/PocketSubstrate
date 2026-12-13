package dev.pocketsubstrate

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.compose.runtime.*
import dev.pocketsubstrate.bundles.*
import dev.pocketsubstrate.runtime.AppRuntime
import dev.pocketsubstrate.sync.PublisherClient
import kotlinx.coroutines.*
import org.json.JSONObject

class HostController(private val activity: MainActivity) {
    val store = BundleStore(activity)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var apps by mutableStateOf(store.apps()); private set
    var bans by mutableStateOf(store.bans()); private set
    var notice by mutableStateOf(""); private set
    var connection by mutableStateOf("No publisher paired"); private set
    var runtimeStatus by mutableStateOf(""); private set
    var runtime by mutableStateOf<AppRuntime?>(null); private set
    var runningId by mutableStateOf<String?>(null); private set
    var logs by mutableStateOf(listOf<String>()); private set
    var paired by mutableStateOf(store.setting("pairing") != null); private set
    var shareDiagnostics by mutableStateOf(store.setting("shareDiagnostics") == "true"); private set
    var foreground = false; private set
    private var runtimeGeneration = 0
    private var liveSession = false
    private val direct = DirectStudio(activity)
    var endpoint by mutableStateOf(store.setting("endpoint").orEmpty()); private set
    var model by mutableStateOf(store.setting("model").orEmpty()); private set
    class Task(val id: String, val title: String, val prompt: String, val kind: String) {
        var status by mutableStateOf("Queued")
        var output by mutableStateOf("")
        var revision by mutableStateOf<String?>(null)
        val waiting get() = status == "Queued" || status == "Awaiting review"
        val active get() = waiting || status == "Streaming"
    }
    val tasks = mutableStateListOf<Task>()
    private var worker: Job? = null
    private var current: Task? = null
    private var generation: Job? = null
    var unread by mutableIntStateOf(0)
    val pendingCount get() = tasks.count { it.active }
    fun clearNotice() { notice = "" }
    private fun state(value: String) = JSONObject().put("state", value)
    var studio by mutableStateOf(if (endpoint.isEmpty()) null else state("idle")); private set

    fun configure(base: String, name: String) {
        tasks.filter { it.active }.forEach { it.status = "Cancelled" }
        generation?.cancel()
        publisher.stop()
        endpoint = base.trim().trimEnd('/')
        model = name.trim()
        store.setSetting("endpoint", endpoint)
        store.setSetting("model", model)
        studio = if (endpoint.isEmpty()) null else state("idle")
        notice = ""
        if (endpoint.isEmpty() && foreground) publisher.start()
    }
    fun generate(prompt: String, edit: String?) {
        if (!foreground || studio == null || prompt.isBlank() || prompt.length > 2000) return
        if (endpoint.isEmpty()) return publisher.generate(prompt.trim(), edit)
        if (edit != null) {
            val app = store.app(edit) ?: return
            enqueue(app, prompt, "Edit")
        } else enqueue(null, prompt, "Create")
    }
    fun enqueue(app: AppRecord?, prompt: String, kind: String) {
        if (endpoint.isEmpty()) return
        val task = Task(app?.id ?: "studio-" + java.util.UUID.randomUUID(), app?.name ?: "New app", prompt.trim(), kind)
        tasks.add(0, task)
        tasks.filterNot { it.active }.drop(30).forEach { tasks.remove(it) }
        pump()
    }
    fun cancel(task: Task) {
        if (task == current) generation?.cancel() else if (task.waiting) task.status = "Cancelled"
    }
    fun cancelGeneration() {
        if (endpoint.isEmpty()) publisher.cancelGeneration() else current?.let(::cancel)
    }
    private fun pump() {
        if (worker?.isCompleted == false || endpoint.isEmpty()) return
        worker = scope.launch(start = CoroutineStart.LAZY) {
            while (isActive) {
                val task = tasks.asReversed().firstOrNull {
                    if (!it.waiting) false
                    else if (it.kind != "Ask" && (store.app(it.id)?.pending != null || (runningId == it.id && !runtimeStatus.startsWith("Running")))) {
                        it.status = "Awaiting review"
                        false
                    } else true
                } ?: break
                current = task
                generation = launch { process(task) }
                generation!!.join()
                current = null
            }
        }
        worker!!.start()
    }
    private suspend fun process(task: Task) {
        task.status = "Streaming"
        val ask = task.kind == "Ask"
        val create = task.kind == "Create"
        if (create) studio = state("generating")
        try {
            val app = if (create) null else checkNotNull(store.app(task.id)) { "App removed" }
            val source = app?.let { direct.source(store, it.id, checkNotNull(it.active)) }
            val result = if (task.kind == "Camera") {
                checkNotNull(source).getJSONArray("capabilities").put(JSONObject().put("name", "camera")
                    .put("reason", "Allow this app to use live camera video while open."))
                source
            } else direct.request(endpoint, model, task.prompt, source, ask) { chunk ->
                scope.launch {
                    if (task.status == "Streaming") task.output = (task.output + chunk).takeLast(6000)
                }
            }
            if (ask) {
                task.output = result.getString("answer")
                task.status = "Answered"
            } else {
                val envelope = direct.pack(task.id, result)
                val staged = if (app == null) store.stage(envelope, "direct-studio") else store.stageStudioEdit(app, envelope)
                task.revision = staged.pending
                task.status = if (staged.pending == null) "Unchanged" else "Ready"
                task.output = staged.name
                if (create) studio = state("sent").put("appId", staged.id).put("name", staged.name)
                refresh()
                if (staged.pending != null) notifyReady(staged)
            }
        } catch (e: CancellationException) {
            task.status = "Cancelled"
            task.output = ""
            if (create && endpoint.isNotEmpty()) studio = state("idle")
            return
        } catch (e: Exception) {
            task.status = "Failed"
            task.output = e.message?.take(180) ?: "Request failed"
            if (create) studio = state("failed").put("detail", task.output)
        }
        unread++
        val summary = if (task.revision != null) task.output + " ready to review" else task.title + " · " + task.status
        if (foreground) android.widget.Toast.makeText(activity, summary, android.widget.Toast.LENGTH_SHORT).show()
        if (task.revision == null) notifyActivity(summary)
    }
    private fun notifyActivity(summary: String) {
        val intent = Intent(activity, MainActivity::class.java).putExtra("activityFeed", true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(activity, 42, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(activity, "ready").setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(summary).setContentText("Open Studio activity").setContentIntent(pending).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(activity).notify(42, notification) }
    }
    private val publisher = PublisherClient(activity, store, { envelope, owner ->
        val app = store.stage(envelope, owner)
        scope.launch { onStaged(app) }
    }, { state -> scope.launch { if (endpoint.isEmpty()) studio = state } }, { text -> scope.launch { connection = text } })
    init {
        if (store.recoverIncomplete()) notice = "An interrupted activation was returned to review."
        refresh()
        activity.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("ready", "Apps ready for review", NotificationManager.IMPORTANCE_DEFAULT))
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    for (name in listOf("touch-game", "field-marker")) if (store.app("sample-$name") == null) {
                        val json = activity.assets.open("examples/$name.psub").bufferedReader().use { JSONObject(it.readText()) }
                        store.stage(json, "bundled-examples")
                    }
                }
                refresh()
            } catch (e: Exception) { notice = "Example import: ${e.message}" }
        }
    }
    fun refresh() {
        apps = store.apps()
        bans = store.bans()
        tasks.filter { it.status == "Ready" }.forEach { task ->
            val record = apps.find { it.id == task.id }
            if (record?.pending != task.revision) task.status = if (record?.active == task.revision) "Installed" else "Closed"
        }
        if (tasks.any { it.waiting }) pump()
    }
    private fun onStaged(staged: AppRecord) {
        val app = store.app(staged.id) ?: return
        if (app.pending != staged.pending) return
        val previousPending = apps.find { it.id == app.id }?.pending
        refresh()
        val pending = app.pending ?: return
        if (previousPending == pending) return
        val capabilities = store.manifest(app.id, pending).capabilities
        val mayReload = !app.id.startsWith("studio-") && foreground && liveSession && runningId == app.id && app.liveEdit && capabilities.all { it.scope in app.grants && it.name !in store.bans() }
        if (mayReload) approve(app.id, app.grants.intersect(capabilities.map { it.scope }.toSet()), pending)
        else { notice = "${app.name} is ready to inspect."; publisher.report("review-required", app.id, pending); notifyReady(app) }
    }
    fun pair(link: String) { scope.launch { try { publisher.pair(link); publisher.stop(); paired = true; if (foreground) publisher.start(); notice = "Publisher paired." } catch (e: Exception) { notice = e.message ?: "Pairing failed" } } }
    fun unpair() { publisher.stop(); store.setSetting("pairing", null); paired = false; liveSession = false; connection = "No publisher paired" }
    fun diagnostics(enabled: Boolean) { shareDiagnostics = enabled; store.setSetting("shareDiagnostics", enabled.toString()) }
    fun importBundle(text: String) { scope.launch { try { val app = withContext(Dispatchers.IO) { require(text.length <= 12 * 1024 * 1024 + 4096); store.stage(JSONObject(text), "local-import") }; onStaged(app) } catch (e: Exception) { notice = "Import rejected: ${e.message}" } } }
    fun approve(id: String, grants: Set<String>, expectedRevision: String? = null) {
        try { store.approve(id, grants, expectedRevision); stopRuntime(); refresh(); launch(id, true) } catch (e: Exception) { notice = e.message ?: "Activation failed" }
    }
    fun discard(id: String) { store.discard(id); refresh() }
    fun launch(id: String, allowLive: Boolean = true) {
        stopRuntime()
        val app = store.app(id) ?: return
        val revision = app.active ?: return
        runningId = id; liveSession = allowLive && app.liveEdit
        if (!foreground) return
        val version = ++runtimeGeneration
        runtimeStatus = "Starting…"
        try {
            val instance = AppRuntime(activity, store, id, revision,
                { if (version == runtimeGeneration) runtimeStatus = it },
                { if (version == runtimeGeneration) { store.confirm(id); publisher.report("running", id, revision); refresh() } },
                { error -> if (version == runtimeGeneration) {
                    runtime = null; runningId = null; liveSession = false; notice = "${app.name}: $error"
                    store.recoverIncomplete(); refresh(); publisher.report("failed", id, revision)
                } },
                { line -> if (version == runtimeGeneration) { logs = (logs + line).takeLast(40); publisher.diagnostic(id, line) } })
            runtime = instance; instance.start()
        } catch (e: Exception) { stopRuntime(); store.recoverIncomplete(); runningId = null; notice = e.message ?: "Runtime unavailable"; refresh() }
    }
    fun exitApp() { stopRuntime(); runningId = null; liveSession = false; store.recoverIncomplete(); refresh() }
    fun rollback(id: String) { try { store.rollback(id); stopRuntime(); refresh(); launch(id) } catch (e: Exception) { notice = e.message ?: "Rollback unavailable" } }
    fun setGrants(id: String, grants: Set<String>) { val wasRunning = runningId == id; if (wasRunning) stopRuntime(); store.setGrants(id, grants); refresh(); if (wasRunning) launch(id) }
    fun setBan(name: String, blocked: Boolean) { val resume = runningId; stopRuntime(); store.setBan(name, blocked); refresh(); if (resume != null) launch(resume) }
    fun setLive(id: String, enabled: Boolean) { store.setLiveEdit(id, enabled); if (runningId == id) liveSession = enabled; refresh() }
    fun delete(id: String) { if (runningId == id) exitApp(); android.webkit.WebStorage.getInstance().deleteOrigin("https://$id.substrate.invalid"); store.delete(id); refresh() }
    fun resume() { foreground = true; if (endpoint.isEmpty()) publisher.start(); val id = runningId; if (id != null) launch(id, false) }
    fun pause() { foreground = false; stopRuntime(); liveSession = false; publisher.stop(); store.recoverIncomplete(); refresh() }
    fun close() { scope.cancel(); pause(); publisher.close(); scope.cancel() }
    private fun stopRuntime() { runtimeGeneration++; val old = runtime; runtime = null; old?.close() }
    private fun notifyReady(app: AppRecord) {
        if (!NotificationManagerCompat.from(activity).areNotificationsEnabled()) return
        val intent = Intent(activity, MainActivity::class.java).putExtra("review", app.id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(activity, app.id.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(activity, "ready").setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("${app.name} is ready").setContentText("Inspect the app and choose permissions before launch.").setContentIntent(pending).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(activity).notify(app.id.hashCode(), notification) }
    }
}
