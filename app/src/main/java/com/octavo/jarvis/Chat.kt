package com.octavo.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Chat con el modelo local EN STREAMING: llama a onToken con cada fragmento apenas llega,
 * así se ve el texto y empieza la voz sin esperar la respuesta completa.
 * Es independiente de Engine.kt (que no se toca). Los valores de generación son los de tu Engine actual.
 *
 * Si onToken lanza una excepción (por ejemplo, el usuario interrumpe), se cierra la conexión
 * y llama-server deja de generar.
 */
object Chat {
    private const val TEMPERATURA = 0.6
    // SIN TOPE: -1 = el modelo escribe hasta terminar por sí mismo (llama-server con --context-shift nunca se queda sin lugar).
    private const val SIN_LIMITE = -1
    private const val MAX_TOKENS = SIN_LIMITE
    private const val MAX_LIGERO = 400       // tope de respuesta con el modelo ligero (los modelos muy chicos pueden entrar en bucle)
    private const val MAX_RAZONANDO = 1400   // tope de pensar + responder en modo razonar (en el teléfono cada token cuesta)

    /** A qué servidor se le habla y con qué tope/estilo: el central (8001) o un especialista (8002 charla, 8003 búsqueda). */
    private class Perfil(val puerto: Int, val limite: Int, val chico: Boolean, val fijo: Boolean = false)
    private val CENTRAL = Perfil(Engine.PORT, SIN_LIMITE, false)
    private val LIGERO_CENTRAL = Perfil(Engine.PORT, MAX_LIGERO, true)
    private const val MAX_CHARLA = 450

    // Presupuesto del pedido (sin contar la respuesta): 60 % del contexto a ~3 letras por token; el resto queda para responder.
    // Con la conversación larga se descarta lo MÁS VIEJO automáticamente.
    private val PRESUPUESTO_CHARS get() = Engine.contexto * 3 * 60 / 100

    /**
     * Recorta el historial: conserva los mensajes "system" del principio y los mensajes más recientes que entren
     * en el presupuesto. El último mensaje (lo que se acaba de pedir) nunca se descarta.
     */
    fun recortar(messages: List<Pair<String, String>>): List<Pair<String, String>> {
        val sistema = messages.takeWhile { it.first == "system" }
        val resto = messages.drop(sistema.size)
        var usado = sistema.sumOf { it.second.length }
        if (usado + resto.sumOf { it.second.length } <= PRESUPUESTO_CHARS) return messages   // entra todo: no se toca
        val quedan = ArrayDeque<Pair<String, String>>()
        for (m in resto.asReversed()) {
            if (quedan.isNotEmpty() && usado + m.second.length > PRESUPUESTO_CHARS) break
            quedan.addFirst(m)
            usado += m.second.length
        }
        // Después de lo "system" el modelo espera un mensaje del usuario, no una respuesta suelta
        while (quedan.size > 1 && quedan.first().first == "assistant") quedan.removeFirst()
        return sistema + quedan
    }

    /** Chat normal: usa la temperatura y el largo máximo de siempre. */
    fun stream(messages: List<Pair<String, String>>, onToken: (String) -> Unit): Unit =
        stream(messages, MAX_TOKENS, TEMPERATURA, onToken)

    /** Igual, pero con largo máximo y temperatura propios (lo usan las tareas de Jarvis). */
    fun completar(
        messages: List<Pair<String, String>>, maxTokens: Int, temperatura: Double,
        esquema: JSONObject? = null, onToken: (String) -> Unit = {}
    ): String {
        val sb = StringBuilder()
        stream(messages, maxTokens, temperatura, esquema) { t -> sb.append(t); onToken(t) }
        return sb.toString().trim()
    }

    /** Respuesta del central con tope REAL de tokens (precalentamiento y benchmark). En stream(), el central ignora maxTokens. */
    /** Solo para comparar: sin caché y exactamente [tokens] de salida, para que todas las pruebas hagan el mismo trabajo. */
    fun banco(messages: List<Pair<String, String>>, tokens: Int): Unit =
        ejecutar(messages, tokens, 0.0, null, false, Perfil(Engine.PORT, tokens, false, true), {}) { }

    fun corto(messages: List<Pair<String, String>>, tope: Int, onToken: (String) -> Unit = {}): Unit =
        ejecutar(messages, tope, 0.0, null, false, Perfil(Engine.PORT, tope, false), {}, onToken)

