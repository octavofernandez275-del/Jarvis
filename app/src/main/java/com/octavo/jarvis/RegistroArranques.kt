package com.octavo.jarvis

import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.io.File

/** Anota cada preparación del motor para comparar antes y después con datos, no de memoria. */
object RegistroArranques {
    data class Arranque(val version: String, val tipo: String, val motorMs: Long, val preparacionMs: Long,
        val desdeAbrirMs: Long, val disco: String, val ramLibreMb: Long, val grados: Float)

    @Volatile private var primero = true

    private fun archivo(ctx: Context) = File(ctx.filesDir, "arranques.csv")

    @Synchronized
    fun anotar(ctx: Context, motorMs: Long, preparacionMs: Long, disco: String?) {
        runCatching {
            val frio = primero          // primera preparación desde que Android creó el proceso
            primero = false
            val desdeAbrir = if (frio && Build.VERSION.SDK_INT >= 24)
                SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() else 0L
            val version = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
            val a = Arranque(version, if (frio) "frío" else "recarga", motorMs, preparacionMs, desdeAbrir,
                disco?.substringBefore(" (") ?: "sin caché", Recursos.muestrear(ctx).ramLibreMb, Termico.temperaturaBateria(ctx))
            val f = archivo(ctx)
            val anteriores = if (f.isFile) f.readLines().takeLast(199) else emptyList()
            f.writeText((anteriores + linea(a)).joinToString("\n", postfix = "\n"))
        }
    }

    fun informe(ctx: Context): String = resumir(runCatching { archivo(ctx).readLines() }.getOrDefault(emptyList()))

    fun linea(a: Arranque) = listOf(a.version, a.tipo, a.motorMs, a.preparacionMs, a.desdeAbrirMs,
        a.disco.replace(',', ' '), a.ramLibreMb, a.grados).joinToString(",")

    private fun mediana(v: List<Long>): Double {
        val o = v.sorted()
        return (o[(o.size - 1) / 2] + o[o.size / 2]) / 2000.0     // en segundos
    }

    /** Medianas por versión, tipo y resultado de la caché. Las líneas dañadas se ignoran. */
    fun resumir(lineas: List<String>): String {
        val filas = lineas.mapNotNull { l ->
            val c = l.split(",")
            if (c.size != 8) return@mapNotNull null
            Arranque(c[0], c[1], c[2].toLongOrNull() ?: return@mapNotNull null, c[3].toLongOrNull() ?: return@mapNotNull null,
                c[4].toLongOrNull() ?: 0, c[5], c[6].toLongOrNull() ?: 0, c[7].toFloatOrNull() ?: 0f)
        }
        if (filas.isEmpty()) return "Todavía no hay arranques anotados."
        return filas.groupBy { Triple(it.version, it.tipo, it.disco) }.entries.joinToString("\n") { (k, g) ->
            val abrir = g.map { it.desdeAbrirMs }.filter { it > 0 }
            "%s · %s · %s (%d): motor %.1f s, preparación %.1f s".format(k.first, k.second, k.third, g.size,
                mediana(g.map { it.motorMs }), mediana(g.map { it.preparacionMs })) +
                (if (abrir.isEmpty()) "" else ", desde abrir %.1f s".format(mediana(abrir)))
        }
    }
}
