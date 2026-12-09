package com.aiplayground

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

private val Gray = Color(0xFF9A9A9A)
private val Line = Color(0xFF3A3A3A)
private val Shape = RoundedCornerShape(12.dp)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Color.White, onPrimary = Color.Black, background = Color.Black, onBackground = Color.White,
        surface = Color.Black, onSurface = Color.White, surfaceVariant = Color(0xFF151515),
        onSurfaceVariant = Color.White, outline = Color(0xFF666666)
    ), content = content
)

@Composable
fun App(vm: ChatVM = viewModel()) {
    BackHandler(vm.screen != Screen.PICK) { vm.screen = Screen.PICK }
    Surface(Modifier.fillMaxSize().systemBarsPadding().imePadding(), color = Color.Black) {
        when (vm.screen) {
            Screen.PICK -> PickScreen(vm)
            Screen.DOWNLOAD -> DownloadScreen(vm)
            Screen.ADD_ONLINE -> AddOnlineScreen(vm)
            Screen.CHAT -> ChatScreen(vm)
        }
    }
}

@Composable
private fun Btn(text: String, modifier: Modifier = Modifier, filled: Boolean = false, onClick: () -> Unit) {
    if (filled) Button(onClick, modifier, shape = Shape) { Text(text) }
    else OutlinedButton(onClick, modifier, shape = Shape, border = BorderStroke(1.dp, Color.White)) { Text(text) }
}

@Composable
private fun CardBox(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(Shape).border(1.dp, Line, Shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(14.dp),
        content = content
    )
}

@Composable private fun Heading(t: String) = Text(t, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
@Composable private fun Tag(t: String) = Text(t, color = Gray, fontSize = 12.sp)

// ───────────────────────── Pick a chatbot ─────────────────────────
@Composable
fun PickScreen(vm: ChatVM) {
    LaunchedEffect(Unit) { vm.refresh() }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Zynlo", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("Pick a chatbot to start chatting", color = Gray)
        }
        if (vm.status.isNotEmpty()) item { Text(vm.status, color = if (vm.busy) Color.White else Color(0xFFFF8A80)) }

        item { Heading("Offline models  (run on this phone)") }
        if (vm.installed.isEmpty()) item { Text("No models downloaded yet.", color = Gray) }
        items(vm.installed.toList(), key = { it.name }) { f ->
            CardBox(onClick = { vm.selectOffline(f) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name.removeSuffix(".gguf"), fontWeight = FontWeight.Medium)
                        Tag("${f.length() / 1048576} MB · offline" + if (vm.hasVisionFile(f)) " · VISION" else "")
                    }
                    TextButton({ vm.deleteModel(f) }) { Text("Delete", color = Gray) }
                }
            }
        }
        item { Btn("DOWNLOAD more models", Modifier.fillMaxWidth()) { vm.screen = Screen.DOWNLOAD } }

        item { Heading("Online chatbots") }
        if (vm.onlineBots.isEmpty()) item { Text("None added yet.", color = Gray) }
        items(vm.onlineBots.toList()) { c ->
            CardBox(onClick = { vm.selectOnline(c) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name, fontWeight = FontWeight.Medium)
                        Tag("${c.model} · online" + if (c.vision) " · vision" else "")
                    }
                    TextButton({ vm.deleteOnline(c) }) { Text("Remove", color = Gray) }
                }
            }
        }
        item { Btn("+  Add online chatbot", Modifier.fillMaxWidth()) { vm.screen = Screen.ADD_ONLINE } }

        item { Heading("System prompt") }
        item {
            var s by remember { mutableStateOf(vm.systemPrompt) }
            OutlinedTextField(s, { s = it; vm.setSystem(it) }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 5)
        }
    }
}

// ───────────────────────── Download models ─────────────────────────
@Composable
private fun DlButton(vm: ChatVM, url: String, file: String, mmprojUrl: String? = null) {
    val p = vm.dl[file]
    when {
        vm.isInstalled(file, mmprojUrl != null) && p == null -> Text("Installed ✓", color = Gray)
        p != null -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (p >= 0) "${(p * 100).toInt()}%" else "…", Modifier.padding(end = 8.dp))
            TextButton({ vm.cancelDownload(file) }) { Text("Cancel") }
        }
        else -> Btn("Download") { vm.startDownload(url, file, mmprojUrl) }
    }
}

