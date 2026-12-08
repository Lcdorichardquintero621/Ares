package com.musicalibre.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object LinkDownload {
    // Opcional: TU propio archivo de códigos (JSON), por ejemplo en GitHub (enlace "raw"):
    // {"1234": "https://sitio.com/archivo.apk"}
    // Si lo dejas vacío, los códigos se buscan solo en el acortador de Downloader (aftv.news).
    const val CODES_URL = ""

    private const val UA = "Mozilla/5.0 (Linux; Android 13) Ares/1.0"
    private val codeRegex = Regex("^(?:https?://)?(?:go\\.aftvnews\\.com/|aftv\\.news/)?(\\d{3,10})$")

    /** Acepta un enlace http(s) o un código de Downloader y devuelve el enlace final. */
    suspend fun resolve(input: String): String = withContext(Dispatchers.IO) {
        val s = input.trim()
        val code = codeRegex.find(s)?.groupValues?.get(1)
        if (code == null) {
            if (s.startsWith("http://") || s.startsWith("https://")) return@withContext s
            throw IllegalArgumentException("Escribe un enlace http(s) o un código numérico")
        }
        if (CODES_URL.isNotBlank()) {
            val own = runCatching { fromOwnList(code) }.getOrNull()
            if (own != null) return@withContext own
        }
        fromAftv(code) ?: throw IllegalArgumentException("No se pudo resolver el código $code")
    }

    private fun fromOwnList(code: String): String? {
        val c = URL(CODES_URL).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        return if (json.has(code)) json.getString(code) else null
    }

    private fun fromAftv(code: String): String? {
        // 1) Seguir la redirección de aftv.news/CODIGO y quedarnos con el primer destino externo
        var url = "https://aftv.news/$code"
        repeat(5) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", UA)
            val status = c.responseCode
            val loc = c.getHeaderField("Location")
            c.disconnect()
            if (status in 300..399 && loc != null) {
                val next = URL(URL(url), loc).toString()
                if (!next.contains("aftv.news") && !next.contains("aftvnews.com")) return next
                url = next
            } else return@repeat
        }
        // 2) Respaldo: leer la página de información (aftv.news/CODIGO+)
        return runCatching {
            val c = URL("https://aftv.news/$code+").openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", UA)
            val html = c.inputStream.bufferedReader().use { it.readText() }
            Regex("Destination URL[\\s\\S]*?(https?://[^\\s\"'<>]+)").find(html)?.groupValues?.get(1)
        }.getOrNull()
    }

    fun download(ctx: Context, url: String): String {
        val raw = Uri.parse(url).lastPathSegment?.takeIf { it.isNotBlank() } ?: "archivo"
        val name = raw.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(100)
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle(name)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, name)
        (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
        return name
    }
}
