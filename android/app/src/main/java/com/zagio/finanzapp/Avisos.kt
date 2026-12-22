package com.zagio.finanzapp

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Calendar

/**
 * Notificaciones de cobro de los gastos fijos.
 *
 * La web calcula los avisos de los próximos 12 meses y los pasa en JSON:
 * {"hora":9,"avisos":[{"d":"2026-12-28","t":"título","x":"texto"}]}, uno por día como máximo.
 * Aquí se guardan y se programa solo el siguiente; al saltar, muestra el suyo y programa el próximo.
 *
 * La alarma es inexacta a propósito (setAndAllowWhileIdle): un recordatorio de recibos no necesita
 * el minuto justo, y así no hace falta el permiso especial de alarmas exactas de Android 12+.
 */
object Avisos {
    private const val PREFS = "avisos"
    private const val CANAL = "cobros"
    private const val DIA_MS = 24 * 60 * 60 * 1000L

    private class Aviso(val cuando: Long, val dia: String, val titulo: String, val texto: String)

    /** Guarda la lista que manda la web y vuelve a programar. */
    fun guardar(ctx: Context, json: String) {
        try { JSONObject(json) } catch (e: Exception) { return }
        prefs(ctx).edit()
            .putString("lista", json)
            .putLong("desde", System.currentTimeMillis())
            .apply()
        try { programar(ctx) } catch (e: Throwable) { Fallos.guardar(ctx, "Programar avisos", e, cerrado = false) }
    }

    /** Muestra los avisos cuya hora ya llegó (los de hace más de un día se descartan) y programa el siguiente. */
    fun revisar(ctx: Context) = try { revisarYa(ctx) } catch (e: Throwable) {
        Fallos.guardar(ctx, "Revisar avisos", e, cerrado = false)
    }

    private fun revisarYa(ctx: Context) {
        val ahora = System.currentTimeMillis()
        val desde = prefs(ctx).getLong("desde", ahora)
        leer(ctx).filter { it.cuando in (desde + 1)..ahora && ahora - it.cuando < DIA_MS }
            .forEach { try { mostrar(ctx, it) } catch (e: Throwable) { Fallos.guardar(ctx, "Mostrar aviso", e, cerrado = false) } }
        prefs(ctx).edit().putLong("desde", ahora).apply()
        programar(ctx)
    }

    fun permitidos(ctx: Context): Boolean = try {
        NotificationManagerCompat.from(ctx).areNotificationsEnabled() && tienePermiso(ctx)
    } catch (e: Throwable) {
        true // si no se puede saber, no se molesta con el aviso de permiso
    }

    private fun tienePermiso(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun leer(ctx: Context): List<Aviso> {
        val out = ArrayList<Aviso>()
        try {
            val o = JSONObject(prefs(ctx).getString("lista", null) ?: return out)
            val hora = o.optInt("hora", 9)
            val arr = o.optJSONArray("avisos") ?: return out
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                val dia = a.getString("d")
                val p = dia.split("-").map { it.toInt() }
                // Hora local del móvil: si cambia de zona horaria, se recalcula al reprogramar
                val c = Calendar.getInstance().apply {
                    clear()
                    set(p[0], p[1] - 1, p[2], hora, 0, 0)
                }
                out.add(Aviso(c.timeInMillis, dia, a.getString("t"), a.getString("x")))
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return out
    }

    private fun programar(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, AvisosReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val ahora = System.currentTimeMillis()
        val sig = leer(ctx).filter { it.cuando > ahora }.minByOrNull { it.cuando }
        if (sig == null) am.cancel(pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, sig.cuando, pi)
    }

    private fun mostrar(ctx: Context, a: Aviso) {
        if (!tienePermiso(ctx)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canal = NotificationChannel(CANAL, "Cobros de gastos fijos", NotificationManager.IMPORTANCE_DEFAULT)
            canal.description = "Avisa cuando se va a cobrar un gasto fijo"
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(canal)
        }
        val abrir = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CANAL)
            .setSmallIcon(R.drawable.ic_aviso)
            .setColor(0xFF1F3864.toInt())
            .setContentTitle(a.titulo)
            .setContentText(a.texto.replace("\n", " · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(a.texto))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(abrir)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(a.dia.replace("-", "").toInt(), n)
        } catch (e: SecurityException) {
            // Permiso retirado justo ahora: el aviso sigue saliendo dentro de la app
        }
    }
}

/** Salta con la alarma y también al reiniciar el móvil, actualizar la app o cambiar la hora. */
class AvisosReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Avisos.revisar(context)
}
