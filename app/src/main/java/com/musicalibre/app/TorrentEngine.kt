package com.musicalibre.app

import android.content.Context
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SettingsPack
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
                        is ListenFailedAlert -> Diag.log(
                            if (alert.message().contains("enum_route"))
                                "Aviso (inofensivo en Android 11+): no se pudo leer la tabla de rutas de red"
                            else "Error al escuchar el puerto: ${alert.message()}"
                        )
                        is TorrentFinishedAlert -> Diag.log("Torrent terminado")
                        else -> {}
                    }
                }
            }
        })
        startSession()
        Diag.log("Motor: sesión iniciada")
    }

    /**
     * Inicia el motor pidiendo, si la librería lo ofrece, un modo de disco que NO usa archivos
     * mapeados en memoria (mmap). Se hace por reflexión para no depender del nombre exacto del método.
     */
    private fun startSession() {
        try {
            val cls = Class.forName("org.libtorrent4j.SessionParams")
            val params = cls.getConstructor(SettingsPack::class.java).newInstance(SettingsPack())
            val noArg = cls.methods.filter { it.parameterCount == 0 }
            Diag.log("Opciones de disco: " + noArg.map { it.name }
                .filter { n -> listOf("posix", "pread", "mmap", "disk", "storage").any { n.contains(it, true) } }
                .distinct())
            val pick = noArg.firstOrNull { it.name.contains("posix", true) && it.name.startsWith("set") }
                ?: noArg.firstOrNull { it.name.contains("pread", true) && it.name.startsWith("set") }
            if (pick != null) {
                pick.invoke(params)
                Diag.log("Disco: usando ${pick.name} (sin mmap)")
            } else {
                Diag.log("Disco: no hay opción sin mmap en esta versión; se usa la predeterminada")
            }
            sm.javaClass.getMethod("start", cls).invoke(sm, params)
        } catch (e: Throwable) {
            Diag.log("Inicio personalizado falló ($e); inicio normal")
            sm.start()
        }
    }

    fun addMagnet(uri: String) {
        Diag.log("Agregando magnet (espacio libre: ${dir.usableSpace / 1048576} MB)")
        dir.mkdirs()
        sm.download(uri, dir, torrent_flags_t())
        Diag.log("download(magnet) devolvió sin error")
    }

    fun addTorrentBytes(bytes: ByteArray) {
        dir.mkdirs()
        Diag.log("Agregando archivo .torrent (${bytes.size} bytes, espacio libre: ${dir.usableSpace / 1048576} MB)")
        val ti = TorrentInfo.bdecode(bytes)
        Diag.log("Torrent leído: ${ti.name()} · ${ti.numFiles()} archivo(s) · ${ti.totalSize() / 1048576} MB")
        sm.download(ti, dir)
        Diag.log("download(.torrent) devolvió sin error")
    }

    fun snapshot(): List<TorrentItem> = runCatching {
        handles.filter { it.isValid }.map {
            val s = it.status()
            TorrentItem(s.name(), (s.progress() * 100).toInt(), s.downloadRate() / 1024, s.state().name)
        }
    }.getOrDefault(emptyList())

    fun stop() = sm.stop()
}
