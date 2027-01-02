package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrdenConLimiteTest {
    @Test fun unaOrdenColgadaSeCortaATiempo() {
        val antes = System.nanoTime()
        assertEquals(false, Enfriamiento.ejecutar(listOf("sleep", "30"), 1))
        assertTrue((System.nanoTime() - antes) / 1_000_000_000 < 10)
    }

    @Test fun distingueExitoDeFallo() {
        assertEquals(true, Enfriamiento.ejecutar(listOf("true"), 2))
        assertEquals(false, Enfriamiento.ejecutar(listOf("false"), 2))
    }
}
