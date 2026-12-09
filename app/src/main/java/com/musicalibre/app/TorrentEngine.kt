package com.musicalibre.app

import android.content.Context
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.FileErrorAlert
import org.libtorrent4j.alerts.ListenFailedAlert
import org.libtorrent4j.alerts.MetadataFailedAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

data class TorrentItem(val name: String, val percent: Int, val kbps: Int, val state: String)

/** Un solo motor para toda la app (vive mientras el proceso esté vivo). */
object Torrents {
    @Volatile private var eng: TorrentEngine? = null

    fun get(ctx: Context): TorrentEngine = eng ?: synchronized(this) {
        // Memoria interna de la app: el motor usa archivos mapeados en memoria (mmap), que fallan en el almacenamiento externo.
        eng ?: TorrentEngine(File(ctx.applicationContext.filesDir, "Torrents")).also { eng = it }
    }

    fun peek(): TorrentEngine? = eng

    fun shutdown() {
        runCatching { eng?.stop() }
        eng = null
    }
}

class TorrentEngine(private val dir: File) {
    private val sm = SessionManager()
    private val handles = CopyOnWriteArrayList<TorrentHandle>()

    init {
        Diag.log("Motor: creando sesión")
        sm.addListener(object : AlertListener {
            override fun types(): IntArray? = null
            override fun alert(alert: Alert<*>) {
                runCatching {
                    when (alert) {
                        is AddTorrentAlert -> { handles.add(alert.handle()); Diag.log("Torrent agregado") }
                        is MetadataReceivedAlert -> Diag.log("Metadatos recibidos")
                        is MetadataFailedAlert -> Diag.log("Metadatos fallaron: ${alert.message()}")
                        is TorrentErrorAlert -> Diag.log("Error de torrent: ${alert.message()}")
                        is FileErrorAlert -> Diag.log("Error de archivo: ${alert.message()}")
                        is ListenFailedAlert -> Diag.log("Error al escuchar el puerto: ${alert.message()}")
                        is TorrentFinishedAlert -> Diag.log("Torrent terminado")
                        else -> {}
                    }
                }
            }
        })
        sm.start()
        Diag.log("Motor: sesión iniciada")
    }

    fun addMagnet(uri: String) {
        Diag.log("Agregando magnet")
        dir.mkdirs()
        sm.download(uri, dir, torrent_flags_t())
    }

    fun addTorrentBytes(bytes: ByteArray) {
        Diag.log("Agregando archivo .torrent (${bytes.size} bytes)")
        dir.mkdirs()
        sm.download(TorrentInfo.bdecode(bytes), dir)
    }

    fun snapshot(): List<TorrentItem> = runCatching {
        handles.filter { it.isValid }.map {
            val s = it.status()
            TorrentItem(s.name(), (s.progress() * 100).toInt(), s.downloadRate() / 1024, s.state().name)
        }
    }.getOrDefault(emptyList())

    fun stop() = sm.stop()
}
