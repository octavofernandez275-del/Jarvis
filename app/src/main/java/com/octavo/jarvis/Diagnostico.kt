package com.octavo.jarvis

import java.io.File

/** Muestra los argumentos que de verdad recibió el llama-server en marcha (leídos del sistema, no de los ajustes). */
object Diagnostico {
    fun motor(elegido: String): String {
        val lineas = File("/proc").listFiles().orEmpty().filter { it.name.all(Char::isDigit) }.mapNotNull { d ->
            val partes = runCatching { File(d, "cmdline").readText().split('\u0000').filter { it.isNotEmpty() } }.getOrNull()
            if (partes?.firstOrNull()?.endsWith("libllama_server.so") != true) null
            else "PID ${d.name}: " + partes.drop(1).joinToString(" ") { it.substringAfterLast('/') }
        }
        return "Experimento elegido: $elegido. Último arranque: ${Engine.experimentoActivo}.\n" +
            if (lineas.isEmpty()) "No hay ningún motor en marcha." else lineas.joinToString("\n")
    }
}
