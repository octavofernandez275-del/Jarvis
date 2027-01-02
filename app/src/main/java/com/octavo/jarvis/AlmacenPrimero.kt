package com.octavo.jarvis

import android.content.Context

/**
 * Modo almacenamiento: los pesos se usan directamente desde el GGUF (mmap, sin repack). Esas páginas las puede
 * recuperar Android y volver a leerlas del almacenamiento. Cuesta velocidad de lectura del prompt.
 */
object AlmacenPrimero {
    const val EXPERIMENTO = "sin repack"

    fun activo(ctx: Context) = Experimento.actual(ctx) == EXPERIMENTO

    /** Del texto de /proc/<pid>/status: MB propios (no se pueden soltar) y MB respaldados por archivo. */
    fun memoria(estado: String): Pair<Long, Long>? {
        fun mb(campo: String) = Regex("(?m)^$campo:\\s+(\\d+) kB").find(estado)?.groupValues?.get(1)?.toLong()?.div(1024)
        return (mb("RssAnon") ?: return null) to (mb("RssFile") ?: return null)
    }

    fun informe(ctx: Context): String {
        val m = Engine.estadoProceso()?.let { memoria(it) }
        return "Modo almacenamiento ${if (activo(ctx)) "activado" else "desactivado"}." +
            if (m == null) " El motor no está en marcha." else
                "\nRAM propia del motor: ${m.first} MB\nLeído del archivo (recuperable por Android): ${m.second} MB"
    }
}
