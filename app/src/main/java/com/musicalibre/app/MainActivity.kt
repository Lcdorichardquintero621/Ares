package com.musicalibre.app

import android.app.DownloadManager
import android.net.Uri
import androidx.core.content.FileProvider
import android.content.Intent
import android.content.Context
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.core.content.ContextCompat
import android.util.Log
import android.os.Build
import android.content.pm.PackageManager
import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.BackHandler
import android.webkit.WebViewClient
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.CookieManager
import android.os.Environment
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diag.init(this)
        player = ExoPlayer.Builder(this).build()
        setContent { MaterialTheme(colorScheme = AresColors) { App(player) } }
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}

@Composable
fun App(player: ExoPlayer) {
    var tab by remember { mutableIntStateOf(0) }
    var now by remember { mutableStateOf("") }
    val titles = listOf("Buscar", "Compartir", "Enlaces", "Mi música")
    val play: (String, String) -> Unit = { url, title ->
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.play()
        now = title
    }
    Scaffold(
        containerColor = AresBg,
        topBar = { AresHeader() },
        bottomBar = {
            Column {
                if (now.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("♪ $now", Modifier.weight(1f), maxLines = 1)
                        TextButton(onClick = { if (player.isPlaying) player.pause() else player.play() }) { Text("⏯") }
                    }
                }
                NavigationBar(containerColor = AresNavy) {
                    titles.forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i, onClick = { tab = i }, icon = {}, label = { Text(t) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedTextColor = AresGold,
                                unselectedTextColor = Color(0xCCFFFFFF),
                                indicatorColor = AresBlue
                            )
                        )
                    }
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (tab) {
                0 -> SearchScreen(play)
                1 -> P2pScreen()
                2 -> LinksScreen()
                else -> LibraryScreen(play)
            }
        }
    }
}

@Composable
fun SearchScreen(play: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var res by remember { mutableStateOf(listOf<Track>()) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                q, { q = it }, Modifier.weight(1f), singleLine = true,
                label = { Text("Artista o canción") }
            )
            Spacer(Modifier.width(8.dp))
            Button(
                enabled = q.isNotBlank() && !busy,
                onClick = {
                    scope.launch {
                        busy = true; msg = ""
                        res = try { MusicSearch.search(q) } catch (e: Exception) { msg = "Error: ${e.message}"; emptyList() }
                        if (res.isEmpty() && msg.isEmpty()) msg = "Sin resultados"
                        busy = false
                    }
                }
            ) { Text("Buscar") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (msg.isNotEmpty()) Text(msg, Modifier.padding(8.dp))
        LazyColumn {
            items(res) { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.title, maxLines = 1)
                        Text("${t.artist} · ${t.source}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    TextButton(onClick = { play(t.url, t.title) }) { Text("▶") }
                    TextButton(onClick = { MusicSearch.download(ctx, t) }) { Text("⬇") }
                }
            }
        }
    }
}