    fun stream(messages: List<Pair<String, String>>, maxTokens: Int, temperatura: Double, onToken: (String) -> Unit): Unit =
        stream(messages, maxTokens, temperatura, null, onToken)

    /** Con esquema, llama-server obliga al modelo a responder un JSON válido con esa forma (incluso un modelo chico). */
    fun stream(
        messages: List<Pair<String, String>>, maxTokens: Int, temperatura: Double,
        esquema: JSONObject?, onToken: (String) -> Unit
    ): Unit = ejecutar(messages, maxTokens, temperatura, esquema, false, CENTRAL, {}, onToken)

    /**
     * Chat que RAZONA antes de contestar (cálculos, lógica, comparaciones). Es más lento: el modelo piensa primero.
     * Lo pensado no se muestra ni se dice; solo se avisa con onPensando(). Si piensa tanto que no llega texto
     * (o el servidor falla antes de responder), repite la pregunta en modo rápido.
     */
    fun streamRazonar(messages: List<Pair<String, String>>, onPensando: () -> Unit, onToken: (String) -> Unit) {
        var salio = false
        try {
            ejecutar(messages, SIN_LIMITE, TEMPERATURA, null, true, CENTRAL, onPensando) { t -> salio = true; onToken(t) }
        } catch (e: Exception) {
            if (salio) throw e      // ya se mostró texto (o el usuario interrumpió): no repetir
            ejecutar(messages, SIN_LIMITE, TEMPERATURA, null, false, CENTRAL, {}, onToken)
        }
    }

    /** Chat con el modelo ligero: respuesta con tope y sin repeticiones. */
    fun streamLigero(messages: List<Pair<String, String>>, onToken: (String) -> Unit) =
        ejecutar(messages, MAX_TOKENS, TEMPERATURA, null, false, LIGERO_CENTRAL, {}, onToken)

    /** Chat con un especialista (charla): respuesta con tope y muestreo propio de un modelo chico. */
    fun streamEn(rol: Motores.Rol, messages: List<Pair<String, String>>, onToken: (String) -> Unit): Unit =
        ejecutar(messages, MAX_CHARLA, 0.8, null, false, Perfil(rol.puerto, MAX_CHARLA, true), {}, onToken)

    /** Respuesta corta y estructurada de un especialista (por ejemplo, la decisión de buscar en internet). */
    fun completarEn(rol: Motores.Rol, messages: List<Pair<String, String>>, maxTokens: Int, esquema: JSONObject): String {
        val sb = StringBuilder()
        ejecutar(messages, maxTokens, 0.2, esquema, false, Perfil(rol.puerto, maxTokens, false), {}) { t -> sb.append(t) }
        return sb.toString().trim()
    }

    /** Tokens que el servidor tuvo que leer en la última respuesta, y cuántos reutilizó de su caché (diagnóstico de la lentitud). */
    @Volatile var ultimoPromptN = 0
    @Volatile var ultimoCacheN = 0
    @Volatile var ultimoPromptMs = 0.0
    @Volatile var ultimoGenN = 0
    @Volatile var ultimoGenMs = 0.0

