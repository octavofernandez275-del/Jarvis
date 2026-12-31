package com.octavo.jarvis

/** Contexto automático del motor: los topes de siempre según el tamaño del modelo. */
object PoliticaContextoMotor {
    // La RAM libre no recorta nada: antes de cargar el modelo varía mucho y un contexto menor cortaría las conversaciones
    @Suppress("UNUSED_PARAMETER")
    fun elegir(base: Int, libreMb: Long, gbModelo: Double): Int = when {
        gbModelo >= 4.5 -> minOf(base, 8192)
        gbModelo >= 2.2 -> minOf(base, 16384)
        else -> base
    }
}

/** llama-server trae hasta 8192 MiB de caché de prompts y 32 puntos de control: demasiado para 4 GB. */
object MemoriaMotor {
    fun argumentos(ramTotalMb: Long): List<String> =
        if (ramTotalMb in 1L until 4_608L) listOf("--cache-ram", "256", "--ctx-checkpoints", "8") else emptyList()
}
<<<<<<< ours
=======

/** Qué hacer con el modelo cuando Jarvis no está a la vista en un teléfono de poca RAM. */
object PoliticaFondo {
    private const val POCA_RAM_MB = 4_608L
    private const val GRACIA_MS = 60_000L        // cambiar de app un momento no obliga a recargar

    /** En segundo plano no se (re)carga el modelo: esperará a que vuelvas o le hables. */
    fun puedeCargar(ramTotalMb: Long, bajaMemoria: Boolean, aLaVista: Boolean, manosLibres: Boolean) =
        aLaVista || manosLibres || (!bajaMemoria && (ramTotalMb <= 0 || ramTotalMb >= POCA_RAM_MB))

    fun liberar(ramTotalMb: Long, ramLibreMb: Long, bajaMemoria: Boolean, ocultoMs: Long, siempreListo: Boolean) =
        bajaMemoria || (!siempreListo && ramTotalMb in 1L until POCA_RAM_MB && ocultoMs >= GRACIA_MS && ramLibreMb < ramTotalMb / 5)
}
>>>>>>> theirs
