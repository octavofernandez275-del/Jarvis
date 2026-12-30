package com.octavo.jarvis

import android.content.Context

/** Una sola variable del motor cambiada a la vez, para compararla contra «normal» sin recompilar. */
object Experimento {
    val OPCIONES = linkedMapOf(
        "normal" to emptyList<String>(),
        "sin repack" to listOf("--no-repack"),          // pesos directos del archivo: menos RAM propia y otros kernels
        "poll 0" to listOf("--poll", "0", "--poll-batch", "0"),   // generar y leer: con -tb la lectura no hereda --poll
        "lote 128" to listOf("-ub", "128"),             // bloques de lectura más chicos
        "kv q8" to listOf("-ctk", "q8_0", "-ctv", "q8_0"), // caché KV comprimida: revisar también las respuestas
        "poll 100" to listOf("--poll", "100", "--poll-batch", "1"),   // los hilos esperan activos: más calor
        "sin flash" to listOf("-fa", "off")             // atención clásica en vez de flash attention
    )
    private fun p(ctx: Context) = ctx.getSharedPreferences("experimento", Context.MODE_PRIVATE)
    fun actual(ctx: Context): String = p(ctx).getString("nombre", "normal").takeIf { it in OPCIONES } ?: "normal"
    fun fijar(ctx: Context, nombre: String) { p(ctx).edit().putString("nombre", nombre).commit() }
    fun argumentos(ctx: Context): List<String> = OPCIONES.getValue(actual(ctx))
}
