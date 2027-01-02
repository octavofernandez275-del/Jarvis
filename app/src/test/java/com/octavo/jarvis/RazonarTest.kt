package com.octavo.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RazonarTest {
    @Test fun pasoAPasoNoActivaElPensamientoOculto() {
        assertFalse(Razonar.necesita("Explícame paso a paso cómo funciona un motor de cuatro tiempos."))
    }

    @Test fun lasPeticionesExplicitasSiguenActivandolo() {
        for (t in listOf("Razona esto", "Piénsalo bien", "resuélvelo con calma", "analiza a fondo el problema"))
            assertTrue(t, Razonar.necesita(t))
    }
}
