package com.octavo.jarvis

import android.content.Context
import java.util.concurrent.TimeUnit

/**
 * Con el teléfono caliente pasa el motor YA CARGADO a los núcleos eficientes (sin reiniciar ni recargar el modelo)
 * y lo devuelve a todos cuando se enfría. Genera menos calor a cambio de responder más despacio.
 */
object Enfriamiento {
    private const val VUELVE_BAJO = 39.5f     // histéresis: entra a 40,5 °C (CALIENTE) y no sale hasta bajar de 39,5

    @Volatile private var app: Context? = null
    @Volatile private var pidAplicado = -1
    @Volatile var disponible = true
        private set

    val activo get() = pidAplicado >= 0

    fun iniciar(ctx: Context) { app = ctx.applicationContext }

    fun decidir(activoAhora: Boolean, nivel: Int, grados: Float): Boolean = when {
        nivel >= Termico.CALIENTE -> true
        grados <= 0f || grados < VUELVE_BAJO -> false
        else -> activoAhora
    }

    /** Máscaras (eficientes, todos) en hexadecimal; null si los núcleos son todos iguales. */
    fun mascaras(capacidades: List<Int>): Pair<String, String>? {
        val max = capacidades.maxOrNull() ?: return null
        if (capacidades.size > 62) return null
        var pocos = 0L
        capacidades.forEachIndexed { i, c -> if (c.toLong() * 100 < max.toLong() * 70) pocos = pocos or (1L shl i) }
        if (pocos == 0L) return null
        return java.lang.Long.toHexString(pocos) to java.lang.Long.toHexString((1L shl capacidades.size) - 1)
    }

    /** La llama el motor periódicamente y antes de cada respuesta. */
    @Synchronized
    fun revisar(pid: Int) {
        val ctx = app ?: return
        val (eficientes, todos) = mascaras(Cpu.capacidades() ?: return) ?: return
        // Con un experimento o con núcleos fijos no se toca la afinidad que ya se haya elegido
        val permitido = Ajustes.enfriamiento(ctx) && Experimento.actual(ctx).let { it == "normal" || it == AlmacenPrimero.EXPERIMENTO } && !Ajustes.nucleosFijos(ctx)
        val caliente = permitido && decidir(pidAplicado == pid, Termico.nivel(ctx), Termico.temperaturaBateria(ctx))
        if (caliente) {
            // Se repite en cada revisión para alcanzar también hilos nuevos
            if (fijar(pid, eficientes)) pidAplicado = pid
        } else if (pidAplicado == pid) {
            if (fijar(pid, todos)) pidAplicado = -1
        } else pidAplicado = -1
    }

    private fun fijar(pid: Int, mascara: String): Boolean =
        ejecutar(listOf("taskset", "-ap", mascara, pid.toString()), 2).also { disponible = it }

    /** Primero se espera con límite y solo después se lee: leer antes dejaba el límite sin efecto. */
    fun ejecutar(orden: List<String>, segundos: Long): Boolean {
        var p: java.lang.Process? = null
        return try {
            p = ProcessBuilder(orden).redirectErrorStream(true).start()
            p.waitFor(segundos, TimeUnit.SECONDS) && p.exitValue() == 0     // la salida es de unas pocas líneas
        } catch (_: Exception) {
            false
        } finally {
            p?.destroyForcibly()
        }
    }
}