@Composable
fun P2pScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val prefs = remember { ctx.getSharedPreferences("ares_prefs", Context.MODE_PRIVATE) }
    var external by remember { mutableStateOf(prefs.getBoolean("torrent_external", true)) }
    var engine by remember { mutableStateOf<TorrentEngine?>(null) }
    var magnet by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(listOf<TorrentItem>()) }
    var msg by remember { mutableStateOf("") }
    var log by remember { mutableStateOf(Diag.read()) }
    var tfiles by remember { mutableStateOf(listOf<File>()) }
    val troot = remember { File(ctx.filesDir, "Torrents") }
    var showLog by remember { mutableStateOf(Diag.read().let { it.contains("CRASH") || it.contains("Cierre anterior") }) }

    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // Envía un magnet o un .torrent a otra app de torrents instalada (por ejemplo µTorrent).
    fun handOff(uri: Uri, mime: String?) {
        val i = Intent(Intent.ACTION_VIEW).apply {
            if (mime != null) setDataAndType(uri, mime) else data = uri
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        msg = try {
            ctx.startActivity(i)
            Diag.log("Enviado a otra app de torrents")
            "Enviado a tu app de torrents"
        } catch (e: Exception) {
            "No encontré una app de torrents instalada"
        }
    }

    // El motor integrado solo se inicia si apagas la opción de usar otra app.
    LaunchedEffect(external) {
        if (external || engine != null) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        msg = "Iniciando motor P2P…"
        engine = withContext(Dispatchers.IO) {
            runCatching { Torrents.get(ctx) }
                .onFailure { Diag.log("Error al iniciar el motor: ${Log.getStackTraceString(it)}") }
                .getOrNull()
        }
        msg = if (engine == null) "No se pudo iniciar el motor P2P (mira el registro)" else ""
    }

    fun add(block: (TorrentEngine) -> Unit) {
        val e = engine ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                TorrentService.start(ctx)
                block(e)
            }.onFailure {
                Diag.log("Error al agregar: ${Log.getStackTraceString(it)}")
                msg = "Error: ${it.message}"
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            val bytes = runCatching { ctx.contentResolver.openInputStream(it)?.use { s -> s.readBytes() } }.getOrNull()
            if (bytes == null) {
                msg = "No se pudo leer el archivo"
            } else if (external) {
                runCatching {
                    val dir = File(ctx.cacheDir, "torrents").apply { mkdirs() }
                    val f = File(dir, "enviado-${System.currentTimeMillis()}.torrent")
                    f.writeBytes(bytes)
                    handOff(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f), "application/x-bittorrent")
                }.onFailure { e -> msg = "Error: ${e.message}" }
            } else {
                add { e -> e.addTorrentBytes(bytes) }
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            tfiles = withContext(Dispatchers.Default) {
                troot.walkTopDown().filter { it.isFile }.sortedByDescending { it.lastModified() }.toList()
            }
            delay(2000)
        }
    }
    LaunchedEffect(engine) {
        val e = engine ?: return@LaunchedEffect
        var lastSummary = ""
        while (true) {
            list = withContext(Dispatchers.Default) { e.snapshot() }
            val summary = list.joinToString { "${it.name.take(30)} ${it.state} ${it.percent}%" }
            if (summary != lastSummary && summary.isNotEmpty()) { lastSummary = summary; Diag.log("Estado: $summary") }
            if (showLog) log = Diag.read()
            delay(1000)
        }
    }

    val canAdd = external || engine != null

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Usar mi app de torrents (recomendado)", Modifier.weight(1f))
            Switch(checked = external, onCheckedChange = {
                external = it
                prefs.edit().putBoolean("torrent_external", it).apply()
                msg = ""
            })
        }
        OutlinedTextField(
            magnet, { magnet = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Enlace magnet") }
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = magnet.trim().startsWith("magnet:") && canAdd,
                onClick = {
                    val m = magnet.trim()
                    magnet = ""
                    if (external) handOff(Uri.parse(m), null) else add { e -> e.addMagnet(m) }
                }
            ) { Text(if (external) "Enviar" else "Agregar") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(enabled = canAdd, onClick = { picker.launch("*/*") }) { Text(".torrent") }
            if (!external) {
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = {
                    TorrentService.stopAll(ctx); engine = null; list = emptyList()
                    msg = "Motor detenido. Apaga y enciende el interruptor para reiniciarlo."
                }) { Text("Detener todo") }
            }
        }
        if (msg.isNotEmpty()) Text(msg, Modifier.padding(4.dp))
        Text(
            if (external) "Ares envía el enlace a tu app de torrents (por ejemplo µTorrent), que hace la descarga."
            else "Motor integrado (experimental): las descargas siguen en segundo plano con una notificación y se guardan en la memoria interna de la app.",
            style = MaterialTheme.typography.bodySmall
        )
        TextButton(onClick = { showLog = !showLog; log = Diag.read() }) {
            Text(if (showLog) "Ocultar registro" else "Ver registro")
        }
        if (showLog) {
            Row {
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(log)) }) { Text("Copiar") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { Diag.clear(); log = "" }) { Text("Limpiar") }
            }
            Column(Modifier.fillMaxWidth().height(140.dp).verticalScroll(rememberScrollState())) {
                Text(log.ifBlank { "(vacío)" }, fontSize = 10.sp)
            }
        }
        LazyColumn {
            items(list) { t ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(t.name.ifBlank { "Obteniendo datos…" }, maxLines = 1)
                    LinearProgressIndicator(progress = { t.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("${t.percent}% · ${t.kbps} KB/s · ${t.state}", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (tfiles.isNotEmpty() || !external) {
                item {
                    Text("Archivos del motor integrado:", Modifier.padding(top = 12.dp), fontWeight = FontWeight.Bold)
                    if (tfiles.isEmpty()) Text("Aún no hay archivos.", style = MaterialTheme.typography.bodySmall)
                }
            }
            items(tfiles) { f ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(f.relativeTo(troot).path, maxLines = 4)
                    Text(LinkDownload.fmtSize(f.length()), style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (f.extension.equals("apk", true)) {
                            Button(onClick = { LinkDownload.install(ctx, f) }) { Text("Instalar") }
                        } else {
                            OutlinedButton(onClick = { LinkDownload.open(ctx, f) }) { Text("Abrir") }
                        }
                        TextButton(onClick = {
                            scope.launch(Dispatchers.IO) {
                                val ok = LinkDownload.exportToDownloads(ctx, f)
                                msg = if (ok) "Copiado a Descargas/Ares" else "No se pudo copiar a Descargas"
                            }
                        }) { Text("Guardar en Descargas") }
                        TextButton(onClick = { f.delete() }) { Text("🗑") }
                    }
                }
            }
        }
    }
}

@Composable
fun LibraryScreen(play: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val exts = setOf("mp3", "m4a", "ogg", "flac", "wav", "opus", "aac")
    var files by remember { mutableStateOf(listOf<File>()) }
    val refresh = {
        files = listOfNotNull(ctx.getExternalFilesDir(null), ctx.filesDir).flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension.lowercase() in exts }.toList()
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        OutlinedButton(onClick = { refresh() }) { Text("Actualizar") }
        if (files.isEmpty()) Text("Aún no hay música descargada.", Modifier.padding(8.dp))
        LazyColumn {
            items(files) { f ->
                TextButton(
                    onClick = { play(Uri.fromFile(f).toString(), f.nameWithoutExtension) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(f.nameWithoutExtension, maxLines = 1, modifier = Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
fun LinksScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<FileInfo?>(null) }
    var dlId by remember { mutableStateOf<Long?>(null) }
    var dl by remember { mutableStateOf<DlState?>(null) }
    var web by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf(listOf<File>()) }
    val dir = remember { ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) }
    val refresh = {
        files = dir?.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }
    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(dlId) {
        val id = dlId ?: return@LaunchedEffect
        while (true) {
            val st = LinkDownload.progress(ctx, id)
            dl = st
            if (st.status == DownloadManager.STATUS_SUCCESSFUL) {
                msg = "Descarga completa"; refresh(); dlId = null; break
            }
            if (st.status == DownloadManager.STATUS_FAILED || st.status < 0) {
                msg = "La descarga falló (código ${st.reason})"; dlId = null; break
            }
            delay(700)
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).padding(12.dp)) {
            item {
                OutlinedTextField(
                    input, { input = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Enlace o código de Downloader") }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = input.isNotBlank() && !busy,
                        onClick = {
                            scope.launch {
                                busy = true; msg = ""; info = null
                                try {
                                    info = LinkDownload.inspect(LinkDownload.resolve(input))
                                } catch (e: Exception) { msg = "Error: ${e.message}" }
                                busy = false
                            }
                        }
                    ) { Text("Buscar") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { refresh() }) { Text("Actualizar lista") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                if (msg.isNotEmpty()) Text(msg, Modifier.padding(8.dp))
            }
            info?.let { i ->
                item {
                    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(i.name, fontWeight = FontWeight.Bold)
                            Text("Tamaño: ${LinkDownload.fmtSize(i.size)}")
                            Text("Tipo: ${i.mime.ifBlank { "desconocido" }}")
                            Text("Origen: ${Uri.parse(i.url).host}")
                            Text("Se guardará en: ${dir?.absolutePath}", style = MaterialTheme.typography.bodySmall)
                            if (i.note.isNotEmpty()) {
                                Text(i.note, color = AresGoldDark, modifier = Modifier.padding(top = 4.dp))
                            }
                            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (i.note.isEmpty()) {
                                    Button(
                                        enabled = dlId == null,
                                        onClick = { dlId = LinkDownload.download(ctx, i); msg = "" }
                                    ) { Text("Descargar") }
                                    Spacer(Modifier.width(8.dp))
                                    OutlinedButton(onClick = { web = i.url }) { Text("Abrir página") }
                                } else {
                                    Button(onClick = { web = i.url }) { Text("Abrir página aquí") }
                                }
                            }
                        }
                    }
                }
            }
            if (dlId != null) {
                item {
                    val d = dl
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        if (d != null && d.total > 0) {
                            LinearProgressIndicator(progress = { d.done.toFloat() / d.total }, modifier = Modifier.fillMaxWidth())
                        } else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            "${LinkDownload.fmtSize(d?.done ?: 0)} de ${LinkDownload.fmtSize(d?.total ?: 0)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            item { Text("Descargas:", Modifier.padding(top = 12.dp), fontWeight = FontWeight.Bold) }
            items(files) { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name, maxLines = 2)
                        Text(LinkDownload.fmtSize(f.length()), style = MaterialTheme.typography.bodySmall)
                    }
                    if (f.extension.equals("apk", true)) {
                        Button(onClick = { LinkDownload.install(ctx, f) }) { Text("Instalar") }
                    } else {
                        OutlinedButton(onClick = { LinkDownload.open(ctx, f) }) { Text("Abrir") }
                    }
                    TextButton(onClick = { f.delete(); refresh() }) { Text("🗑") }
                }
            }
        }

        web?.let { pageUrl ->
            WebPanel(
                url = pageUrl,
                onClose = { web = null },
                onFile = { u, ua, cd, len, mime ->
                    val fi = FileInfo(u, LinkDownload.nameFrom(u, cd, mime ?: ""), len, mime ?: "")
                    info = fi
                    dlId = LinkDownload.download(ctx, fi, ua, CookieManager.getInstance().getCookie(u), pageUrl)
                    msg = "Descargando ${fi.name}…"
                    web = null
                }
            )
        }
    }
}

