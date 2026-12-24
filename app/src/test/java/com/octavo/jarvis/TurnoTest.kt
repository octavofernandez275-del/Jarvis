package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class TurnoTest {
    @Test fun nuncaDosALaVez() {
        val dentro = AtomicInteger(); val maximo = AtomicInteger()
        val ids = Collections.synchronizedList(mutableListOf<Long>())
        val contadas = Collections.synchronizedList(mutableListOf<Int>())
        (1..24).map {
            thread {
                Turno.peticion(1) { d ->
                    maximo.accumulateAndGet(dentro.incrementAndGet()) { a, b -> maxOf(a, b) }
                    ids.add(d.id); contadas.add(d.activas); Thread.sleep(3)
                    dentro.decrementAndGet()
                }
            }
        }.forEach { it.join() }
        assertEquals(1, maximo.get())
        assertEquals(24, ids.toSet().size)
        assertTrue(contadas.all { it == 1 })
    }

    @Test fun elBenchmarkNoDejaColarse() {
        val orden = Collections.synchronizedList(mutableListOf<String>())
        lateinit var intruso: Thread
        Turno.reservar(2) {
            intruso = thread { Turno.peticion(2) { orden.add("fondo") } }
            repeat(12) { Turno.peticion(2) { d -> assertEquals(1, d.activas); orden.add("banco"); Thread.sleep(2) } }
        }
        intruso.join()
        assertEquals(List(12) { "banco" } + "fondo", orden)
    }

    @Test fun unErrorLiberaElTurno() {
        runCatching { Turno.peticion<Unit>(3) { error("falla") } }
        val listo = CountDownLatch(1)
        thread { Turno.peticion(3) { d -> assertEquals(1, d.activas); listo.countDown() } }
        assertTrue(listo.await(2, TimeUnit.SECONDS))
    }

    @Test fun motoresDistintosNoSeEsperan() {
        val listo = CountDownLatch(1)
        Turno.reservar(4) {
            thread { Turno.peticion(5) { listo.countDown() } }
            assertTrue(listo.await(2, TimeUnit.SECONDS))
        }
    }
}
