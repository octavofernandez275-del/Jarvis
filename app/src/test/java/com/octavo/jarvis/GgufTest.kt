package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class GgufTest {
    private fun ByteArrayOutputStream.num(v: Long, n: Int) { for (i in 0 until n) write((v shr (8 * i)).toInt() and 0xff) }
    private fun ByteArrayOutputStream.txt(s: String) { num(s.length.toLong(), 8); write(s.toByteArray()) }

    /** GGUF mínimo: un tensor F32 de 8 elementos (32 bytes de datos). */
    private fun gguf(arq: String = "qwen3", magia: String = "GGUF", datos: Int = 32, partes: Int = 1): File {
        val o = ByteArrayOutputStream()
        o.write(magia.toByteArray()); o.num(3, 4); o.num(1, 8); o.num(3, 8)
        o.txt("general.architecture"); o.num(8, 4); o.txt(arq)
        o.txt("tokenizer.ggml.tokens"); o.num(9, 4); o.num(8, 4); o.num(2, 8); o.txt("a"); o.txt("b")
        o.txt("split.count"); o.num(2, 4); o.num(partes.toLong(), 2)
        o.txt("w"); o.num(1, 4); o.num(8, 8); o.num(0, 4); o.num(0, 8)
        while (o.size() % 32 != 0) o.write(0)
        o.write(ByteArray(datos))
        return File.createTempFile("modelo", ".gguf").apply { deleteOnExit(); writeBytes(o.toByteArray()) }
    }

    private fun rechaza(f: File) { assertThrows(IllegalArgumentException::class.java) { Gguf.inspeccionar(f) } }

    @Test fun aceptaUnModeloCompleto() = assertEquals("qwen3", Gguf.inspeccionar(gguf()).arquitectura)
    @Test fun rechazaOtroFormato() = rechaza(gguf(magia = "ZZZZ"))
    @Test fun rechazaCortado() = rechaza(gguf(datos = 31))
    @Test fun rechazaCabeceraCortada() = rechaza(File.createTempFile("cortado", ".gguf").apply { writeText("GGUF") })
    @Test fun rechazaProyectorDeImagen() = rechaza(gguf(arq = "clip"))
    @Test fun rechazaDividido() = rechaza(gguf(partes = 2))
    @Test fun nombreSeguro() = assertEquals("imp-qwen3-1-7b-q4-k-m", Gguf.identificador("Qwen3-1.7B Q4_K_M.GGUF"))
}
