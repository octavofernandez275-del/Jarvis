package com.octavo.jarvis

import org.junit.Assert.assertTrue
import org.junit.Test

class InformeRendimientoTest {
    private val cab = "hora_ms,version,origen,experimento,pid,tok_leidos,prefill_ms,tok_salida,tok_s,carga_ms,args"
    private fun fila(hora: Int, v: String, tok: Double) = "$hora,$v,chat,normal,$hora,100,4000,80,$tok,20000,\"-t 6, x\""

    @Test fun marcaLaRegresion() {
        val r = InformeRendimiento.resumir(listOf(cab) + (1..3).map { fila(it, "a", 6.0) } + (4..6).map { fila(it, "b", 4.0) } + "roto,1")
        assertTrue(r, r.startsWith("Versión b frente a a"))
        assertTrue(r, r.lines()[1].contains("REGRESIÓN"))
        assertTrue(r, r.lines()[2].endsWith("igual"))
    }

    @Test fun pocasMuestrasNoJuzgan() {
        val r = InformeRendimiento.resumir(listOf(cab, fila(1, "a", 6.0)))
        assertTrue(r, r.contains("faltan muestras"))
    }

    /** Solo al ejecutarlo a mano con un archivo real. */
    @Test fun archivoReal() {
        System.getProperty("mediciones")?.let { println(InformeRendimiento.resumir(java.io.File(it).readLines())) }
    }
}
