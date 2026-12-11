package com.octavo.jarvis

/**
 * Control de calidad de las respuestas del modelo (sirve para el central y para los especialistas):
 *  - limpiar(): quita markdown (**, #, `), enlaces/«Fuentes» inventados y frases-loro.
 *  - esBasura(): respuesta sin sentido o repetida de un turno anterior (no debe guardarse en el historial).
 *  - esEvasiva(): el usuario pidió HACER algo y el modelo solo preguntó «¿quieres que lo haga?».
 *  - necesitaReintento(): basura o evasiva -> el central lo vuelve a intentar, ahora con la orden explícita.
 *  - depurar(): limpia un historial ya contaminado (los modelos chicos repiten lo que ven en su propio historial).
 */
object Charla {

    // Frases que un modelo chico repite como loro cuando su historial o su memoria se contaminó
    private val rxLoro = Regex("""(?i)en argentina,? el tiempo es\s*\d{1,2}[:.]\d{2}|¿?qu[eé] d[ií]a es hoy\?""")

    private val rxUrl = Regex("""https?://\S+""")
    private val rxFuentesCola = Regex("""(?is)\s*\bfuentes?:?\s*(?:\n\s*)*(?:\[\d+\]|https?://).*$""")
    private val rxElogio = Regex("""(?i)^\s*[¡!]?(excelente|muy buena|buena|gran|interesante)\s+(pregunta|elecci[oó]n|idea|petici[oó]n)[.!,:]?\s*""")
    private val rxEntendido = Regex("""(?i)^\s*[¡!]?(entendido|claro que s[ií]|por supuesto|perfecto)[.!,:]?\s+(?=\S)""")

    fun limpiar(texto: String): String {
        var t = texto
        t = rxFuentesCola.replace(t, "")
        t = rxUrl.replace(t, "")
        t = t.replace("**", "").replace("__", "").replace("`", "")
        t = t.replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
        t = t.replace(Regex("(?m)^\\s*\\*\\s+"), "- ")
        t = rxElogio.replace(t, "")
        t = t.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
        return if (t.isBlank()) texto.trim() else t
    }

    private fun norm(s: String) = Parsers.fold(s.trim()).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** Basura: vacía, frase-loro (sin que se haya preguntado por hora o fecha) o igual a una respuesta anterior. */
    fun esBasura(respuesta: String, pregunta: String, anteriores: List<String>): Boolean {
        val r = norm(respuesta)
        if (r.isEmpty()) return true
        if (rxLoro.containsMatchIn(respuesta)) {
            val p = Parsers.fold(pregunta)
            if (!Regex("\\b(hora|fecha|dia es|que dia|hoy)\\b").containsMatchIn(p)) return true
        }
        if (r.length >= 40 && anteriores.any { norm(it) == r }) return true
        return false
    }

    // Peticiones de HACER algo (no de conversar)
    private val rxTarea = Regex(
        """\b(ensayo|redacta|redactame|escribe|escribeme|hazme|haz un|haz una|crea|creame|genera|generame|dame un|dame una|""" +
            """resumen|resume|resumeme|cuento|poema|carta|informe|articulo|lista de|traduce|explica|explicame|ejemplo de)\b"""
    )
    private val rxOfrece = Regex("""(te gustaria que|quieres que|prefieres que|deseas que|le gustaria que|quiere que|prefiere que|desea que)""")

    fun esEvasiva(pregunta: String, respuesta: String): Boolean {
        val p = Parsers.fold(pregunta)
        val r = Parsers.fold(respuesta).trim()
        if (!rxTarea.containsMatchIn(p)) return false
        return respuesta.length < 300 && r.endsWith("?") && rxOfrece.containsMatchIn(r)
    }

    fun necesitaReintento(pregunta: String, respuesta: String, anteriores: List<String>): Boolean =
        esBasura(respuesta, pregunta, anteriores) || esEvasiva(pregunta, respuesta)

    /** Se añade al último mensaje cuando hay que repetir: fuerza a hacer la tarea en vez de preguntar. */
    const val ORDEN_DIRECTA = "\n\n(Hazlo ahora mismo y por completo, sin hacer preguntas ni ofrecer opciones. " +
        "Responde exactamente a lo que se pidió.)"

    const val DISCULPA = "Disculpe, señor, no logré formular una respuesta coherente. ¿Puede repetirlo con otras palabras?"

    /**
     * Limpia un historial contaminado: quita respuestas-loro y repetidas (con el mensaje del usuario que las provocó)
     * y deja la conversación empezando por el usuario y alternando. Devuelve true si cambió algo.
     */
    fun depurar(h: MutableList<Pair<String, String>>): Boolean {
        val antes = h.size
        val vistas = HashSet<String>()
        var i = 0
        while (i < h.size) {
            val (rol, txt) = h[i]
            if (rol == "assistant") {
                val n = norm(txt)
                val malo = rxLoro.containsMatchIn(txt) || (n.length >= 40 && !vistas.add(n))
                if (malo) {
                    h.removeAt(i)
                    if (i > 0 && h[i - 1].first == "user") { h.removeAt(i - 1); i-- }
                    continue
                }
            }
            i++
        }
        while (h.isNotEmpty() && h[0].first != "user") h.removeAt(0)
        // Dos mensajes seguidos del mismo rol: se queda el último
        var j = 1
        while (j < h.size) {
            if (h[j].first == h[j - 1].first) h.removeAt(j - 1) else j++
        }
        return h.size != antes
    }

    /** Quita de la memoria las líneas contaminadas con frases-loro. */
    fun memoriaLimpia(bloque: String): String =
        bloque.lines().filterNot { rxLoro.containsMatchIn(it) }.joinToString("\n").trim()
}
