package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test

class EnsayoTest {
    private fun par(h: Ensayo.Hilos) = h.generar to h.leer
    @Test fun porDefectoCuatroSeis() = assertEquals(4 to 6, par(Ensayo.hilos(null, null, false)))
    @Test fun criticoReduce() = assertEquals(2 to 4, par(Ensayo.hilos(null, null, true)))
    @Test fun manualManda() = assertEquals(6 to 6, par(Ensayo.hilos(6, 6, false)))
    @Test fun criticoTambienConManual() = assertEquals(1 to 4, par(Ensayo.hilos(2, 6, true)))
}
