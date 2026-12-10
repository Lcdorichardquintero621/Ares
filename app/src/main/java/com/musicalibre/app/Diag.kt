package com.musicalibre.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Registro simple en un archivo: guarda los pasos y los errores que cierran la app. */
object Diag {
    private var file: File? = null

    @Synchronized
    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.applicationContext.getExternalFilesDir(null), "ares-log.txt")
        if (f.exists() && f.length() > 200_000) f.delete()
        file = f
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            log("CRASH en ${t.name}: ${Log.getStackTraceString(e)}")
            prev?.uncaughtException(t, e)
        }
        log("--- Ares iniciada ---")
        logPreviousExit(ctx.applicationContext)
    }

    private fun reasonName(r: Int): String = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH (error de Java)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE (falló el motor)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY (poca RAM)"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED (el sistema la cerró)"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_ANR -> "ANR (no respondía)"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        else -> "código $r"
    }

    /** Android 11+: pregunta al sistema por qué murió la app la vez anterior (incluye fallos nativos). */
    private fun logPreviousExit(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val prefs = ctx.getSharedPreferences("ares_diag", Context.MODE_PRIVATE)
            val last = prefs.getLong("last_exit_ts", 0L)
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
                .filter { it.timestamp > last }.sortedBy { it.timestamp }
            for (i in list) {
                log("Cierre anterior: ${reasonName(i.reason)}, estado=${i.status}, ${i.description ?: ""}")
                if (i.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    val bytes = i.traceInputStream?.use { it.readBytes() }
                    if (bytes != null) summarizeTrace(bytes)
                }
            }
            list.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("last_exit_ts", it).apply() }
        }.onFailure { log("No se pudo leer el motivo del cierre anterior: $it") }
    }

    /** El informe del fallo viene en formato binario: sacamos los textos legibles más útiles. */
    private fun summarizeTrace(bytes: ByteArray) {
        val found = linkedSetOf<String>()
        val run = StringBuilder()
        fun flush() {
            if (run.length >= 5) {
                val t = run.toString()
                val keys = listOf("SIG", "abort", "Abort", "fault", ".so", "libtorrent", "_Z", "boost", "std::", "lt::")
                if (keys.any { t.contains(it) }) found.add(t.take(110))
            }
            run.setLength(0)
        }
        for (b in bytes) {
            val c = b.toInt() and 0xff
            if (c in 32..126) run.append(c.toChar()) else flush()
        }
        flush()
        log("Rastro del fallo (${found.size} datos):")
        found.take(35).forEach { log("  $it") }
    }

    fun log(msg: String) {
        Log.d("Ares", msg)
        runCatching {
            val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            file?.appendText("$time $msg\n")
        }
    }

    fun read(): String = runCatching {
        file?.takeIf { it.exists() }?.readLines()?.takeLast(60)?.joinToString("\n") ?: ""
    }.getOrDefault("")

    fun clear() { runCatching { file?.delete() } }
}
