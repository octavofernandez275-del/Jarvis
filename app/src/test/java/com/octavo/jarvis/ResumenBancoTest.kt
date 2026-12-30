package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test

class ResumenBancoTest {
    private val csv = listOf(
        "hora_ms,origen,args,ttft_peticion_ms,total_peticion_ms,tok_s,ram_pico_mb",
        "10,sencilla-p1,\"a,b\",1000,4000,5.0,900",
        "11,sencilla-p2,\"a,b\",3000,6000,7.0,950",
        "12,optimizar-4,\"a,b\",9000,9000,1.0,999",
        "1,larga-p1,\"a,b\",9000,9000,1.0,999"
    )

    @Test fun promediaSoloElBenchmarkDeEstaEjecucion() {
        val d = ResumenBanco.leer(csv, 5)!!
        assertEquals(2000.0, d.primeraMs, 0.01)
        assertEquals(5000.0, d.totalMs, 0.01)
        assertEquals(6.0, d.tokS, 0.01)
        assertEquals(950L, d.ramPicoMb)
    }

    @Test fun unaDiferenciaPequenaNoSeVendeComoMejora() {
        val a = ResumenBanco.Datos(0.0, 10000.0, 0.0, 0)
        val b = ResumenBanco.Datos(0.0, 9800.0, 0.0, 0)
        assertEquals("sin cambio claro (de 10.0 a 9.8 s).", ResumenBanco.comparar(a, b))
    }
}
