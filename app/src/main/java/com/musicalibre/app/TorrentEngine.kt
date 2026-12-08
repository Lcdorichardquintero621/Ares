package com.musicalibre.app

import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

data class TorrentItem(val name: String, val percent: Int, val kbps: Int, val state: String)

class TorrentEngine(private val dir: File) {
    private val sm = SessionManager()
    private val handles = CopyOnWriteArrayList<TorrentHandle>()

    init {
        sm.addListener(object : AlertListener {
            override fun types(): IntArray = intArrayOf(AlertType.ADD_TORRENT.swig())
            override fun alert(alert: Alert<*>) {
                if (alert is AddTorrentAlert) handles.add(alert.handle())
            }
        })
        sm.start()
    }

    fun addMagnet(uri: String) {
        dir.mkdirs()
        sm.download(uri, dir, torrent_flags_t())
    }

    fun addTorrentBytes(bytes: ByteArray) {
        dir.mkdirs()
        sm.download(TorrentInfo.bdecode(bytes), dir)
    }

    fun snapshot(): List<TorrentItem> = handles.filter { it.isValid }.map {
        val s = it.status()
        TorrentItem(s.name(), (s.progress() * 100).toInt(), s.downloadRate() / 1024, s.state().name)
    }

    fun stop() = sm.stop()
}
