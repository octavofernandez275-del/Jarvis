package com.jarvis.chat

import java.text.Normalizer
import java.util.Locale

/** Decide si una pregunta merece "pensar" (más lento, más fiable) o contestarse al instante. */
object Razonar {
    private val rxPalabras = Regex(
        """\b(razona|razonar|piensa|piensalo|analiza|analizame|calcula|calcular|resuelve|resolver|demuestra|""" +
            """paso a paso|por que|porque|explica|explicame|compara|diferencia entre|ventajas|desventajas|""" +
            """conviene|que pasaria|acertijo|logica|ecuacion|probabilidad|porcentaje|cuanto es|cuantos|cuantas|""" +
            """estrategia|pros y contras|mejor opcion|depura|encuentra el error)\b"""
    )
    private val rxCuenta = Regex("""\d+\s*[+\-*/x×÷^%]\s*\d+""")

    private fun plegar(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    fun necesita(texto: String): Boolean {
        val f = plegar(texto.trim())
        if (f.length > 220) return true
        if (rxCuenta.containsMatchIn(f)) return true
        return rxPalabras.containsMatchIn(f)
    }
}
