package com.octavo.jarvis

import java.io.File

/** Funciones nativas de libjarvismnn.so (app/src/main/cpp/jarvis_mnn.cpp). */
object MnnNativo {
    external fun cargar(ruta: ByteArray, config: ByteArray): Long
    external fun liberar(motor: Long)
    external fun generar(motor: Long, roles: Array<ByteArray>, textos: Array<ByteArray>, tope: Int, oyente: OyenteMnn): LongArray?
}

fun interface OyenteMnn {
    /** Bytes UTF-8 completos; devolver false detiene la generación. */
    fun trozo(bytes: ByteArray): Boolean
}

/** Un modelo MNN cargado. Sin Android: se prueba en la JVM contra la biblioteca real. */
class SesionMnn private constructor(private var motor: Long) {
    class Resultado(val entrada: Int, val salida: Int, val prefillMs: Double, val generacionMs: Double, val cancelado: Boolean)

    @Synchronized
    fun generar(mensajes: List<Pair<String, String>>, tope: Int, seguir: (String) -> Boolean): Resultado {
        check(motor != 0L) { "el motor MNN está cerrado" }
        var fallo: Throwable? = null          // una excepción de Kotlin no debe cruzar el código nativo
        val r = MnnNativo.generar(motor, mensajes.map { it.first.toByteArray() }.toTypedArray(),
            mensajes.map { it.second.toByteArray() }.toTypedArray(), tope,
            OyenteMnn { b -> try { seguir(String(b, Charsets.UTF_8)) } catch (e: Throwable) { fallo = e; false } })
        fallo?.let { throw it }
        checkNotNull(r) { "MNN no pudo generar la respuesta" }
        check(r[4] != 4L) { "MNN informó un error interno" }
        return Resultado(r[0].toInt(), r[1].toInt(), r[2] / 1000.0, r[3] / 1000.0, r[4] == 3L)
    }

    @Synchronized
    fun cerrar() {
        if (motor != 0L) MnnNativo.liberar(motor)
        motor = 0
    }

    companion object {
        val ARCHIVOS = listOf("config.json", "llm_config.json", "llm.mnn", "llm.mnn.weight")

        /** Lo que falta en la carpeta para que sea un modelo MNN completo. */
        fun faltan(dir: File): List<String> = ARCHIVOS.filter { !File(dir, it).isFile } +
            if (File(dir, "tokenizer.mtok").isFile || File(dir, "tokenizer.txt").isFile) emptyList() else listOf("tokenizer.mtok o tokenizer.txt")

        fun configuracion(hilos: Int): String =
            """{"backend_type":"cpu","thread_num":$hilos,"precision":"low","memory":"low",""" +
            """"temperature":0.4,"jinja":{"context":{"enable_thinking":false}}}"""

        fun abrir(dir: File, hilos: Int): SesionMnn {
            val falta = faltan(dir)
            require(falta.isEmpty()) { "faltan archivos: ${falta.joinToString()}" }
            val m = MnnNativo.cargar(File(dir, "config.json").path.toByteArray(), configuracion(hilos).toByteArray())
            check(m != 0L) { "MNN no pudo cargar el modelo" }
            return SesionMnn(m)
        }
    }
}
