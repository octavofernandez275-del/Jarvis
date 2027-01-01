package com.octavo.jarvis

/** Estado del motor, calculado a partir de hechos (no se guarda aparte, así no puede desincronizarse). */
enum class EstadoMotor(val texto: String) {
    APAGADO("apagado"), LIBERADO("liberado por poca memoria"), CARGANDO("cargando el modelo"),
    CARGADO("cargado, sin preparar"), PREPARADO("preparado"), ACTIVO("respondiendo");

    companion object {
        fun de(vivo: Boolean, cargado: Boolean, preparado: Boolean, activo: Boolean, liberado: Boolean) = when {
            !vivo -> if (liberado) LIBERADO else APAGADO
            !cargado -> CARGANDO
            activo -> ACTIVO
            preparado -> PREPARADO
            else -> CARGADO
        }
    }
}

/** Limita las recuperaciones automáticas para que un motor que se cae solo no entre en bucle. */
class LimiteRecuperacion(private val maximo: Int = 2, private val ventanaMs: Long = 10 * 60_000L) {
    private val usadas = ArrayDeque<Long>()

    @Synchronized
    fun permitir(ahoraMs: Long): Boolean {
        while (usadas.isNotEmpty() && ahoraMs - usadas.first() >= ventanaMs) usadas.removeFirst()
        if (usadas.size >= maximo) return false
        usadas.addLast(ahoraMs)
        return true
    }
}

/** Cierra el proceso y espera a que muera, para que su memoria ya esté libre al volver. */
fun cerrarYEsperar(p: Process): Boolean {
    p.destroyForcibly()
    return p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
}

/** Avisa apenas termina el proceso, salvo que lo hayamos cerrado o reemplazado nosotros ([vigente] = false). */
fun vigiarProceso(p: Process, vigente: () -> Boolean, alMorir: () -> Unit): Thread =
    Thread { runCatching { p.waitFor(); if (vigente()) alMorir() } }.apply { isDaemon = true; start() }
