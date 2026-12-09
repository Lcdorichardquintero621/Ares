package com.musicalibre.app

import android.content.Context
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
