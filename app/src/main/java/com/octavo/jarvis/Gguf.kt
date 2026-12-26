package com.octavo.jarvis

import java.io.BufferedInputStream
import java.io.File

/** Revisión de la estructura de un GGUF (sin Android, para poder probarla en la JVM). */
object Gguf {
    class Info(val version: Int, val arquitectura: String, val meta: Map<String, String> = emptyMap(),
               val parametros: Long = 0, val tipos: Map<Int, Long> = emptyMap())

    /** Tipo de tensor -> (elementos por bloque, bytes por bloque). Un tipo desconocido solo se comprueba por su inicio. */
    private val TIPOS = mapOf(
        0 to (1 to 4), 1 to (1 to 2), 2 to (32 to 18), 3 to (32 to 20), 6 to (32 to 22), 7 to (32 to 24),
        8 to (32 to 34), 10 to (256 to 84), 11 to (256 to 110), 12 to (256 to 144), 13 to (256 to 176),
        14 to (256 to 210), 15 to (256 to 292), 24 to (1 to 1), 25 to (1 to 2), 26 to (1 to 4), 30 to (1 to 2)
    )

    private class Lector(private val e: java.io.InputStream) {
        var pos = 0L
        fun byte(): Int { val b = e.read(); require(b >= 0) { "el archivo está cortado" }; pos++; return b }
        fun entero(n: Int): Long { var v = 0L; for (i in 0 until n) v = v or (byte().toLong() shl (8 * i)); return v }
        fun saltar(n: Long) {
            var falta = n
            while (falta > 0) {
                val s = e.skip(falta)
                if (s > 0) { falta -= s; pos += s } else { byte(); falta-- }
            }
        }
        fun texto(): String {
            val n = entero(8)
            require(n in 0..16_000_000) { "metadatos dañados" }
            val b = ByteArray(n.toInt()) { byte().toByte() }
            return String(b, Charsets.UTF_8)
        }
    }

    private fun ancho(tipo: Int): Int = when (tipo) {
        0, 1, 7 -> 1; 2, 3 -> 2; 4, 5, 6 -> 4; 10, 11, 12 -> 8
        else -> throw IllegalArgumentException("metadatos dañados")
    }

    /** Lanza IllegalArgumentException con el motivo si el archivo no sirve. */
    fun inspeccionar(f: File): Info = BufferedInputStream(f.inputStream(), 1 shl 16).use { entrada ->
        val l = Lector(entrada)
        require(l.entero(4) == 0x46554747L) { "no es un archivo GGUF" }
        val version = l.entero(4).toInt()
        require(version == 2 || version == 3) { "versión GGUF $version no admitida" }
        val tensores = l.entero(8)
        val claves = l.entero(8)
        require(tensores in 1..100_000 && claves in 1..100_000) { "cabecera dañada o sin pesos" }
        var arquitectura = ""
        var tipoGeneral = ""
        var alineacion = 32L
        var partes = 1L
        val meta = HashMap<String, String>()
        val tipos = HashMap<Int, Long>()      // tipo de tensor -> parámetros
        var parametros = 0L
        repeat(claves.toInt()) {
            val clave = l.texto()
            val tipo = l.entero(4).toInt()
            when (tipo) {
                8 -> {
                    val v = l.texto()
                    if (v.length <= 200) meta[clave] = v
                    if (clave == "general.architecture") arquitectura = v
                    if (clave == "general.type") tipoGeneral = v
                }
                9 -> {
                    val sub = l.entero(4).toInt()
                    val n = l.entero(8)
                    require(n in 0..10_000_000) { "metadatos dañados" }
                    if (sub == 8) repeat(n.toInt()) { l.saltar(l.entero(8).also { require(it in 0..16_000_000) { "metadatos dañados" } }) }
                    else l.saltar(n * ancho(sub))
                }
                else -> {
                    val v = l.entero(ancho(tipo))
                    if (tipo != 6 && tipo != 12) meta[clave] = v.toString()      // los decimales no se usan
                    if (clave == "general.alignment") alineacion = v
                    if (clave == "split.count") partes = v
                }
            }
        }
        require(arquitectura.isNotEmpty() && arquitectura != "clip") { "no es un modelo de lenguaje" }
        require(tipoGeneral != "mmproj" && tipoGeneral != "adapter") { "es un complemento ($tipoGeneral), no un modelo completo" }
        require(partes <= 1) { "el modelo está dividido en varias partes; hace falta un único archivo" }
        require(alineacion in 1..4096) { "metadatos dañados" }
        var fin = 0L
        repeat(tensores.toInt()) {
            l.texto()
            val dims = l.entero(4).toInt()
            require(dims in 1..8) { "tabla de pesos dañada" }
            var elementos = 1L
            repeat(dims) { elementos *= l.entero(8) }
            val tipo = l.entero(4).toInt()
            val inicio = l.entero(8)
            require(elementos > 0 && inicio >= 0) { "tabla de pesos dañada" }
            parametros += elementos
            tipos[tipo] = (tipos[tipo] ?: 0L) + elementos
            val t = TIPOS[tipo]
            val bytes = if (t != null) elementos / t.first * t.second else 1L
            fin = maxOf(fin, inicio + bytes)
        }
        val datos = (l.pos + alineacion - 1) / alineacion * alineacion
        require(datos + fin <= f.length()) { "el archivo está incompleto" }
        Info(version, arquitectura, meta, parametros, tipos)
    }

    /** «Qwen3-1.7B-Q4_K_M.gguf» -> «imp-qwen3-1-7b-q4-k-m» (sirve como comando y como nombre de archivo). */
    fun identificador(nombre: String): String {
        val base = nombre.lowercase().removeSuffix(".gguf").replace(Regex("[^a-z0-9]+"), "-").trim('-').take(60).trim('-')
        return "imp-" + base.ifEmpty { "modelo" }
    }
}
