package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test

class VelocidadTest {
    private fun m(n: Int, leer: Double, generar: Double) = Velocidad.Medida(n, leer, generar)

    @Test fun eligeCadaRepartoPorSeparado() {
        val r = Velocidad.elegir(listOf(m(2, 60.0, 100.0), m(4, 40.0, 130.0), m(6, 30.0, 180.0)))
        assertEquals(2, r.generar)
        assertEquals(6, r.leer)
    }

    @Test fun soloCambiaDeAjusteSiGanaClaro() {
        assertEquals("normal", Velocidad.ganador(mapOf("normal" to 100.0, "poll 100" to 97.0), "normal"))
        assertEquals("poll 100", Velocidad.ganador(mapOf("normal" to 100.0, "poll 100" to 90.0), "normal"))
    }

    @Test fun loQueNoSeSostieneNoSeQueda() {
        assertEquals(true, Velocidad.confirmaSostenido(100.0, 90.0, false, false))
        assertEquals(false, Velocidad.confirmaSostenido(100.0, 98.0, false, false))
        assertEquals(false, Velocidad.confirmaSostenido(100.0, 80.0, false, true))
    }

    @Test fun unaMejoraPequenaNoCambiaNada() {
        val r = Velocidad.elegir(listOf(m(2, 60.0, 98.0), m(4, 29.0, 100.0), m(6, 30.0, 180.0)))
        assertEquals(4, r.generar)
        assertEquals(6, r.leer)
    }
}
