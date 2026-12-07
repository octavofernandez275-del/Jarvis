package com.octavo.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Chat con el modelo local EN STREAMING.
 *
 * Dos modos:
 *  - RAPIDO: sin razonamiento extendido. Respuesta inmediata (lo normal en conversación y por voz).
 *  - RAZONAR: el modelo "piensa" antes de contestar (cálculos, lógica, comparaciones).
 *    Lo que piensa NO se muestra ni se dice; solo se avisa con onPensando().
 *    Si piensa tanto que se queda sin texto, se repite la pregunta en modo RAPIDO.
 *
 * Si onToken lanza una excepción (por ejemplo, el usuario interrumpe), se cierra la conexión
 * y llama-server deja de generar.
 */
object Chat {
    enum class Modo { RAPIDO, RAZONAR }

    private const val MAX_TOKENS_RAPIDO = 320
    private const val MAX_TOKENS_RAZONAR = 1400

    fun stream(
        messages: List<Pair<String, String>>,
        modo: Modo = Modo.RAPIDO,
        onPensando: () -> Unit = {},
        onToken: (String) -> Unit
    ) {
        val n = intento(messages, modo, onPensando, onToken)
        if (n > 0) return
        if (modo == Modo.RAZONAR && intento(messages, Modo.RAPIDO, onPensando, onToken) > 0) return
        throw Exception("El modelo no devolvió texto.")
    }

    /** Una petición al servidor. Devuelve cuántos caracteres de respuesta visible llegaron. */
    private fun intento(
        messages: List<Pair<String, String>>,
        modo: Modo,
        onPensando: () -> Unit,
        onToken: (String) -> Unit
    ): Int {
        val pensar = modo == Modo.RAZONAR
        val arr = JSONArray()
        messages.forEach { arr.put(JSONObject().put("role", it.first).put("content", it.second)) }
        val body = JSONObject()
            .put("stream", true)
            .put("temperature", 0.6)
            .put("top_p", if (pensar) 0.95 else 0.9)
            .put("top_k", 20)
            .put("max_tokens", if (pensar) MAX_TOKENS_RAZONAR else MAX_TOKENS_RAPIDO)
            .put("cache_prompt", true)                                                  // reutiliza lo ya procesado
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", pensar))   // razonar solo si hace falta
            .put("messages", arr)

        val c = URL("http://127.0.0.1:${Engine.PORT}/v1/chat/completions").openConnection() as HttpURLConnection
        var total = 0
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 10_000
            c.readTimeout = 240_000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "text/event-stream")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = c.responseCode
            if (code !in 200..299) {
                val err = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw Exception("El servidor respondió $code: ${err.take(300)}")
            }

            val filtro = FiltroPensar()
            var avisado = false
            c.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.substring(5).trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break
                    val j = try { JSONObject(data) } catch (e: Exception) { continue }
                    j.optJSONObject("error")?.let {
                        throw Exception("El servidor informó un error: ${it.optString("message")}")
                    }
                    val ch = j.optJSONArray("choices")?.optJSONObject(0) ?: continue
                    val d = ch.optJSONObject("delta") ?: continue

                    // Razonamiento interno: no se muestra, solo se avisa una vez
                    if (!avisado && !d.isNull("reasoning_content") && d.optString("reasoning_content").isNotEmpty()) {
                        avisado = true
                        onPensando()
                    }
                    if (!d.isNull("content")) {
                        val visible = filtro.entrada(d.optString("content", ""))
                        if (visible.isNotEmpty()) {
                            total += visible.length
                            onToken(visible)
                        }
                    }
                }
            }
            val resto = filtro.fin()
            if (resto.isNotEmpty()) {
                total += resto.length
                onToken(resto)
            }
        } finally {
            c.disconnect()
        }
        return total
    }

    /** Quita los bloques <think>...</think> si el servidor los deja dentro del texto (aunque lleguen partidos). */
    private class FiltroPensar {
        private val sb = StringBuilder()
        private var dentro = false

        fun entrada(t: String): String {
            sb.append(t)
            val out = StringBuilder()
            while (true) {
                if (dentro) {
                    val i = sb.indexOf(CIERRA)
                    if (i >= 0) {
                        sb.delete(0, i + CIERRA.length)
                        dentro = false
                    } else {
                        val guardar = minOf(sb.length, CIERRA.length - 1)
                        sb.delete(0, sb.length - guardar)
                        break
                    }
                } else {
                    val i = sb.indexOf(ABRE)
                    if (i >= 0) {
                        out.append(sb, 0, i)
                        sb.delete(0, i + ABRE.length)
                        dentro = true
                    } else {
                        val retener = prefijoFinal()
                        out.append(sb, 0, sb.length - retener)
                        sb.delete(0, sb.length - retener)
                        break
                    }
                }
            }
            return out.toString()
        }

        /** Lo que quedó retenido al terminar (nada si seguía dentro de un bloque de pensamiento). */
        fun fin(): String {
            val s = if (dentro) "" else sb.toString()
            sb.setLength(0)
            return s
        }

        /** Cuántos caracteres del final podrían ser el comienzo de "<think>". */
        private fun prefijoFinal(): Int {
            val max = minOf(sb.length, ABRE.length - 1)
            for (n in max downTo 1) {
                if (ABRE.startsWith(sb.substring(sb.length - n))) return n
            }
            return 0
        }

        private companion object {
            const val ABRE = "<think>"
            const val CIERRA = "</think>"
        }
    }
}

/** Decide si una pregunta merece "pensar" (más lento, más fiable) o contestarse al instante. */
object Razonar {
    private val rxPalabras = Regex(
        """\b(razona|razonar|piensa|piensalo|analiza|analizame|calcula|calcular|resuelve|resolver|demuestra|""" +
            """paso a paso|por que|porque|explica|explicame|compara|diferencia entre|ventajas|desventajas|""" +
            """conviene|que pasaria|acertijo|logica|ecuacion|probabilidad|porcentaje|cuanto es|cuantos|cuantas|""" +
            """estrategia|pros y contras|mejor opcion|depura|encuentra el error)\b"""
    )
    private val rxCuenta = Regex("""\d+\s*[+\-*/x×÷^%]\s*\d+""")

    fun necesita(texto: String): Boolean {
        val f = Parsers.fold(texto.trim())
        if (f.length > 220) return true
        if (rxCuenta.containsMatchIn(f)) return true
        return rxPalabras.containsMatchIn(f)
    }
}
