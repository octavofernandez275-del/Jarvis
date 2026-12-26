package com.octavo.jarvis

import java.io.File
import java.util.Locale

/** Qué es un archivo de modelo y hasta dónde puede llegar en este teléfono. Sin Android: se prueba en la JVM. */
object Detector {
    enum class Formato(val nombre: String) {
        GGUF("GGUF"), GGML("GGML antiguo (.bin)"), SAFETENSORS("Safetensors"), PYTORCH("PyTorch"),
        ONNX("ONNX (probable)"), DESCONOCIDO("desconocido")
    }

    /** Un motor declara lo que sabe abrir. Hoy solo hay uno; añadir otro no cambia el detector. */
    class Motor(val nombre: String, val formatos: Set<Formato>, val arquitecturas: Set<String>, val opciones: String)

    val MOTORES = listOf(
        Motor("llama.cpp b13119", setOf(Formato.GGUF), Arquitecturas.LLAMA_CPP, "CPU ARMv8.2 dotprod; sin GPU")
    )

    /** [cabecera] son los primeros bytes (bastan 16); [nombre] solo desempata. */
    fun formato(cabecera: ByteArray, nombre: String): Formato {
        fun le(desde: Int, n: Int): Long {
            var v = 0L
            for (i in 0 until n) v = v or ((cabecera.getOrElse(desde + i) { 0 }.toLong() and 0xff) shl (8 * i))
            return v
        }
        if (cabecera.size < 4) return Formato.DESCONOCIDO
        val magia = le(0, 4)
        val ext = nombre.substringAfterLast('.', "").lowercase()
        return when {
            magia == 0x46554747L -> Formato.GGUF
            magia == 0x67676d6cL || magia == 0x67676d66L || magia == 0x67676a74L -> Formato.GGML
            // safetensors: longitud de 8 bytes y enseguida el JSON
            cabecera.size >= 10 && cabecera[8] == '{'.code.toByte() && le(0, 8) in 2..100_000_000 -> Formato.SAFETENSORS
            magia == 0x04034b50L && ext in setOf("pt", "pth", "bin", "ckpt") -> Formato.PYTORCH      // zip
            cabecera[0] == 0x80.toByte() && cabecera[1] in 2..5 -> Formato.PYTORCH                    // pickle antiguo
            ext == "onnx" && cabecera[0] == 0x08.toByte() -> Formato.ONNX
            else -> Formato.DESCONOCIDO
        }
    }

    private val CUANTIZACION = mapOf(
        0 to "F32", 1 to "F16", 2 to "Q4_0", 3 to "Q4_1", 7 to "Q8_0", 8 to "Q5_0", 9 to "Q5_1", 10 to "Q2_K",
        11 to "Q3_K_S", 12 to "Q3_K_M", 13 to "Q3_K_L", 14 to "Q4_K_S", 15 to "Q4_K_M", 16 to "Q5_K_S",
        17 to "Q5_K_M", 18 to "Q6_K", 19 to "IQ2_XXS", 20 to "IQ2_XS", 21 to "Q2_K_S", 22 to "IQ3_XS",
        23 to "IQ3_XXS", 24 to "IQ1_S", 25 to "IQ4_NL", 26 to "IQ3_S", 27 to "IQ3_M", 28 to "IQ2_S",
        29 to "IQ2_M", 30 to "IQ4_XS", 31 to "IQ1_M", 32 to "BF16", 36 to "TQ1_0", 37 to "TQ2_0"
    )
    private val TIPO_TENSOR = mapOf(0 to "F32", 1 to "F16", 2 to "Q4_0", 8 to "Q8_0", 10 to "Q2_K", 11 to "Q3_K",
        12 to "Q4_K", 13 to "Q5_K", 14 to "Q6_K", 30 to "BF16")

    private val VARIANTES = listOf("instruct", "chat", "base", "thinking", "reasoning", "abliterated",
        "uncensored", "distill", "coder")