@Composable
fun DownloadScreen(vm: ChatVM) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ vm.screen = Screen.PICK }) { Text("← Back") }
            Text("Download models", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Recommended", "Search", "Custom URL").forEachIndexed { i, t ->
                Btn(t, Modifier.weight(1f), filled = tab == i) { tab = i }
            }
        }
        if (vm.dlError.isNotEmpty()) Text(vm.dlError, color = Color(0xFFFF8A80), modifier = Modifier.padding(bottom = 6.dp))
        when (tab) {
            0 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val groups = listOf(
                    "VISION — can see your photos" to CATALOG.filter { it.mmprojUrl != null },
                    "Chat models" to CATALOG.filter { it.mmprojUrl == null && !it.uncensored },
                    "Uncensored" to CATALOG.filter { it.uncensored },
                )
                groups.forEach { (title, list) ->
                    item { Heading(title) }
                    items(list) { m ->
                        CardBox {
                            Text(m.name, fontWeight = FontWeight.Medium)
                            Tag("${m.desc}  ≈${m.mb} MB")
                            Spacer(Modifier.height(8.dp))
                            DlButton(vm, m.url, m.file, m.mmprojUrl)
                        }
                    }
                }
            }
            1 -> Column {
                var q by remember { mutableStateOf("") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true,
                        placeholder = { Text("e.g. uncensored, dolphin, qwen", color = Gray) })
                    Spacer(Modifier.width(8.dp))
                    Btn("Go") { vm.hfSearch(q) }
                }
                if (vm.hfBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    val repo = vm.hfRepo
                    if (repo == null) {
                        items(vm.hfRepos) { r ->
                            CardBox(onClick = { vm.hfOpen(r.id) }) { Text(r.id); Tag("${r.downloads} downloads") }
                        }
                    } else {
                        item { TextButton({ vm.hfRepo = null }) { Text("← $repo") } }
                        items(vm.hfFiles) { f ->
                            CardBox {
                                Text(f.name.substringAfterLast('/'), fontSize = 14.sp)
                                Tag("${f.size / 1048576} MB" + if (vm.hfMmproj != null) "  ·  VISION (image file auto-included)" else "")
                                Spacer(Modifier.height(6.dp))
                                DlButton(vm, Hf.url(repo, f.name), f.name.substringAfterLast('/'), vm.hfMmproj?.let { Hf.url(repo, it.name) })
                            }
                        }
                    }
                }
            }
            2 -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                var url by remember { mutableStateOf("") }
                var tok by remember { mutableStateOf(vm.hfToken) }
                Text("Paste any direct .gguf link:", color = Gray)
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), placeholder = { Text("https://…/model.gguf", color = Gray) })
                val name = url.substringBefore('?').substringAfterLast('/')
                if (url.startsWith("http") && name.endsWith(".gguf")) DlButton(vm, url, name)
                else if (url.isNotBlank()) Text("Link must end in .gguf", color = Gray)
                Heading("Hugging Face token (optional)")
                Tag("Needed only for gated models. Never leaves your phone except to huggingface.co.")
                OutlinedTextField(tok, { tok = it; vm.saveHfToken(it) }, Modifier.fillMaxWidth(), singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
            }
        }
    }
}

// ───────────────────────── Add online chatbot ─────────────────────────
@Composable
fun AddOnlineScreen(vm: ChatVM) {
    var name by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var vision by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ vm.screen = Screen.PICK }) { Text("← Back") }
                Text("Add online chatbot", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Tag("Works with any OpenAI-compatible API. Tap a preset, then paste your API key.")
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ONLINE_PRESETS.forEach { (n, u, m) ->
                    OutlinedButton({ name = n; base = u; model = m; vision = n == "Gemini" || n == "OpenAI" },
                        Modifier.weight(1f), shape = Shape, border = BorderStroke(1.dp, Line),
                        contentPadding = PaddingValues(4.dp)) { Text(n, fontSize = 11.sp, maxLines = 1) }
                }
            }
        }
        item { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Display name") }, singleLine = true) }
        item { OutlinedTextField(base, { base = it }, Modifier.fillMaxWidth(), label = { Text("Base URL") }, singleLine = true) }
        item { OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("Model name") }, singleLine = true) }
        item {
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("API key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(vision, { vision = it }); Text("Model can see images (vision)")
            }
        }
        item {
            Btn("Save", Modifier.fillMaxWidth(), filled = true) {
                if (name.isNotBlank() && base.startsWith("http") && model.isNotBlank())
                    vm.saveOnline(OnlineCfg(name.trim(), base.trim(), key.trim(), model.trim(), vision))
            }
        }
    }
}

// ───────────────────────── Chat ─────────────────────────
@Composable
fun ChatScreen(vm: ChatVM) {
    val sel = vm.current
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.attach(uri) }
    val last = vm.messages.lastOrNull()?.text
    LaunchedEffect(vm.messages.size, last) { if (vm.messages.isNotEmpty()) listState.scrollToItem(vm.messages.lastIndex) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(sel?.label ?: "", fontWeight = FontWeight.Bold, maxLines = 1)
                Tag(if (sel is Sel.Offline) "offline · on-device" + (if (vm.visionLoaded) " · VISION sees images" else " · images via basic recognizer") else "online")
            }
            TextButton({ vm.newChat() }) { Text("New") }
            TextButton({ vm.screen = Screen.PICK }) { Text("Change") }
        }
        HorizontalDivider(color = Line)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), state = listState,
            verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            if (vm.messages.isEmpty()) item {
                Text("Say hi, or tap [IMG] to attach a photo and ask about it.", color = Gray, modifier = Modifier.padding(top = 24.dp))
            }
            items(vm.messages.size) { i ->
                val m = vm.messages[i]
                val user = m.role == "user"
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
                    Column(
                        Modifier.widthIn(max = 320.dp).clip(Shape)
                            .border(1.dp, if (user) Color.White else Line, Shape).padding(10.dp)
                    ) {
                        m.image?.let { bitmap ->
                            val imageBitmap = bitmap.asImageBitmap()
                            Image(imageBitmap, contentDescription = null, modifier = Modifier.heightIn(max = 220.dp).clip(RoundedCornerShape(8.dp)))
                            Spacer(Modifier.height(6.dp))
                        }
                        SelectionContainer { Text(m.text.ifEmpty { "…" }) }
                    }
                }
            }
        }
        if (vm.status.isNotEmpty()) Text(vm.status, color = Gray, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
        vm.pendingImage?.let { bitmap ->
            val imageBitmap = bitmap.asImageBitmap()
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(imageBitmap, contentDescription = null, modifier = Modifier.height(56.dp).clip(RoundedCornerShape(8.dp)))
                TextButton({ vm.clearImage() }) { Text("Remove") }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Text("[IMG]", fontSize = 22.sp)
            }
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), maxLines = 5,
                placeholder = { Text("Message", color = Gray) }, shape = RoundedCornerShape(20.dp))
            Spacer(Modifier.width(6.dp))
            if (vm.busy) Btn("Stop") { vm.stop() }
            else Btn("Send", filled = true) { vm.send(input); input = "" }
        }
    }
}
