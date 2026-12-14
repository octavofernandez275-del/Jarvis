package com.octavo.jarvis

import org.junit.Assert.assertTrue
import org.junit.Test

class NucleoTest {
    @Test
    fun bateriaPura() {
        val malas = Pruebas.puras().filter { !it.ok }
        assertTrue(malas.joinToString("\n") { it.nombre + ": " + it.detalle }, malas.isEmpty())
    }
}
