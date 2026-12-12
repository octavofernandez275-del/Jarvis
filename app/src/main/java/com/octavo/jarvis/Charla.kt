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
    private val rxPreambulo = Regex(
        """(?is)^\s*(?:[¡!]?(?:entendido|claro(?: que s[ií])?|por supuesto|perfecto|muy bien)[.!,:]\s*)?""" +
            """(?:aqu[ií] (?:tienes|tiene|est[aá])[^\n:]{0,160}:\s*)?"""
    )
    private val rxMates = listOf(
        Regex("""\\(?:cdot|times)""") to "·", Regex("""\\sum""") to "suma de", Regex("""\\eta""") to "η",
        Regex("""\\Delta""") to "Δ", Regex("""\\Sigma""") to "Σ", Regex("""\\rightarrow|\\to""") to "→",
        Regex("""\\frac\{([^{}]*)\}\{([^{}]*)\}""") to "($1)/($2)", Regex("""\\text\{([^{}]*)\}""") to "$1"
    )

    private val rxMatematica = Regex("""\\(?:frac|sum|cdot|times|eta|Delta|Sigma|text|rightarrow|to|sqrt)\b|\$[^$\n]*[\\^_=][^$\n]*\$""")

    fun limpiar(texto: String): String {
        var t = texto
        t = rxFuentesCola.replace(t, "")
        // Código: no se toca nada (llaves, comillas invertidas, almohadillas y barras son parte del código)
        if (t.contains("```")) return t.trim().ifBlank { texto.trim() }
        t = rxUrl.replace(t, "")
        t = t.replace("**", "").replace("__", "").replace("`", "")
        // Fórmulas en LaTeX: no se leen bien en pantalla ni en voz (solo si de verdad hay fórmulas)
        if (rxMatematica.containsMatchIn(t)) {
            for ((rx, r) in rxMates) t = rx.replace(t, r)
            t = t.replace("\\(", "").replace("\\)", "").replace("\\[", "").replace("\\]", "")
            t = t.replace(Regex("""\$+"""), "").replace(Regex("""\\[a-zA-Z]+"""), "")
            t = t.replace("{", "").replace("}", "")
        }
        t = t.replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
        t = t.replace(Regex("(?m)^\\s*\\*\\s+"), "- ")
        t = rxElogio.replace(t, "")
        t = rxPreambulo.replace(t, "")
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

    /**
     * Respuestas anteriores con las que comparar. Se excluyen las que contestaron a la MISMA pregunta:
     * si el usuario repite una pregunta, repetir la respuesta es lo correcto, no «basura».
     */
    fun respuestasPrevias(h: List<Pair<String, String>>, pregunta: String): List<String> {
        val q = norm(pregunta)
        val out = ArrayList<String>()
        for (i in h.indices) {
            if (h[i].first != "assistant") continue
            val antes = if (i > 0 && h[i - 1].first == "user") norm(h[i - 1].second) else ""
            if (antes != q) out.add(h[i].second)
        }
        return out
    }

    private val rxSinTema = Regex(
        """^(?:hazme|haz|redacta|redactame|escribe|escribeme|crea|creame|genera|generame|armame|dame|quiero)\s+(?:un|una|el|la)?\s*""" +
            """(ensayo|cuento|poema|carta|resumen|informe|articulo|discurso|redaccion|historia|cancion)$"""
    )

    /** «Hazme un ensayo» sin decir de qué: devuelve el tipo de texto («ensayo») para preguntar el tema en vez de inventarlo. */
    fun faltaTema(texto: String): String? {
        val f = Parsers.fold(texto.trim()).trim('¿', '¡', ' ', '.', '!', '?', ',')
        return rxSinTema.find(f)?.groupValues?.get(1)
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

    private val rxEscribir = Regex("""\b(ensayo|cuento|poema|carta|informe|articulo|discurso|redaccion|resumen)\s+(sobre|de|acerca)\b|""" +
        """\b(redacta|redactame|escribe|escribeme|hazme|crea|creame|genera|generame)\b.*\b(ensayo|cuento|poema|carta|informe|articulo|discurso|redaccion|texto|historia)\b""")
    private val rxRefiere = Regex("""\b(esto|eso|lo anterior|anterior|mismo|misma|tu respuesta|lo que dijiste|arriba|de antes|ese|esa|aquel|el de antes)\b""")

    /**
     * Pedido de texto con tema propio («hazme un ensayo sobre la física»): se le manda SOLO ese mensaje, sin historial ni memoria.
     * Con historial, el modelo mezcla lo hablado antes (hilos, modelos, la app) dentro del texto.
     */
    fun esTextoAutonomo(texto: String): Boolean {
        val f = Parsers.fold(texto.trim())
        if (f.split(Regex("\\s+")).size < 4) return false
        return rxEscribir.containsMatchIn(f) && !rxRefiere.containsMatchIn(f)
    }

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
