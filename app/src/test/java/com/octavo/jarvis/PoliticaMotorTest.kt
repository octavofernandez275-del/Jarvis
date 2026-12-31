package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test

class PoliticaMotorTest {
    @Test fun conPocaRamNoSeCargaEnSegundoPlano() {
        assertEquals(false, PoliticaFondo.puedeCargar(3700, false, false, false))
        assertEquals(true, PoliticaFondo.puedeCargar(3700, false, true, false))
        assertEquals(true, PoliticaFondo.puedeCargar(3700, false, false, true))
        assertEquals(true, PoliticaFondo.puedeCargar(7600, false, false, false))
    }

    @Test fun seLiberaSoloOcultoYConPocaMemoria() {
        assertEquals(false, PoliticaFondo.liberar(3700, 500, false, 30_000, false))
        assertEquals(true, PoliticaFondo.liberar(3700, 500, false, 60_000, false))
        assertEquals(false, PoliticaFondo.liberar(3700, 900, false, 600_000, false))
        assertEquals(false, PoliticaFondo.liberar(3700, 500, false, 600_000, true))
        assertEquals(true, PoliticaFondo.liberar(3700, 500, true, 0, true))
    }

    @Test fun elModeloNormalUsaElContextoBase() = assertEquals(4096, PoliticaContextoMotor.elegir(4096, 900, 1.3))
    @Test fun losModelosGrandesTienenTope() {
        assertEquals(16384, PoliticaContextoMotor.elegir(32768, 9000, 2.5))
        assertEquals(8192, PoliticaContextoMotor.elegir(32768, 9000, 5.0))
    }
    @Test fun soloConPocaRamSeLimitaLaCache() {
        assertEquals(listOf("--cache-ram", "256", "--ctx-checkpoints", "8"), MemoriaMotor.argumentos(3700))
        assertEquals(emptyList<String>(), MemoriaMotor.argumentos(7600))
        assertEquals(emptyList<String>(), MemoriaMotor.argumentos(0))
    }
}

class MemoriaJustaTest {
    @org.junit.Test fun conPocaRamLibreBajaElTope() {
        org.junit.Assert.assertEquals("64", MemoriaMotor.argumentos(3700, 960)[1])
        org.junit.Assert.assertEquals("256", MemoriaMotor.argumentos(3700, 1800)[1])
        org.junit.Assert.assertEquals("256", MemoriaMotor.argumentos(3700, 0)[1])   // sin dato: como antes
        org.junit.Assert.assertEquals(emptyList<String>(), MemoriaMotor.argumentos(7600, 960))
    }
}
