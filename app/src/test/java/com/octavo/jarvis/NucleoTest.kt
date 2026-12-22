package com.octavo.jarvis

import org.junit.Assert.assertTrue
import org.junit.Test

class NucleoTest {
    @Test
    fun bateriaPura() {
        val todas = Pruebas.puras()
        // Cada prueba queda en el log de CI con su resultado (así se ve cuál falla y por qué)
        for (r in todas) println((if (r.ok) "PRUEBA OK    " else "PRUEBA FALLA ") + r.nombre + (if (r.ok) "" else "  =>  " + r.detalle))
        val malas = todas.filter { !it.ok }
        assertTrue("Fallaron " + malas.size + " de " + todas.size + ":\n" + malas.joinToString("\n") { it.nombre + " => " + it.detalle }, malas.isEmpty())
    }
}
