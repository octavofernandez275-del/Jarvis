package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnfriamientoTest {
    @Test fun entraCalienteYSaleConMargen() {
        assertEquals(true, Enfriamiento.decidir(false, Termico.CALIENTE, 40.5f))
        assertEquals(true, Enfriamiento.decidir(true, Termico.TIBIO, 40f))     // aún no baja lo suficiente
        assertEquals(false, Enfriamiento.decidir(false, Termico.TIBIO, 40f))   // nunca estuvo caliente
        assertEquals(false, Enfriamiento.decidir(true, Termico.TIBIO, 39f))
    }

    @Test fun mascarasDelT7200() {
        assertEquals("3f" to "ff", Enfriamiento.mascaras(listOf(1612, 1612, 1612, 1612, 1612, 1612, 1820, 1820).map { if (it > 1612) 1024 else 400 }))
        assertNull(Enfriamiento.mascaras(List(8) { 1000 }))
    }
}