    class Ficha(
        val formato: Formato, val bytes: Long, val arquitectura: String = "", val familia: String = "",
        val parametros: Long = 0, val cuantizacion: String = "", val contexto: Long = 0,
        val expertos: Long = 0, val variantes: List<String> = emptyList(), val ramEstimadaMb: Long = 0,
        val motor: String = "", val problema: String = ""
    ) {
        val ejecutable get() = motor.isNotEmpty() && problema.isEmpty()

        /** Niveles por separado; «carga» solo la puede confirmar el teléfono. */
        fun texto(ramTotalMb: Long, cargaComprobada: Boolean): String {
            val l = ArrayList<String>()
            l.add("Formato: ${formato.nombre} · %.2f GB".format(Locale.US, bytes / 1e9))
            if (arquitectura.isNotEmpty()) l.add("Arquitectura: $arquitectura · familia: $familia" +
                (if (parametros > 0) " · %.2f mil M de parámetros".format(Locale.US, parametros / 1e9) else ""))
            if (cuantizacion.isNotEmpty()) l.add("Cuantización: $cuantizacion" +
                (if (contexto > 0) " · contexto máx. $contexto" else "") + (if (expertos > 0) " · MoE ($expertos expertos)" else ""))
            if (variantes.isNotEmpty()) l.add("Variante según el nombre: ${variantes.joinToString()}")
            if (ramEstimadaMb > 0) l.add("RAM estimada: $ramEstimadaMb MB" +
                (if (ramTotalMb > 0 && ramEstimadaMb > ramTotalMb * 7 / 10) " (arriesgado en este teléfono)" else ""))
            l.add(if (ejecutable) "Motor compatible: $motor · carga: ${if (cargaComprobada) "comprobada aquí" else "sin comprobar"}"
                  else "No ejecutable: $problema")
            return l.joinToString("\n")
        }
    }

    private const val CONTEXTO_ESTIMADO = 4096L

    fun analizar(f: File, nombre: String = f.name): Ficha {
        val cabecera = ByteArray(16)
        val leidos = f.inputStream().use { it.read(cabecera) }
        val formato = formato(cabecera.copyOf(maxOf(leidos, 0)), nombre)
        if (formato != Formato.GGUF) return Ficha(formato, f.length(), problema = motivo(formato))
        val info = try { Gguf.inspeccionar(f) } catch (e: IllegalArgumentException) {
            return Ficha(formato, f.length(), problema = e.message ?: "archivo dañado")
        }
        val a = info.arquitectura
        fun num(k: String) = info.meta["$a.$k"]?.toLongOrNull() ?: 0L
        // manda lo que declara el archivo; si no lo declara, el tipo de tensor con más parámetros
        val cuant = info.meta["general.file_type"]?.toIntOrNull()?.let { CUANTIZACION[it] }
            ?: info.tipos.maxByOrNull { it.value }?.key?.let { TIPO_TENSOR[it] ?: "tipo $it" } ?: ""
        val pistas = listOfNotNull(info.meta["general.name"], info.meta["general.basename"], info.meta["general.finetune"], nombre)
            .joinToString(" ").lowercase()
        val motor = MOTORES.firstOrNull { formato in it.formatos && a in it.arquitecturas }
        val soloVectores = a.contains("bert") || a.contains("embedding")
        val capas = num("block_count")
        val cabezas = num("attention.head_count")
        val cabezasKv = num("attention.head_count_kv").takeIf { it > 0 } ?: cabezas
        val ctx = num("context_length")
        // caché KV en F16: capas × contexto × ancho × 2 (K y V) × 2 bytes
        val kv = if (cabezas > 0) capas * minOf(ctx.takeIf { it > 0 } ?: CONTEXTO_ESTIMADO, CONTEXTO_ESTIMADO) *
            (num("embedding_length") / cabezas * cabezasKv) * 4 else 0L
        return Ficha(
            formato, f.length(), a, info.meta["general.basename"] ?: a, info.parametros, cuant, ctx,
            num("expert_count"), VARIANTES.filter { pistas.contains(it) }, (f.length() + kv) / 1_000_000 + 200,
            motor?.nombre ?: "",
            when {
                motor == null -> "la arquitectura «$a» no está en este motor"
                soloVectores -> "es un modelo de vectores (embeddings), no de conversación"
                else -> ""
            }
        )
    }

    fun motivo(f: Formato): String = when (f) {
        Formato.GGML -> "llama.cpp actual ya no abre GGML antiguo; hay que convertirlo a GGUF"
        Formato.SAFETENSORS, Formato.PYTORCH -> "no hay motor para ${f.nombre} en la app; conviértelo a GGUF (en una PC o en línea)"
        Formato.ONNX -> "la app no incluye un motor ONNX"
        else -> "no reconozco este archivo como un modelo"
    }
}
