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