    private fun ejecutar(
        messages: List<Pair<String, String>>, maxTokens: Int, temperatura: Double,
        esquema: JSONObject?, pensar: Boolean, perfil: Perfil, onPensando: () -> Unit, onToken: (String) -> Unit
    ) {
        Turno.peticion(perfil.puerto) { turno ->
        Hilos.maxima()                 // este hilo (el que espera y entrega la respuesta) con prioridad máxima
        ultimoPromptN = 0
        ultimoCacheN = 0
        ultimoPromptMs = 0.0
        ultimoGenN = 0
        ultimoGenMs = 0.0
        Engine.reforzarPrioridad()     // y los del motor otra vez, por si crearon hilos nuevos
        if (perfil.puerto == Engine.PORT && MotorMnn.cargado) {
            val medida = Medidor.empezar(perfil.puerto, turno)
            try {
                val filtro = FiltroPensar()
                var total = 0
                val tope = if (perfil.limite > 0) perfil.limite else 1024
                val r = MotorMnn.generar(recortar(messages), tope) { bruto ->
                    val t = filtro.entrada(bruto)
                    if (t.isNotEmpty()) { total += t.length; medida.primero(); onToken(t) }
                    true                                   // para cancelar, onToken lanza y SesionMnn detiene MNN
                }
                val resto = filtro.fin()
                if (resto.isNotEmpty()) { total += resto.length; medida.primero(); onToken(resto) }
                ultimoPromptN = r.entrada; ultimoPromptMs = r.prefillMs; ultimoGenN = r.salida; ultimoGenMs = r.generacionMs
                medida.tiempos(r.entrada, 0, r.prefillMs, r.salida, r.generacionMs)
                if (total == 0) throw Exception("El modelo no devolvió texto.")
                medida.completa = true
            } finally {
                medida.terminar()
            }
            return@peticion
        }
        val arr = JSONArray()
        recortar(messages).forEach { arr.put(JSONObject().put("role", it.first).put("content", it.second)) }
        val body = JSONObject()
            .put("stream", true)
            .put("temperature", temperatura)
            .put("max_tokens", if (pensar) MAX_RAZONANDO else perfil.limite)   // sin tope, salvo al razonar (para que no se pierda pensando)
            .put("cache_prompt", !perfil.fijo)                                      // reutilizar lo ya procesado
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", pensar)) // razonamiento extendido solo en streamRazonar
            .put("messages", arr)
        if (perfil.fijo) body.put("ignore_eos", true)
        if (perfil.chico) {
            if (perfil.puerto == Engine.PORT) body.put("presence_penalty", 1.5)   // Qwen 0.8B como central: evita bucles
            else { body.put("top_k", 64); body.put("top_p", 0.95) }              // muestreo recomendado para Gemma
        }
        if (esquema != null) body.put("response_format", JSONObject().put("type", "json_object").put("schema", esquema))

        val medida = Medidor.empezar(perfil.puerto, turno)   // datos propios de esta petición
        val c = URL("http://127.0.0.1:${perfil.puerto}/v1/chat/completions").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 10_000
            c.useCaches = false
            c.readTimeout = 0   // sin tiempo límite: la respuesta puede ser tan larga como haga falta
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "text/event-stream")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = c.responseCode
            if (code !in 200..299) {
                val err = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw Exception("El servidor respondió $code: ${err.take(300)}")
            }

            var total = 0
            var fin = ""
            var avisado = false
            val filtro = if (pensar) FiltroPensar() else null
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
                    j.optJSONObject("timings")?.let { tm ->
                        ultimoPromptN = tm.optInt("prompt_n", 0)
                        ultimoCacheN = tm.optInt("cache_n", 0)
                        ultimoPromptMs = tm.optDouble("prompt_ms", 0.0)
                        ultimoGenN = tm.optInt("predicted_n", 0)
                        ultimoGenMs = tm.optDouble("predicted_ms", 0.0)
                        medida.tiempos(tm.optInt("prompt_n", 0), tm.optInt("cache_n", 0), tm.optDouble("prompt_ms", 0.0),
                            tm.optInt("predicted_n", 0), tm.optDouble("predicted_ms", 0.0))
                    }
                    val ch = j.optJSONArray("choices")?.optJSONObject(0) ?: continue
                    if (!ch.isNull("finish_reason")) fin = ch.optString("finish_reason")
                    val d = ch.optJSONObject("delta")
                    // Razonamiento interno: no se muestra; solo se avisa una vez
                    if (pensar && !avisado && d != null && !d.isNull("reasoning_content") &&
                        d.optString("reasoning_content").isNotEmpty()) {
                        avisado = true
                        onPensando()
                    }
                    // El primer fragmento trae content = null: se ignora
                    if (d != null && !d.isNull("content")) {
                        val bruto = d.optString("content", "")
                        val t = if (filtro != null) filtro.entrada(bruto) else bruto
                        if (t.isNotEmpty()) {
                            total += t.length
                            medida.primero()
                            onToken(t)
                        }
                    }
                }
            }
            if (filtro != null) {
                val resto = filtro.fin()
                if (resto.isNotEmpty()) { total += resto.length; medida.primero(); onToken(resto) }
            }
            if (total == 0) {
                throw Exception("El modelo no devolvió texto (motivo: ${fin.ifEmpty { "desconocido" }}).")
            }
            medida.completa = true
        } finally {
            medida.terminar()
            c.disconnect()
        }
        }
    }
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
        val r = if (dentro) "" else sb.toString()
        sb.setLength(0)
        return r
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
