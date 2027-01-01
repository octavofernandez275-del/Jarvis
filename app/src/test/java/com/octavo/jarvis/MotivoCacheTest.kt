package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test

class MotivoCacheTest {
    private val base = listOf("m", "10", "1", "4096", "auto", "normal", "7", "abc")

    @Test fun explicaElCambio() {
        assertEquals("primera vez", MotivoCache.explicar(emptyList(), base))
        assertEquals("faltaba el archivo o no se pudo leer", MotivoCache.explicar(base, base))
        assertEquals("cambió la APK", MotivoCache.explicar(base, base.toMutableList().also { it[6] = "8" }))
        assertEquals("cambió el archivo del modelo y el contexto",
            MotivoCache.explicar(base, base.toMutableList().also { it[1] = "11"; it[2] = "2"; it[3] = "8192" }))
    }
}
