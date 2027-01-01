package com.octavo.jarvis

/** Por qué no sirvió la caché guardada: compara, parte por parte, con la clave anterior. */
object MotivoCache {
    private val NOMBRES = listOf("el modelo", "el archivo del modelo", "el archivo del modelo", "el contexto",
        "flash attention", "el experimento", "la APK", "la instrucción base")

    fun explicar(antes: List<String>, ahora: List<String>): String {
        if (antes.size != ahora.size) return "primera vez"
        val cambios = ahora.indices.filter { antes[it] != ahora[it] }.mapNotNull { NOMBRES.getOrNull(it) }.distinct()
        return if (cambios.isEmpty()) "faltaba el archivo o no se pudo leer" else "cambió " + cambios.joinToString(" y ")
    }
}
