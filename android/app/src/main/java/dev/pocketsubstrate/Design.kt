package dev.pocketsubstrate

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pocketsubstrate.bundles.AppRecord

val mint = Color(0xffa0f1ca)
val ink = Color(0xff101516)
val panel = Color(0xff1b2325)
val muted = Color(0xffa3b4b5)
val pocketColors = darkColorScheme(primary=mint, onPrimary=ink, secondary=mint,
    background=ink, surface=ink, surfaceContainer=panel, surfaceContainerHigh=Color(0xff242e30),
    surfaceContainerHighest=panel, surfaceContainerLow=panel, surfaceVariant=panel, onSurfaceVariant=muted, onSurface=Color(0xfff2f7f5),
    outline=Color(0xff526365), outlineVariant=Color(0xff303d3e),
    secondaryContainer=Color(0xff23483e), onSecondaryContainer=mint)

private val paths = mapOf(
    "Apps" to "M3 3H10V10H3Z M14 3H21V10H14Z M3 14H10V21H3Z M14 14H21V21H14Z",
    "Studio" to "M10 3Q10 12 2 12Q10 12 10 21Q10 12 18 12Q10 12 10 3Z M19 2V8 M16 5H22",
    "Activity" to "M2 12H7L10 4L14 20L17 12H22",
    "Settings" to "M3 7H8M12 7H21M3 17H13M17 17H21 M8 5H12V9H8Z M13 15H17V19H13Z",
    "Fullscreen" to "M3 9V3H9 M15 3H21V9 M21 15V21H15 M9 21H3V15",
    "Search" to "M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10 M15 15L21 21",
    "Clear search" to "M5 5L19 19 M5 19L19 5",
    "Close app" to "M5 5L19 19 M5 19L19 5",
    "Back" to "M20 12H4L11 5M4 12L11 19",
    "Manage" to "M5 12h.5 M12 12h.5 M19 12h.5",
    "Import bundle" to "M12 2V15L7 10 M12 15L17 10 M3 15V21H21V15",
    "Create" to "M12 4V20 M4 12H20",
    "Edit" to "M4 16L16 4L20 8L8 20H4Z M13 7L17 11"
)

@Composable fun Glyph(name: String, tint: Color = LocalContentColor.current) {
    val path = remember(name) { PathParser().parsePathString(paths.getValue(name)).toPath() }
    Canvas(Modifier.size(23.dp)) {
        scale(size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(if(name=="Manage") 3f else 1.8f, cap=StrokeCap.Round, join=StrokeJoin.Round))
        }
    }
}
@Composable fun Tool(name: String, action: () -> Unit) {
    IconButton(onClick=action, modifier=Modifier.semantics { contentDescription=name }) { Glyph(name) }
}
@Composable fun Dock(tab: String, count: Int, change: (String)->Unit) {
    NavigationBar(containerColor=panel, windowInsets=WindowInsets(0)) {
        listOf("Apps","Studio","Activity","Settings").forEach { name ->
            NavigationBarItem(selected=tab==name, onClick={ change(name) }, icon={
                BadgedBox(badge={ if(name=="Activity" && count>0) Badge(containerColor=mint,contentColor=ink){Text("$count")} }) {
                    Glyph(name)
                }
            }, label={ Text(name) })
        }
    }
}
@Composable fun AppRow(app: AppRecord, subtitle: String, open: ()->Unit, manage: ()->Unit) {
    val colors = listOf(mint,Color(0xffffcd97),Color(0xffc7bcff),Color(0xff95d7ff),Color(0xffffafbe))
    val accent = colors[app.id.hashCode().mod(colors.size)]
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(panel).clickable(onClick=open)
        .padding(start=14.dp,end=4.dp,top=14.dp,bottom=14.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(15.dp)).background(accent),contentAlignment=Alignment.Center) {
            Text(app.name.split(" ").filter{it.isNotBlank()}.take(2).joinToString(""){it.take(1)}.uppercase(),color=ink,fontWeight=FontWeight.Bold,fontSize=18.sp)
        }
        Column(Modifier.weight(1f).padding(horizontal=14.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(app.name,fontWeight=FontWeight.SemiBold,fontSize=17.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(subtitle,color=if(app.pending!=null) mint else muted,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Tool("Manage",manage)
    }
}

@Composable fun WorkList(host: HostController, review: (String)->Unit) {
    host.tasks.toList().forEach { task -> key(task) {
        var expanded by remember { mutableStateOf(false) }
        val output = if (task.status == "Streaming" && task.kind == "Ask")
            task.output.substringAfter("answer\"").substringAfter('"').replace("\\n","\n").replace("\\\"","\"")
        else task.output
        Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(task.kind + "  /  " + task.status, color=if(task.status=="Failed") MaterialTheme.colorScheme.error else mint, style=MaterialTheme.typography.labelMedium)
                Text(task.title, fontWeight=FontWeight.SemiBold)
                Text(task.prompt, color=muted, maxLines=if(expanded) 20 else 2,overflow=TextOverflow.Ellipsis)
                if(task.status=="Streaming") LinearProgressIndicator(Modifier.fillMaxWidth())
                if(expanded && output.isNotBlank()) {
                    val scroll = rememberScrollState()
                    LaunchedEffect(output) { if(task.active) scroll.scrollTo(scroll.maxValue) }
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(output,Modifier.heightIn(max=280.dp).verticalScroll(scroll),style=MaterialTheme.typography.bodyMedium)
                    }
                }
                if(task.status=="Awaiting review") Text("Waiting for the previous revision. Review it above to continue.",color=muted)
                Row {
                    if(output.isNotEmpty() || task.active) TextButton(onClick={expanded=!expanded}) {
                        Text(if(expanded) "Hide" else if(task.active) "Watch live" else if(task.kind=="Test & fix") "Test report" else if(task.kind=="Ask") "Read answer" else "Details")
                    }
                    if(task.active) TextButton(onClick={host.cancel(task)}) { Text("Cancel") }
                    if(task.status=="Ready") Button(onClick={review(task.id)}) { Text("Review") }
                    if(task.status=="Installed") Button(onClick={host.launch(task.id)}) { Text("Launch") }
                }
            }
        }
    } }
}
