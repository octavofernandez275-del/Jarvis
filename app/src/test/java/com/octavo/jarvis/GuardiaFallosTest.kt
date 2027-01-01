package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class GuardiaFallosTest {
    private fun archivo() = File.createTempFile("guardia", null).apply { delete(); deleteOnExit() }

    @Test fun dosFallosSeguidosBloquean() {
        val f = archivo()
        assertEquals(true, GuardiaFallos(f, 1).empezar())
        assertEquals(true, GuardiaFallos(f, 1).empezar())    // otra instancia: como tras reiniciar la app
        assertEquals(false, GuardiaFallos(f, 1).empezar())
        assertEquals(false, GuardiaFallos(f, 1).empezar())
    }

    @Test fun unExitoPoneLaCuentaACero() {
        val g = GuardiaFallos(archivo(), 1)
        g.empezar(); g.exito()
        assertEquals(true, g.empezar())
        assertEquals(true, g.empezar())
        assertEquals(false, g.empezar())
    }

    @Test fun otraVersionVuelveAIntentar() {
        val f = archivo()
        repeat(2) { GuardiaFallos(f, 1).empezar() }
        assertEquals(true, GuardiaFallos(f, 2).empezar())
    }

    @Test fun archivoDanadoNoBloquea() {
        for (texto in listOf("", "1", "1 x", "basura")) {
            val f = archivo().apply { writeText(texto) }
            assertEquals(true, GuardiaFallos(f, 1).empezar())
        }
    }
}