@Composable
fun WebPanel(
    url: String,
    onClose: () -> Unit,
    onFile: (url: String, userAgent: String?, disposition: String?, length: Long, mime: String?) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    val holder = remember { arrayOfNulls<WebView>(1) }

    BackHandler {
        val w = holder[0]
        if (w != null && w.canGoBack()) w.goBack() else onClose()
    }

    Column(Modifier.fillMaxWidth().fillMaxHeight(0.55f).background(Color.White)) {
        Row(
            Modifier.fillMaxWidth().background(AresNavy).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title.ifBlank { Uri.parse(url).host ?: "" },
                color = Color.White, maxLines = 1, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { holder[0]?.goBack() }) { Text("◀", color = Color.White) }
            TextButton(onClick = { holder[0]?.reload() }) { Text("⟳", color = AresGold) }
            TextButton(onClick = onClose) { Text("✕", color = AresGold) }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?, request: android.webkit.WebResourceRequest?
                        ): Boolean {
                            val u = request?.url?.toString() ?: return true
                            return !(u.startsWith("http://") || u.startsWith("https://"))
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
                        override fun onReceivedTitle(view: WebView?, t: String?) { title = t ?: "" }
                    }
                    setDownloadListener { u, ua, cd, mime, len -> onFile(u, ua, cd, len, mime) }
                    loadUrl(url)
                    holder[0] = this
                }
            },
            onRelease = { it.destroy(); holder[0] = null }
        )
    }
}
