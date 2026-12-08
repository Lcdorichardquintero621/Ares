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
    // Dirección de TU archivo de códigos (JSON), por ejemplo en GitHub:
    // https://raw.githubusercontent.com/TU_USUARIO/TU_REPO/main/codigos.json
    // Formato: {"1234": "https://sitio.com/archivo.apk", "5678": "https://..."}
    const val CODES_URL = ""

    /** Acepta un enlace http(s) o un código numérico y devuelve el enlace final. */
    suspend fun resolve(input: String): String = withContext(Dispatchers.IO) {
        val s = input.trim()
        if (s.startsWith("http://") || s.startsWith("https://")) return@withContext s
        if (s.matches(Regex("\\d{3,10}"))) {
            require(CODES_URL.isNotBlank()) { "Falta configurar CODES_URL en LinkDownload.kt" }
            val c = URL(CODES_URL).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 20000
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            require(json.has(s)) { "Código no encontrado" }
            return@withContext json.getString(s)
        }
        throw IllegalArgumentException("Escribe un enlace http(s) o un código numérico")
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
