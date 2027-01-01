package com.octavo.jarvis

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

/**
 * Una sola petición a la vez por motor (llama-server arranca con -np 1: las demás harían cola igual).
 * Orden de llegada. El mismo hilo puede volver a entrar, así el benchmark se reserva el motor entero.
 */
object Turno {
    private val cerrojos = ConcurrentHashMap<Int, ReentrantLock>()
    private val activas = ConcurrentHashMap<Int, AtomicInteger>()
    private val ids = AtomicLong()

    class Datos(val id: Long, val esperaMs: Long, val activas: Int)

    fun <T> reservar(puerto: Int, accion: () -> T): T {
        val c = cerrojos.getOrPut(puerto) { ReentrantLock(true) }
        c.lock()
        try { return accion() } finally { c.unlock() }
    }

    /** Hace [accion] solo si el motor está libre ahora mismo; false = está respondiendo y no se espera. */
    fun intentar(puerto: Int, accion: () -> Unit): Boolean {
        val c = cerrojos.getOrPut(puerto) { ReentrantLock(true) }
        if (!c.tryLock()) return false
        try { accion() } finally { c.unlock() }
        return true
    }

    fun <T> peticion(puerto: Int, accion: (Datos) -> T): T {
        val llegada = System.nanoTime()
        return reservar(puerto) {
            val contador = activas.getOrPut(puerto) { AtomicInteger() }
            val n = contador.incrementAndGet()
            try { accion(Datos(ids.incrementAndGet(), (System.nanoTime() - llegada) / 1_000_000, n)) }
            finally { contador.decrementAndGet() }
        }
    }
}
