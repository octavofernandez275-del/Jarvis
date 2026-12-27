package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SesionMnnTest {
    @Test fun carpetaIncompleta() {
        val d = Files.createTempDirectory("mnn").toFile()
        assertEquals(5, SesionMnn.faltan(d).size)
        (SesionMnn.ARCHIVOS + "tokenizer.txt").forEach { File(d, it).writeText("x") }
        assertTrue(SesionMnn.faltan(d).isEmpty())
        d.deleteRecursively()
    }

    @Test fun usaLosHilosPedidos() = assertTrue(SesionMnn.configuracion(4).contains("\"thread_num\":4"))
}
