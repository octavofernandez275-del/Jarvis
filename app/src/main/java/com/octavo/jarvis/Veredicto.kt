package com.octavo.jarvis

import java.util.Locale

/** Decide la configuración más rápida (sin Android, para probarlo en la JVM). */
object Veredicto {
    class Fila(val experimento: String, val ronda: Int, val pregunta: String, val entrada: Int, val salida: Int,
               val totalMs: Long, val ttftMs: Long, val tokS: Double)

    private const val MINIMO = 0.03     // diferencias menores del 3 % no deciden nada

    fun decidir(filas: List<Fila>, experimentos: List<String>, rondas: Int, preguntas: Int): String {
        if (filas.size != experimentos.size * rondas * preguntas ||
            filas.map { Triple(it.experimento, it.ronda, it.pregunta) }.toSet().size != filas.size)
            return "SIN GANADOR: faltan filas válidas (${filas.size} de ${experimentos.size * rondas * preguntas})."
        if (filas.groupBy { it.pregunta }.values.any { g -> g.map { it.entrada to it.salida }.toSet().size != 1 })
            return "SIN GANADOR: una misma pregunta tuvo distinta cantidad de tokens."
        class R(val nombre: String, val media: Double, val variacion: Double, val texto: String)
        val r = experimentos.map { e ->
            val suyas = filas.filter { it.experimento == e }
            val totales = suyas.groupBy { it.ronda }.values.map { g -> g.sumOf { it.totalMs }.toDouble() }
            val media = totales.average()
            val variacion = (totales.maxOf { it } - totales.minOf { it }) / media
            val ttft = suyas.map { it.ttftMs }.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
            R(e, media, variacion, String.format(Locale.US, "%s: total %.1f s · TTFT mediano %d ms · %.2f tok/s · variación %.1f %%",
                e, media / 1000, ttft, suyas.map { it.tokS }.average(), variacion * 100))
        }.sortedBy { it.media }
        val margen = (r[1].media - r[0].media) / r[0].media
        val exigido = maxOf(MINIMO, r[0].variacion, r[1].variacion)
        val fallo = if (margen > exigido) String.format(Locale.US, "GANADOR: %s (%.1f %% menos tiempo que %s).", r[0].nombre, margen / (1 + margen) * 100, r[1].nombre)
            else String.format(Locale.US, "SIN GANADOR: %s va delante por %.1f %%, pero hace falta más de %.1f %%.", r[0].nombre, margen * 100, exigido * 100)
        return r.joinToString("\n") { it.texto } + "\n" + fallo
    }
}
