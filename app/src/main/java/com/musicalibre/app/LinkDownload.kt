package com.musicalibre.app

import android.app.DownloadManager
import android.content.Context
import android.provider.MediaStore
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class FileInfo(val url: String, val name: String, val size: Long, val mime: String, val note: String = "")
data class DlState(val status: Int, val done: Long, val total: Long, val reason: Int)

object LinkDownload {
    // Opcional: TU propio archivo de códigos (JSON), por ejemplo en GitHub (enlace "raw"):
    // {"1234": "https://sitio.com/archivo.apk"}
    // Si lo dejas vacío, los códigos se buscan solo en el acortador de Downloader (aftv.news).
    const val CODES_URL = ""

    private const val UA = "Mozilla/5.0 (Linux; Android 13) Ares/1.0"
    private val codeRegex = Regex("^(?:https?://)?(?:go\\.aftvnews\\.com/|aftv\\.news/)?(\\d{3,10})$")

    // ---------- 1) Enlace o código -> enlace ----------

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
        return runCatching {
            val c = URL("https://aftv.news/$code+").openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", UA)
            val html = c.inputStream.bufferedReader().use { it.readText() }
            Regex("Destination URL[\\s\\S]*?(https?://[^\\s\"'<>]+)").find(html)?.groupValues?.get(1)
        }.getOrNull()
    }

    // ---------- 2) Enlace -> nombre, tamaño, tipo (con soporte para páginas de MediaFire) ----------

    suspend fun inspect(url0: String): FileInfo = withContext(Dispatchers.IO) {
        var url = url0
        repeat(3) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = true
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", UA)
            val mime = (c.contentType ?: "").substringBefore(";").trim().lowercase()
            val len = c.contentLengthLong
            val finalUrl = c.url.toString()
            val disp = c.getHeaderField("Content-Disposition")
            if (mime == "text/html") {
                val html = c.inputStream.bufferedReader().use { it.readText() }
                val direct = directFromPage(finalUrl, html)
                if (direct != null && direct != url) { url = direct; return@repeat }
                return@withContext FileInfo(
                    finalUrl, nameFrom(finalUrl, disp, mime), len, mime,
                    "Este enlace es una página web, no un archivo directo."
                )
            }
            c.disconnect()
            return@withContext FileInfo(finalUrl, nameFrom(finalUrl, disp, mime), len, mime)
        }
        throw IllegalStateException("No se pudo obtener el archivo")
    }

    private fun directFromPage(pageUrl: String, html: String): String? {
        if (!pageUrl.contains("mediafire.com")) return null
        Regex("https?://download[0-9]*\\.mediafire\\.com/[^\"'\\s<>]+").find(html)?.value
            ?.let { return it.replace("&amp;", "&") }
        Regex("data-scrambled-url=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?.let { return String(Base64.decode(it, Base64.DEFAULT)).trim() }
        return null
    }

    fun nameFrom(url: String, disp: String?, mime: String): String {
        var name: String? = null
        if (disp != null) {
            name = Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
                .find(disp)?.groupValues?.get(1)?.let { Uri.decode(it) }
        }
        if (name.isNullOrBlank()) {
            name = Uri.parse(url).pathSegments.lastOrNull { it != "file" && it != "download" } ?: "archivo"
        }
        var clean = name.replace(Regex("[^\\p{L}\\p{N} ._()\\[\\]-]"), "_").take(120)
        if (!clean.contains('.') && mime == "application/vnd.android.package-archive") clean += ".apk"
        return clean
    }

    fun fmtSize(b: Long): String = when {
        b <= 0 -> "desconocido"
        b < 1024 -> "$b B"
        b < 1048576 -> "${b / 1024} KB"
        b < 1073741824 -> String.format("%.1f MB", b / 1048576.0)
        else -> String.format("%.2f GB", b / 1073741824.0)
    }

    // ---------- 3) Descargar y seguir el progreso ----------

    fun download(
        ctx: Context, info: FileInfo,
        userAgent: String? = null, cookie: String? = null, referer: String? = null
    ): Long {
        ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { File(it, info.name).delete() }
        val req = DownloadManager.Request(Uri.parse(info.url))
            .setTitle(info.name)
            .addRequestHeader("User-Agent", userAgent ?: UA)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, info.name)
        if (!cookie.isNullOrBlank()) req.addRequestHeader("Cookie", cookie)
        if (!referer.isNullOrBlank()) req.addRequestHeader("Referer", referer)
        return (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
    }

    fun progress(ctx: Context, id: Long): DlState {
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
            if (!c.moveToFirst()) DlState(-1, 0, 0, 0)
            else DlState(
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            )
        }
    }

    // ---------- 4) Instalar / abrir ----------

    fun install(ctx: Context, f: File) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun open(ctx: Context, f: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Copia un archivo a Descargas/Ares (visible desde el administrador de archivos). Android 10 o superior. */
    fun exportToDownloads(ctx: Context, f: File): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return runCatching {
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
                ?: "application/octet-stream"
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Ares")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                ?: return@runCatching false
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                f.inputStream().use { it.copyTo(out) }
            }
            true
        }.getOrDefault(false)
    }
}
