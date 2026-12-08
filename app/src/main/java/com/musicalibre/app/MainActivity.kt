package com.musicalibre.app

import android.net.Uri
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
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private val engine by lazy { TorrentEngine(File(getExternalFilesDir(null), "Torrents")) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = ExoPlayer.Builder(this).build()
        setContent { MaterialTheme(colorScheme = AresColors) { App(player, engine) } }
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}

@Composable
fun App(player: ExoPlayer, engine: TorrentEngine) {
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
                1 -> P2pScreen(engine)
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
fun P2pScreen(engine: TorrentEngine) {
    val ctx = LocalContext.current
    var magnet by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(listOf<TorrentItem>()) }
    var msg by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            runCatching {
                ctx.contentResolver.openInputStream(it)?.use { s -> engine.addTorrentBytes(s.readBytes()) }
            }.onFailure { e -> msg = "Error: ${e.message}" }
        }
    }
    LaunchedEffect(Unit) {
        while (true) { list = engine.snapshot(); delay(1000) }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        OutlinedTextField(
            magnet, { magnet = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Enlace magnet") }
        )
        Row {
            Button(
                enabled = magnet.startsWith("magnet:"),
                onClick = {
                    runCatching { engine.addMagnet(magnet.trim()); magnet = "" }
                        .onFailure { e -> msg = "Error: ${e.message}" }
                }
            ) { Text("Agregar") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { picker.launch("*/*") }) { Text("Abrir .torrent") }
        }
        if (msg.isNotEmpty()) Text(msg, Modifier.padding(8.dp))
        Text("Las descargas continúan mientras la app esté abierta.", style = MaterialTheme.typography.bodySmall)
        LazyColumn {
            items(list) { t ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(t.name.ifBlank { "Obteniendo datos…" }, maxLines = 1)
                    LinearProgressIndicator(progress = { t.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("${t.percent}% · ${t.kbps} KB/s · ${t.state}", style = MaterialTheme.typography.bodySmall)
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
        files = ctx.getExternalFilesDir(null)?.walkTopDown()
            ?.filter { it.isFile && it.extension.lowercase() in exts }?.toList() ?: emptyList()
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
    var files by remember { mutableStateOf(listOf<File>()) }
    val refresh = {
        files = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.listFiles()
            ?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }
    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        OutlinedTextField(
            input, { input = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Enlace o código de Downloader") }
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = input.isNotBlank() && !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        msg = try {
                            val url = LinkDownload.resolve(input)
                            val name = LinkDownload.download(ctx, url)
                            input = ""
                            "Descargando $name desde ${Uri.parse(url).host} (mira la notificación)"
                        } catch (e: Exception) { "Error: ${e.message}" }
                        busy = false
                    }
                }
            ) { Text("Descargar") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { refresh() }) { Text("Actualizar lista") }
        }
        if (msg.isNotEmpty()) Text(msg, Modifier.padding(8.dp))
        Text("Descargas:", Modifier.padding(top = 8.dp))
        LazyColumn {
            items(files) { f ->
                Text(
                    "${f.name} · ${f.length() / 1024} KB",
                    Modifier.padding(vertical = 4.dp), maxLines = 1
                )
            }
        }
    }
}
