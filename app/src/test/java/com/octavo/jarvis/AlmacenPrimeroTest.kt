package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlmacenPrimeroTest {
    @Test fun separaMemoriaPropiaDeArchivo() {
        assertEquals(2L to 3L, AlmacenPrimero.memoria("Name:\tx\nRssAnon:\t    2048 kB\nRssFile:\t3072 kB\n"))
        assertNull(AlmacenPrimero.memoria("Name:\tx\n"))
    }

    /** Con el formato que escribe de verdad el kernel de la máquina de pruebas. */
    @Test fun leeUnProcesoReal() {
        val f = File("/proc/self/status")
        if (f.canRead()) assertTrue(AlmacenPrimero.memoria(f.readText())!!.first > 0)
    }

    @Test fun comparaLosDosModos() {
        val cab = "hora_ms,version,origen,experimento,tok_leidos,prefill_ms,tok_salida,tok_s,ram_motor_mb"
        fun f(e: String, ms: Int, ram: Int) = "1,v,chat,$e,100,$ms,80,5.0,$ram"
        val r = InformeRendimiento.compararModos(listOf(cab) + List(3) { f("normal", 4000, 2200) } + List(3) { f("sin repack", 8000, 1600) })
        assertTrue(r, r.contains("25") && r.contains("13") && r.contains("2200") && r.contains("1600"))
    }
}
