package com.octavo.jarvis

/** Hilos del motor: 4 para generar y 6 para leer. Ni batería ni ahorro los cambian; el calor crítico sí. */
object Ensayo {
    const val GENERAR = 4
    const val LEER = 6

    class Hilos(val pedidoG: Int, val pedidoL: Int, val critico: Boolean) {
        val generar = if (critico) (pedidoG - 2).coerceAtLeast(1) else pedidoG
        val leer = if (critico) (pedidoL - 2).coerceAtLeast(1) else pedidoL
    }

    /** Lo elegido a mano («usa N hilos», «benchmark hilos») manda sobre 4/6. */
    fun hilos(manualG: Int?, manualL: Int?, critico: Boolean) = Hilos(manualG ?: GENERAR, manualL ?: LEER, critico)
}
