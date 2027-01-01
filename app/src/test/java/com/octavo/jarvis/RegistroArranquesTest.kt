package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistroArranquesTest {
    private fun l(motor: Long, abrir: Long) =
        RegistroArranques.linea(RegistroArranques.Arranque("x-B", "frío", motor, 2000, abrir, "recuperada", 900, 30f))

    @Test fun medianaPorGrupoIgnorandoBasura() {
        val r = RegistroArranques.resumir(listOf(l(10_000, 20_000), "roto", l(30_000, 40_000), l(20_000, 30_000)))
        assertEquals(1, r.lines().size)
        assertTrue(r, r.contains("(3)"))
        assertTrue(r, r.replace(',', '.').contains("motor 20.0 s"))
        assertTrue(r, r.replace(',', '.').contains("desde abrir 30.0 s"))
    }

    @Test fun sinDatos() = assertEquals("Todavía no hay arranques anotados.", RegistroArranques.resumir(emptyList()))
}
