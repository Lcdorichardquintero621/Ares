package com.musicalibre.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Track(val title: String, val artist: String, val url: String, val source: String)

object MusicSearch {
    // Opcional: client_id gratis en developer.jamendo.com. Si lo dejas vacío, solo se busca en Internet Archive.
    private const val JAMENDO_CLIENT_ID = ""

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "Ares/1.0")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    suspend fun search(q: String): List<Track> = coroutineScope {
        val a = async { runCatching { jamendo(q) }.getOrDefault(emptyList()) }
        val b = async { runCatching { archive(q) }.getOrDefault(emptyList()) }
        a.await() + b.await()
    }

    private suspend fun jamendo(q: String): List<Track> = withContext(Dispatchers.IO) {
        if (JAMENDO_CLIENT_ID.isBlank()) return@withContext emptyList()
        val u = "https://api.jamendo.com/v3.0/tracks/?client_id=$JAMENDO_CLIENT_ID&format=json&limit=30" +
            "&audiodownload_allowed=true&search=${enc(q)}"
        val arr = JSONObject(get(u)).getJSONArray("results")
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Track(o.getString("name"), o.getString("artist_name"), o.getString("audiodownload"), "Jamendo")
        }
    }

    private suspend fun archive(q: String): List<Track> = withContext(Dispatchers.IO) {
        val query = "(title:(${q}) OR creator:(${q})) AND mediatype:audio AND licenseurl:*creativecommons.org*"
        val u = "https://archive.org/advancedsearch.php?q=${enc(query)}" +
            "&fl[]=identifier&fl[]=title&fl[]=creator&rows=12&output=json"
        val docs = JSONObject(get(u)).getJSONObject("response").getJSONArray("docs")
        (0 until docs.length()).map { i ->
            async {
                runCatching {
                    val d = docs.getJSONObject(i)
                    val id = d.getString("identifier")
                    val files = JSONObject(get("https://archive.org/metadata/$id")).getJSONArray("files")
                    var name: String? = null
                    for (j in 0 until files.length()) {
                        val n = files.getJSONObject(j).optString("name")
                        if (n.endsWith(".mp3", true)) { name = n; break }
                    }
                    name?.let {
                        Track(
                            d.optString("title", id),
                            d.optString("creator", "Internet Archive"),
                            "https://archive.org/download/$id/${enc(it).replace("+", "%20")}",
                            "Internet Archive"
                        )
                    }
                }.getOrNull()
            }
        }.awaitAll().filterNotNull()
    }

    fun download(ctx: Context, t: Track) {
        val safe = (t.artist + " - " + t.title).replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(80) + ".mp3"
        val req = DownloadManager.Request(Uri.parse(t.url))
            .setTitle(t.title)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_MUSIC, safe)
        (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
    }
}
