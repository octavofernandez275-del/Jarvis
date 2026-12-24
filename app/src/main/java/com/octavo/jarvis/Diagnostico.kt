package com.octavo.jarvis

import java.io.File

/** Muestra los argumentos que de verdad recibió el llama-server en marcha (leídos del sistema, no de los ajustes). */
object Diagnostico {
    class Proceso(val pid: String, val args: String) {
        fun valor(opcion: String): String = args.split(' ').let { a -> a.lastIndexOf(opcion).let { if (it >= 0) a.getOrElse(it + 1) { "" } else "" } }
    }

    internal fun procesos(): List<Proceso> = File("/proc").listFiles().orEmpty().filter { it.name.all(Char::isDigit) }.mapNotNull { d ->
        val partes = runCatching { File(d, "cmdline").readText().split('\u0000').filter { it.isNotEmpty() } }.getOrNull()
        if (partes?.firstOrNull()?.endsWith("libllama_server.so") != true) null
        else Proceso(d.name, partes.drop(1).joinToString(" ") { it.substringAfterLast('/') })
    }

    /** El llama-server que atiende ese puerto. */
    fun proceso(puerto: Int): Proceso = procesos().firstOrNull { it.valor("--port") == puerto.toString() } ?: Proceso("", "")

    fun motor(elegido: String): String {
        val lineas = procesos().map { "PID ${it.pid}: ${it.args}" }
        val h = Engine.arranque
        return "Experimento elegido: $elegido. Último arranque: ${Engine.experimentoActivo}.\n" +
            "Hilos pedidos ${h.pedidoG}/${h.pedidoL}, aplicados ${h.generar}/${h.leer}" +
            (if (h.critico) " (reducidos por temperatura crítica)" else "") + ".\n" +
            if (lineas.isEmpty()) "No hay ningún motor en marcha." else lineas.joinToString("\n")
    }
}
