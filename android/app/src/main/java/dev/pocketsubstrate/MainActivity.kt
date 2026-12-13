package dev.pocketsubstrate

import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.shape.RoundedCornerShape
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import org.json.JSONTokener
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.pocketsubstrate.bundles.*
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    lateinit var controller: HostController; private set
    private var feed by mutableStateOf(false)
    private var reviewRequest by mutableStateOf<String?>(null)
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val scanner = registerForActivityResult(ScanContract()) { result -> result.contents?.let { controller.pair(it) } }
    private val importer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) uiScope.launch {
            val text = withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                    val buffer = CharArray(8192); val result = StringBuilder()
                    while (true) { val count = reader.read(buffer); if (count < 0) break; if (result.length + count > 12 * 1024 * 1024 + 4096) return@use "{}"; result.append(buffer, 0, count) }
                    result.toString()
                }
            }
            text?.let(controller::importBundle)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = HostController.get(this)
        controller.attach(this)
        reviewRequest = intent.getStringExtra("review")
        setContent {
            MaterialTheme(colorScheme = pocketColors) { HostScreen(controller) }
        }
    }
    override fun onStart() { super.onStart(); controller.resume() }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("activityFeed")) { feed=true; return }
        if (!intent.hasExtra("review")) return
        controller.exitApp()
        reviewRequest = intent.getStringExtra("review")
    }
    override fun onStop() { controller.pause(); super.onStop() }
    override fun onDestroy() { controller.detach(this); uiScope.cancel(); super.onDestroy() }
    @Composable private fun HostScreen(host: HostController) {
        var base by remember { mutableStateOf(host.endpoint) }
        var model by remember { mutableStateOf(host.model) }
        var search by remember { mutableStateOf("") }
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        var prompt by remember { mutableStateOf("") }
        var edit by remember { mutableStateOf<String?>(null) }
        var tab by remember { mutableStateOf(if (intent.hasExtra("review") || intent.hasExtra("activityFeed")) "Activity" else "Apps") }
        var review by remember { mutableStateOf<String?>(intent.getStringExtra("review")) }
        var permissionsFor by remember { mutableStateOf<String?>(null) }
        var editing by remember { mutableStateOf<AppRecord?>(null) }
        var selecting by remember(host.runtime) { mutableStateOf(false) }
        var target by remember { mutableStateOf("") }
        var detail by remember { mutableStateOf<String?>(null) }
        var pairing by remember { mutableStateOf("") }
        var deleting by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(reviewRequest) {
            reviewRequest?.let { tab = "Activity"; review = it; reviewRequest = null }
        }
        var fullscreen by remember(host.runningId) { mutableStateOf(false) }
        if (fullscreen) DisposableEffect(window) {
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            val previous = bars.systemBarsBehavior
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            onDispose {
                bars.show(WindowInsetsCompat.Type.systemBars())
                bars.systemBarsBehavior = previous
            }
        }
        BackHandler(host.runningId == null && tab != "Apps") { tab=if(tab=="Connect") "Studio" else "Apps" }
        BackHandler(host.runningId != null) {
            when {
                fullscreen -> fullscreen = false
                selecting -> selecting = false
                else -> host.exitApp()
            }
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(if (fullscreen) WindowInsets.ime else WindowInsets.safeDrawing)) {
                if (host.runningId != null) {
                    val current = host.apps.find { it.id == host.runningId }
                    if (!fullscreen) {
                        var menu by remember { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp), verticalAlignment=Alignment.CenterVertically) {
                            Tool("Close app") { host.exitApp() }
                            Column(Modifier.weight(1f)) {
                                Text(if (selecting) "Tap a control" else current?.name ?: "App", maxLines=1, overflow=TextOverflow.Ellipsis, fontWeight=FontWeight.SemiBold)
                                if (!host.runtimeStatus.startsWith("Running")) Text(host.runtimeStatus, style=MaterialTheme.typography.labelSmall)
                            }
                            if (selecting) TextButton(onClick={selecting=false}) { Text("Cancel") }
                            else {
                                if (current != null && current.id.startsWith("studio-") && host.endpoint.isNotEmpty()) {
                                    Tool("Edit") { target=""; editing=current }
                                }
                                Tool("Fullscreen") {
                                    fullscreen=true
                                    android.widget.Toast.makeText(this@MainActivity, "Use Back to exit fullscreen", android.widget.Toast.LENGTH_SHORT).show()
                                }
                                Box {
                                    Tool("Manage") { menu=true }
                                    DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                                        if (current?.id?.startsWith("studio-")==true && host.endpoint.isNotEmpty())
                                            DropdownMenuItem(text={Text("Pick element")},onClick={menu=false; selecting=true})
                                        DropdownMenuItem(text={Text("Activity")},onClick={menu=false; feed=true})
                                        DropdownMenuItem(text={Text("Permissions")},onClick={menu=false; permissionsFor=host.runningId; host.exitApp()})
                                        if(current?.previous!=null) DropdownMenuItem(text={Text("Rollback")},onClick={menu=false; host.rollback(current.id)})
                                    }
                                }
                            }
                        }
                        if(host.pendingCount>0 || host.unread>0) TextButton(onClick={feed=true},modifier=Modifier.fillMaxWidth()) {
                            Text(listOfNotNull("Activity", if(host.pendingCount>0) "${host.pendingCount} pending" else null, if(host.unread>0) "${host.unread} new" else null).joinToString("   ·   "))
                        }
                    }
                    val runtime = host.runtime
                    if (runtime != null) key(runtime) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            AndroidView(factory = { runtime.webView }, modifier = Modifier.fillMaxSize())
                            if (selecting) Box(Modifier.fillMaxSize().background(Color(0x2244ff99)).pointerInput(runtime) {
                                detectTapGestures { point ->
                                    val x = point.x
                                    val y = point.y
                                    runtime.webView.evaluateJavascript("""(()=>{
                                        const scale=devicePixelRatio*(visualViewport?.scale||1);
                                        const x=$x/scale, y=$y/scale;
                                        let e=document.elementFromPoint(x,y);
                                        if(!e || e===document.documentElement || e===document.body){
                                            const nodes=Array.from(document.querySelectorAll('body *'));
                                            e=nodes.reverse().find(n=>{
                                                const b=n.getBoundingClientRect();
                                                return b.left<=x && b.right>=x && b.top<=y && b.bottom>=y;
                                            }) || e;
                                        }
                                        if(!e)return '';
                                        e=e.closest('button,a,input,select,textarea,[role=button]')||e;
                                        const label=e.matches('button,a,label,h1,h2,h3') ? e.innerText.slice(0,60) : '';
                                        const path=[];
                                        for(;e && e.parentElement && path.length<5;e=e.parentElement){
                                            path.unshift(e.localName+(e.id?'#'+e.id:':nth-child('+(Array.from(e.parentElement?.children||[]).indexOf(e)+1)+')'));
                                            if(e.id)break;
                                        }
                                        return path.join(' > ')+' '+label;
                                    })()""") { raw ->
                                        if (host.runtime === runtime) {
                                            target = (runCatching { JSONTokener(raw).nextValue() as String }.getOrNull() ?: "").take(240)
                                            selecting = false
                                            editing = current
                                        }
                                    }
                                }
                            })
                        }
                    }
                } else {
                    val pending = host.apps.filter { it.pending != null }
                    Row(Modifier.fillMaxWidth().padding(start=20.dp,end=10.dp,top=14.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        if(tab=="Connect") Tool("Back") { tab="Studio" }
                        Column(Modifier.weight(1f)) {
                            Text("POCKETSUBSTRATE",color=mint,style=MaterialTheme.typography.labelSmall,letterSpacing=2.sp)
                            Text(when(tab){"Apps"->"My apps"; "Connect"->"Connection"; else->tab},fontWeight=FontWeight.Bold,fontSize=30.sp)
                        }
                        if(tab=="Apps") {
                            Tool("Import bundle") { importer.launch(arrayOf("*/*")) }
                            FilledIconButton(onClick={tab="Studio"},modifier=Modifier.semantics{contentDescription="Create app"}) { Glyph("Create") }
                        }
                    }
                    if(tab == "Apps") {
                        OutlinedTextField(search, { search=it }, modifier=Modifier.fillMaxWidth().padding(horizontal=18.dp),
                            placeholder={Text("Search apps")}, singleLine=true, shape=RoundedCornerShape(18.dp),
                            leadingIcon={Glyph("Search",muted)},
                            trailingIcon={if(search.isNotEmpty()) Tool("Clear search") { search="" }},
                            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Search),
                            keyboardActions=androidx.compose.foundation.text.KeyboardActions(onSearch={focus.clearFocus()}))
                    }
                    key(tab, search.trim().lowercase()) {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if(host.notice.isNotEmpty()) TextButton(onClick=host::clearNotice) { Text(host.notice + "  ×") }
                        when (tab) {
                            "Apps" -> {
                                val installed = host.apps.filter { it.active != null && it.name.contains(search.trim(), ignoreCase=true) }
                                if(search.isBlank() && pending.isNotEmpty()) Surface(onClick={tab="Activity"}, color=Color(0xff203c34),shape=RoundedCornerShape(16.dp)) {
                                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment=Alignment.CenterVertically) {
                                        Glyph("Activity",mint)
                                        Text("${pending.size} ready to review", Modifier.weight(1f).padding(start=12.dp),color=mint)
                                        Text("View  ›",color=mint)
                                    }
                                }
                                if(installed.isEmpty() && search.isNotBlank()) {
                                    Text("No matching apps",color=muted)
                                } else if(installed.isEmpty()) {
                                    Text("Your library is empty",style=MaterialTheme.typography.titleLarge)
                                    Text("Try an included example in Activity or describe your own app in Studio.",color=muted)
                                    Button(onClick={tab="Studio"}) { Text("Open Studio") }
                                }
                                installed.forEach { app ->
                                    val description = remember(app.active) { host.store.manifest(app.id, app.active!!).description }
                                    AppRow(app, if(app.pending!=null) "Update available" else description.ifBlank { "Open app" },
                                        { focus.clearFocus(); host.launch(app.id) }, { focus.clearFocus(); detail=app.id })
                                }
                            }
                            "Activity" -> {
                                LaunchedEffect(host.unread) { host.markRead() }
                                if(pending.isNotEmpty()) Text("Ready for review",style=MaterialTheme.typography.titleMedium)
                                pending.forEach { app ->
                                    AppRow(app,if(app.active==null) "Review new app" else "Review update", {review=app.id}, {detail=app.id})
                                }
                                if(host.tasks.isEmpty()) Text("Requests and answers from Direct Studio appear here.",color=muted)
                                else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                    Text("Recent requests",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                                    TextButton(onClick=host::clearHistory) { Text("Clear history") }
                                }
                                WorkList(host) { review=it }
                            }
                            "Studio" -> {
                                OutlinedButton(onClick={tab="Connect"},modifier=Modifier.fillMaxWidth()) {
                                    Text(if(host.endpoint.isNotEmpty()) "Direct  ·  " + host.model + "   ›" else "Connection  ·  " + host.connection)
                                }
                                    val studio = host.studio
                                    if (studio == null) {
                                        OutlinedButton(onClick = { tab = "Connect" }) { Text("Connect to Studio to create apps") }
                                    } else {
                                        val state = studio.optString("state")
                                        val id = studio.optString("appId")
                                        val busy = state == "generating" && host.endpoint.isEmpty()
                                        Card(Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text("What would you like to build?", style = MaterialTheme.typography.titleLarge, fontWeight=FontWeight.SemiBold)
                                                if (id.isNotEmpty() && host.endpoint.isEmpty()) {
                                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                                        Switch(edit == id, { edit = if (it) id else null }, enabled = !busy)
                                                        Text("Edit latest draft · " + studio.optString("name"), Modifier.padding(start = 8.dp))
                                                    }
                                                }
                                                OutlinedTextField(prompt, { prompt = it.take(2000) }, enabled = !busy,
                                                    label = { Text(if (edit == id) "What should change?" else "Describe a new app") },
                                                    minLines = 5, maxLines = 10, modifier = Modifier.fillMaxWidth())
                                                Text(if (host.endpoint.isNotEmpty()) "Prompts go directly to ${host.endpoint}" else "Your paired desktop sends this prompt and any draft you edit to its model endpoint.", style = MaterialTheme.typography.bodySmall)
                                                if (busy) {
                                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                                    TextButton(onClick = host::cancelGeneration) { Text("Cancel generation") }
                                                } else {
                                                    Button(modifier=Modifier.fillMaxWidth(), enabled = prompt.isNotBlank(), onClick = { host.generate(prompt, edit?.takeIf { it == id }); prompt=""; if(host.endpoint.isNotEmpty()) tab="Activity" }) {
                                                        Text(if (edit == id) "Update draft" else if(host.pendingCount>0) "Queue new app" else "Create app")
                                                    }
                                                    if(host.endpoint.isEmpty()) when (state) {
                                                        "failed" -> Text(studio.optString("detail"), color = MaterialTheme.colorScheme.error)
                                                        "cancelled" -> Text("Generation cancelled")
                                                        "sent" -> {
                                                            val draft = host.apps.find { it.id == id }
                                                            if (draft?.pending != null) Button(onClick = { review = id }) { Text("Inspect " + studio.optString("name")) }
                                                            else Text("Sent " + studio.optString("name") + " · Check Apps or Ready")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                if(host.tasks.isNotEmpty()) TextButton(onClick={tab="Activity"}) { Text("View activity  ·  ${host.pendingCount} pending") }
                            }
                            "Connect" -> {
                                Text("Direct Studio", style = MaterialTheme.typography.headlineSmall)
                                val url = base.trim().trimEnd('/')
                                var key by remember(url) { mutableStateOf("") }
                                var remove by remember(url, host.hasStudioKey) { mutableStateOf(false) }
                                var saveError by remember(url, key) { mutableStateOf(false) }
                                val saved = host.hasStudioKey && host.endpoint == url
                                val keep = saved && !remove && key.isBlank()
                                val validUrl = dev.pocketsubstrate.ipc.StudioEndpoint.valid(url, keep || key.isNotBlank())
                                val validKey = dev.pocketsubstrate.ipc.StudioEndpoint.validKey(key.trim())
                                Text("Choose a trusted OpenAI-compatible endpoint for prompts, source and test screenshots.")
                                OutlinedTextField(base, { base = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                                    label = { Text("Base URL ending in /v1") }, isError = url.isNotBlank() && !validUrl)
                                OutlinedTextField(model, { model = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Model ID") })
                                OutlinedTextField(key, { key = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                                    label = { Text(if (saved && !remove) "Replace saved API key" else "API key (optional)") },
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                                    isError = !validKey)
                                if (saved && key.isBlank()) TextButton(onClick = { remove = !remove }) {
                                    Text(if (remove) "Undo key removal" else "Remove saved key")
                                }
                                val guidance = when {
                                    saveError -> "Could not save settings. Check device storage and try again."
                                    !validKey -> "Enter the API key without spaces or a Bearer prefix."
                                    !validUrl -> "Use HTTPS ending in /v1. Keyless HTTP is allowed only on private LAN IPv4 addresses."
                                    keep -> "The encrypted key will be kept for this endpoint."
                                    host.hasStudioKey && key.isBlank() -> "Saving will remove the previous key."
                                    url.startsWith("http:") -> "HTTP is unencrypted. Use only on a trusted LAN."
                                    else -> "Keys are encrypted on this device and only sent to this HTTPS endpoint."
                                }
                                Text(guidance, style = MaterialTheme.typography.bodySmall)
                                Button(enabled = validUrl && validKey && model.isNotBlank(), onClick = {
                                    try {
                                        host.configure(base, model, if (keep) null else key.trim())
                                        key = ""; edit = null; tab = "Studio"
                                    } catch (_: Exception) { saveError = true }
                                }) { Text("Use model") }
                                HorizontalDivider()
                                if (host.endpoint.isNotEmpty()) {
                                    TextButton(onClick = { host.configure("", ""); key = ""; edit = null }) {
                                        Text(if (host.hasStudioKey) "Remove key and switch to desktop relay" else "Switch to desktop relay")
                                    }
                                } else {
                                Text("Desktop relay", style = MaterialTheme.typography.headlineSmall)
                                Text(host.connection)
                                Text("For app creation run npm run studio on your desktop. Once paired, open Studio to describe your idea.")
                                Text("Run the publisher on the same Wi-Fi network, then scan its code or paste its pairing link. The code expires after five minutes.")
                                Button(onClick = { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan your desktop publisher").setBeepEnabled(false)) }) { Text("Scan pairing QR") }
                                OutlinedTextField(pairing, { pairing = it }, label = { Text("Pairing link") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                                Row { Button(onClick = { host.pair(pairing); pairing = "" }, enabled = pairing.isNotBlank()) { Text("Pair") }; if (host.paired) TextButton(onClick = { host.unpair() }) { Text("Forget publisher") } }
                                Text("Keep the host open to receive edits. New capabilities always return to review.", style = MaterialTheme.typography.bodySmall)
                            }
                            }
                            "Settings" -> {
                                OutlinedButton(onClick={tab="Connect"}) { Text("Model & connection") }
                                Text("Capability bans", style = MaterialTheme.typography.headlineSmall)
                                Text("A ban applies to every app, even when that app has a grant.")
                                capabilityNames.forEach { name -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Block $name", Modifier.padding(top = 12.dp)); Switch(name in host.bans, { host.setBan(name, it) }) } }
                                HorizontalDivider()
                                Row { Text("Share runtime logs with publisher", Modifier.weight(1f).padding(top = 12.dp)); Switch(host.shareDiagnostics, host::diagnostics) }
                                Text("Logs may include app data. Sharing is off by default.", style = MaterialTheme.typography.bodySmall)
                                Button(onClick = { permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }) { Text("Allow host location") }
                                if (Build.VERSION.SDK_INT >= 33) Button(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Enable ready notifications") }
                                Text("Experimental runtime · Node 18.20.4 · 4 KB devices. Not a production security release.", style = MaterialTheme.typography.bodySmall)
                                if (host.logs.isNotEmpty()) { Text("Recent runtime output"); Text(host.logs.joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                    }
                    Dock(if(tab=="Connect") "Studio" else tab, pending.size + host.pendingCount + host.unread) { tab=it }
                }
            }
        }
        if(feed) {
            LaunchedEffect(host.unread) { host.markRead() }
            AlertDialog(onDismissRequest={feed=false}, title={Text("Activity")}, text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(host.tasks.isEmpty()) Text("No recent requests")
                    WorkList(host) { feed=false; review=it }
                }
            },confirmButton={TextButton(onClick={feed=false}){Text("Hide")}})
        }
        editing?.let { app ->
            var question by remember(app) { mutableStateOf("") }
            fun submit(ask: Boolean, camera: Boolean = false, test: Boolean = false) {
                val message = if (target.isBlank()) question else "Selected UI element (data): $target\nUser request: $question"
                host.enqueue(app, if(camera) "Add camera permission" else message, if(test) "Test & fix" else if(ask) "Ask" else if(camera) "Camera" else "Edit")
                editing = null
                if(host.runningId==null) tab="Activity"
            }
            AlertDialog(onDismissRequest = { editing = null }, title = { Text(app.name) }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ask or edit sends the installed source and your request to " + host.endpoint, style = MaterialTheme.typography.bodySmall)
                    if (target.isNotBlank()) Text(target, fontFamily = FontFamily.Monospace)
                    OutlinedTextField(question, { question = it.take(2000) }, label = { Text("Question or change") })

                    OutlinedButton(enabled = question.isNotBlank(), onClick = { submit(false, test = true) }) { Text("Test & fix") }
                    Text("Test & fix sends screenshots and diagnostics from a temporary app to the model. It starts with empty storage and no device grants. Up to 3 repairs are tested before review.", style = MaterialTheme.typography.bodySmall)
                    if (app.pending != null) Text("Further edits will wait for review.")
                    if (app.pending == null && remember(app.active) { host.store.file(app.id, app.active!!, "web/app.js").let { it.isFile && it.readText().contains("getUserMedia") } } && host.store.manifest(app.id, app.active!!).capabilities.none { it.name == "camera" })
                        TextButton(onClick = { submit(false, true) }) { Text("Add camera request locally") }
                }
            }, confirmButton = {
                Row {
                    TextButton(enabled = question.isNotBlank(), onClick = { submit(true) }) { Text("Ask") }
                    Button(enabled = question.isNotBlank(), onClick = { submit(false) }) { Text("Edit") }
                }
            }, dismissButton = { TextButton(onClick = { editing = null }) { Text("Close") } })
        }
        review?.let { id -> host.apps.find { it.id == id && it.pending != null }?.let { ReviewDialog(host, it, true) { review = null } } }
        permissionsFor?.let { id -> host.apps.find { it.id == id && it.active != null }?.let { ReviewDialog(host, it, false) { permissionsFor = null } } }
        detail?.let { id -> host.apps.find { it.id == id }?.let { app ->
            AlertDialog(onDismissRequest = { detail = null }, title = { Text(app.name) }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Source: ${if (app.owner == "bundled-examples") "Included example" else if (app.owner == "local-import") "Local import" else app.owner.take(16)}")
                    if (!id.startsWith("studio-")) Row { Text("Allow live edits", Modifier.weight(1f)); Switch(app.liveEdit, { host.setLive(id, it) }) }
                    if (!id.startsWith("studio-")) Text("Enable only for a publisher you trust. Updates can change behavior within existing grants. Live editing pauses when the host leaves the foreground.", style = MaterialTheme.typography.bodySmall)
                    if (app.active != null && id.startsWith("studio-") && host.endpoint.isNotEmpty())
                        TextButton(onClick = { target = ""; editing = app; detail = null }) { Text("Ask or edit") }
                    if (app.active != null) TextButton(onClick = { detail = null; permissionsFor = id }) { Text("Edit permissions") }
                    if (app.previous != null) TextButton(onClick = { detail = null; host.rollback(id) }) { Text("Restore previous revision") }
                    TextButton(onClick = { detail = null; deleting = id }) { Text("Delete app and data") }
                }
            }, confirmButton = { TextButton(onClick = { detail = null }) { Text("Done") } })
        } }
        deleting?.let { id -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this app?") }, text = { Text("Its revisions, saved data, and permission grants will be removed.") }, confirmButton = { TextButton(onClick = { host.delete(id); deleting = null }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }) }
    }
    @Composable private fun ReviewDialog(host: HostController, app: AppRecord, pending: Boolean, close: () -> Unit) {
        val revision = (if (pending) app.pending else app.active) ?: return
        val manifest = remember(revision) { host.store.manifest(app.id, revision) }
        var grants by remember(revision) { mutableStateOf(app.grants.intersect(manifest.capabilities.map { it.scope }.toSet())) }
        var inspected by remember(revision) { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = close, title = { Text(if (pending) "Inspect ${app.name}" else "Permissions") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(manifest.description)
                Text((if (manifest.json.optBoolean("localStudioEdit")) "Studio revision · Owner " else "Owner · ") + app.owner.take(16), style = MaterialTheme.typography.labelSmall)
                Text("Revision ${revision.take(12)}", style = MaterialTheme.typography.labelSmall)
                if (manifest.capabilities.isEmpty()) Text("No native capabilities requested.")
                manifest.capabilities.forEach { cap -> Row {
                    Checkbox(cap.scope in grants, { grants = if (it) grants + cap.scope else grants - cap.scope }, enabled = cap.name !in host.bans)
                    Column { Text(cap.name + if (cap.name in host.bans) " · globally blocked" else ""); Text(cap.reason, style = MaterialTheme.typography.bodySmall); if (cap.origins.isNotEmpty()) Text(cap.origins.joinToString("\n"), style = MaterialTheme.typography.bodySmall) }
                } }
                if (manifest.capabilities.any { it.name == "camera" }) TextButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Allow host camera") }
                if (manifest.capabilities.any { it.name == "location" }) TextButton(onClick = { permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }) { Text("Allow host location") }
                var showFiles by remember(revision) { mutableStateOf(false) }
                TextButton(onClick={showFiles=!showFiles}) { Text(if(showFiles) "Hide files" else "Inspect source files") }
                val base = host.store.revisionDir(app.id, revision)
                if(showFiles) base.walkTopDown().filter { it.isFile }.take(200).forEach { file ->
                    TextButton(onClick = { inspected = file.inputStream().bufferedReader().use { reader -> val chars = CharArray(12000); val count = reader.read(chars); if (count < 0) "" else String(chars, 0, count) } }) { Text(file.relativeTo(base).invariantSeparatorsPath) }
                }
                if (pending && app.active != null) Text("The previous revision is kept for rollback.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { Button(onClick = { if (pending) host.approve(app.id, grants.filter { scope -> manifest.capabilities.none { it.scope == scope && it.name in host.bans } }.toSet(), revision) else host.setGrants(app.id, grants); close() }) { Text(if (pending) "Launch with grants" else "Save grants") } }, dismissButton = { Row { if (pending) TextButton(onClick = { host.discard(app.id); close() }) { Text("Discard") }; TextButton(onClick = close) { Text("Later") } } })
        inspected?.let { source -> AlertDialog(onDismissRequest = { inspected = null }, title = { Text("Source preview · first 12,000 characters") }, text = { Text(source, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }, confirmButton = { TextButton(onClick = { inspected = null }) { Text("Close") } }) }
    }
}
