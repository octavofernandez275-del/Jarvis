package com.octavo.jarvis

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * «Caja negra» de los cierres que NO son errores de Kotlin (esos ya los guarda Assistant): cuando Android mata el proceso
 * por falta de memoria, por abuso de recursos o porque se lo ordenaron, la app no puede avisar en el momento.
 * Android sí lo recuerda: al abrir de nuevo se le pregunta por qué murió el proceso anterior y se anota el motivo real.
 * Así se deja de adivinar por qué «se cierra».
 */
object Cierres {
    private const val PREFS = "cierres"
    private const val ARCHIVO = "cierres.log"

    /** Motivo legible (puro, se prueba en la JVM). Los números son los de ApplicationExitInfo (Android 11+). */
    fun nombre(codigo: Int): String = when (codigo) {
        1 -> "la app terminó por sí misma"
        2 -> "Android la cerró por una señal (SIGKILL u otra)"
        3 -> "Android la cerró por FALTA DE MEMORIA"
        4 -> "error de la app (excepción)"
        5 -> "error nativo (fallo del motor de IA o de una librería)"
        6 -> "la app dejó de responder (ANR)"
        7 -> "falló al iniciarse"
        8 -> "uso excesivo de recursos"
        9 -> "uso excesivo de recursos"
        10 -> "la cerró el usuario desde Recientes / Detener"
        11 -> "el usuario la detuvo desde Ajustes"
        12 -> "se cerró un proceso del que dependía"
        13 -> "otro motivo del sistema"
        14 -> "el sistema la congeló"
        15 -> "se cerró por un cambio de permisos"
        16 -> "se cerró por una actualización"
        else -> "motivo desconocido ($codigo)"
    }

    /**
     * Lee los cierres nuevos desde la última vez, los guarda en el archivo y devuelve una línea para mostrar al usuario
     * (o null si no hubo ninguno ni se puede consultar). Se llama una vez al iniciar la app.
     */
    fun registrarNuevos(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val lista = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val visto = p.getLong("ultimo", 0L)
            val nuevos = lista.filter { it.timestamp > visto }.sortedBy { it.timestamp }
            if (nuevos.isEmpty()) return null
            val f = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
            val dir = File(ctx.filesDir, ARCHIVO)
            for (e in nuevos) {
                val linea = "${f.format(Date(e.timestamp))} · ${nombre(e.reason)} · ${e.description ?: "-"} · RAM del proceso ${e.rss / 1024} MB · proceso ${e.processName}"
                try { dir.appendText(linea + "\n") } catch (_: Exception) {}
                Bus.publicar("cierre.anterior", linea)
            }
            p.edit().putLong("ultimo", nuevos.last().timestamp).apply()
            // Un cierre «normal» (usuario o el propio sistema al actualizar) no merece aviso; los demás sí
            val grave = nuevos.lastOrNull { it.reason in listOf(2, 3, 4, 5, 6, 7, 8, 9, 14) }
            if (grave == null) null else "[Cierre anterior] ${nombre(grave.reason)} (${f.format(Date(grave.timestamp))}). Recuperé la conversación guardada."
        } catch (e: Exception) {
            null
        }
    }

    /** Los últimos cierres anotados, para el comando «por qué te cerraste». */
    fun resumen(ctx: Context): String {
        val l = try { File(ctx.filesDir, ARCHIVO).readLines().takeLast(6) } catch (e: Exception) { emptyList() }
        if (Build.VERSION.SDK_INT < 30) return "Este Android es anterior a la versión 11: el sistema no guarda el motivo de los cierres."
        return if (l.isEmpty()) "No hay cierres anotados desde que se instaló esta versión." else "Últimos cierres que Android anotó:\n" + l.joinToString("\n")
    }
}
