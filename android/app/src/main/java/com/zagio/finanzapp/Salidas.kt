package com.zagio.finanzapp

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lee el historial que guarda Android de por qué se cerraron los procesos de la app (Android 11+).
 * A diferencia de Fallos, incluye cierres nativos, del motor web y por memoria.
 * Devuelve un informe con los cierres anómalos que aún no se han enseñado, o null.
 */
object Salidas {
    private val NORMALES = setOf(
        ApplicationExitInfo.REASON_EXIT_SELF,
        ApplicationExitInfo.REASON_USER_REQUESTED,
        ApplicationExitInfo.REASON_USER_STOPPED,
        ApplicationExitInfo.REASON_PACKAGE_UPDATED,
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
        ApplicationExitInfo.REASON_FREEZER
    )

    fun informe(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return leer(ctx)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun leer(ctx: Context): String? {
        return try {
            val prefs = ctx.getSharedPreferences("fallos", Context.MODE_PRIVATE)
            val visto = prefs.getLong("visto", 0L)
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val lista = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 16)
            val ultimo = lista.maxOfOrNull { it.timestamp } ?: visto
            prefs.edit().putLong("visto", maxOf(ultimo, visto)).apply()
            val malas = lista.filter { it.timestamp > visto && it.reason !in NORMALES }
                .sortedByDescending { it.timestamp }
            if (malas.isEmpty()) return null
            val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
            val sb = StringBuilder("Cierres registrados por Android (${malas.size}):\n")
            malas.take(4).forEach { e ->
                sb.append("\n• ").append(fmt.format(Date(e.timestamp))).append(" · ").append(nombre(e.reason))
                    .append(" (").append(e.reason).append(")")
                    .append("\n  proceso ").append(e.processName)
                    .append(" · estado ").append(e.status)
                    .append(" · importancia ").append(e.importance)
                    .append(" · pss ").append(e.pss / 1024).append(" MB · rss ").append(e.rss / 1024).append(" MB")
                if (!e.description.isNullOrBlank()) sb.append("\n  ").append(e.description)
            }
            // Traza del cierre más reciente que la tenga (nativo o ANR)
            for (e in malas.take(4)) {
                val t = traza(e) ?: continue
                sb.append("\n\nTraza (").append(nombre(e.reason)).append("):\n").append(t)
                break
            }
            sb.toString()
        } catch (e: Throwable) {
            "No se pudo leer el historial de cierres: $e"
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun traza(e: ApplicationExitInfo): String? = try {
        val bytes = e.traceInputStream?.use { s ->
            val buf = ByteArray(512 * 1024)
            var n = 0
            while (n < buf.size) {
                val r = s.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            buf.copyOf(n)
        }
        if (bytes == null || bytes.isEmpty()) null
        else {
            // Los cierres nativos vienen en binario: se sacan los trozos de texto legibles
            val out = StringBuilder()
            val cur = StringBuilder()
            for (b in bytes) {
                val c = b.toInt() and 0xff
                if (c in 32..126 || c == 10) cur.append(c.toChar())
                else {
                    if (cur.length >= 6) out.append(cur.toString().trim()).append('\n')
                    cur.setLength(0)
                }
                if (out.length > 5000) break
            }
            if (cur.length >= 6) out.append(cur.toString().trim())
            out.toString().take(5000).ifBlank { null }
        }
    } catch (ex: Throwable) {
        null
    }

    private fun nombre(r: Int): String = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "Error de Java/Kotlin"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Error nativo"
        ApplicationExitInfo.REASON_ANR -> "La app no respondía (ANR)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Falta de memoria"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Uso excesivo de recursos"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Fallo al iniciar"
        ApplicationExitInfo.REASON_SIGNALED -> "Señal del sistema"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "Murió un proceso del que depende"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "Cambio de permisos"
        ApplicationExitInfo.REASON_OTHER -> "Otro motivo del sistema"
        else -> "Motivo desconocido"
    }
}
