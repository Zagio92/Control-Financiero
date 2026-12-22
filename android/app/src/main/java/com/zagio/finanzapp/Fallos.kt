package com.zagio.finanzapp

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de fallos. Si la app se cierra por un error, guarda qué pasó en un archivo
 * y en el siguiente arranque se enseña para poder copiarlo y arreglarlo.
 * Mientras haya un fallo sin ver, la app arranca en modo seguro (sin avisos de cobro).
 */
object Fallos {
    private const val ARCHIVO = "ultimo_fallo.txt"
    private var instalado = false

    fun instalar(ctx: Context) {
        if (instalado) return
        instalado = true
        val app = ctx.applicationContext
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { hilo, e ->
            try { guardar(app, "Cierre en el hilo ${hilo.name}", e) } catch (ignorado: Throwable) {}
            if (anterior != null) anterior.uncaughtException(hilo, e)
            else { android.os.Process.killProcess(android.os.Process.myPid()); kotlin.system.exitProcess(10) }
        }
    }

    /** Apunta un error. Los que no cierran la app se guardan solo si no hay ya uno pendiente. */
    fun guardar(ctx: Context, donde: String, e: Throwable?, cerrado: Boolean = true) {
        val f = File(ctx.filesDir, ARCHIVO)
        if (!cerrado && f.exists()) return
        val sw = StringWriter()
        e?.printStackTrace(PrintWriter(sw))
        val version = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        } catch (ignorado: Throwable) { "?" }
        val txt = "FinanzApp $version · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · " +
            "${Build.MANUFACTURER} ${Build.MODEL}\n" +
            SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(Date()) + " · $donde" +
            (if (cerrado) "" else " (la app no se cerró)") + "\n\n" + sw.toString().take(6000)
        f.writeText(txt)
    }

    /** Devuelve el último fallo y lo borra, o null si no hay. */
    fun recoger(ctx: Context): String? {
        val f = File(ctx.filesDir, ARCHIVO)
        if (!f.exists()) return null
        val t = try { f.readText() } catch (ignorado: Throwable) { null }
        f.delete()
        return t
    }
}
