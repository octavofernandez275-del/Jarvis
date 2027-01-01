package com.octavo.jarvis

import java.io.File

/**
 * Tras dos intentos seguidos sin éxito deja de intentarlo, hasta que cambie la versión instalada o se reinicie a mano.
 * El intento se anota ANTES de hacerlo, para que también cuente un cierre a mitad.
 */
class GuardiaFallos(private val archivo: File, private val version: Long) {
    private fun previos(): Int {
        val partes = runCatching { archivo.readText().split(" ") }.getOrNull() ?: return 0
        if (partes[0] != version.toString()) return 0
        return partes.getOrNull(1)?.toIntOrNull() ?: 0      // un archivo a medio escribir no bloquea para siempre
    }

    /** false = no intentarlo. */
    fun empezar(): Boolean {
        val n = previos()
        if (n >= 2) return false
        archivo.writeText("$version ${n + 1}")
        return true
    }

    /** El intento se cortó porque nosotros paramos el motor: se descuenta, sin borrar fallos anteriores. */
    fun anular() {
        val n = previos()
        if (n <= 1) archivo.delete() else archivo.writeText("$version ${n - 1}")
    }

    fun exito() { archivo.delete() }
}
