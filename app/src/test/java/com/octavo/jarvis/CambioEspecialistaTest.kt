package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class CambioEspecialistaTest {
    @Test fun noEsperaSiElOtroEstaRespondiendo() {
        val ocupado = CountDownLatch(1)
        val soltar = CountDownLatch(1)
        val hilo = Thread { Turno.reservar(9901) { ocupado.countDown(); soltar.await() } }.apply { start() }
        ocupado.await()
        var ejecutado = false
        val antes = System.nanoTime()
        assertFalse(Turno.intentar(9901) { ejecutado = true })
        assertTrue((System.nanoTime() - antes) / 1_000_000 < 500)
        assertFalse(ejecutado)
        soltar.countDown(); hilo.join()
        assertTrue(Turno.intentar(9901) { ejecutado = true })
        assertTrue(ejecutado)
    }

    @Test fun alVolverElProcesoYaTerminoDeVerdad() {
        val p = ProcessBuilder("sleep", "30").start()
        assertEquals(true, cerrarYEsperar(p))
        assertEquals(false, p.isAlive)
    }
}
