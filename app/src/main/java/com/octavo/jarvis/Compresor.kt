package com.octavo.jarvis

/**
 * Compresión de datos para que llegue MÁS información en MENOS texto (y por tanto más rápido: en este teléfono
 * cada token que el modelo tiene que leer cuesta tiempo).
 *  - web():     lo que llega de internet -> se queda con las frases que contestan la pregunta, sin duplicados ni
 *               basura de página (cookies, menús, «suscríbete»), y con giros más cortos.
 *  - burbuja(): la respuesta que se muestra -> sin frases repetidas ni cierres de relleno («espero que te ayude…»).
 * No usa el modelo: son reglas, así que es instantáneo.
 */
object Compresor {
    private val rxBasura = Regex(
        """(?i)\b(cookies?|suscr[ií]b\w*|newsletter|aviso legal|pol[ií]tica de (?:privacidad|cookies)|todos los derechos|""" +
            """inicia(?:r)? sesi[oó]n|reg[ií]strate|s[ií]guenos|publicidad|leer m[aá]s|lee tambi[eé]n|te puede interesar|""" +
            """compartir en|copyright)\b|©"""
    )
    private val rxPalabra = Regex("""[\p{L}\p{N}]{3,}""")
    private val rxFrase = Regex("""(?<=[.!?])\s+""")

    // Giros largos -> cortos. Solo para lo que lee el modelo (no se muestra ni se dice en voz alta).
    private val giros = listOf(
        Regex("""(?i)\bpor ejemplo\b""") to "p. ej.",
        Regex("""(?i)\baproximadamente\b""") to "aprox.",
        Regex("""(?i)\bes decir\b""") to "o sea",
        Regex("""(?i)\bde acuerdo con\b""") to "según",
        Regex("""(?i)\bcon el fin de\b""") to "para",
        Regex("""(?i)\ben la actualidad\b""") to "hoy",
        Regex("""(?i)\ba lo largo de\b""") to "durante",
        Regex("""(?i)\bdebido a que\b""") to "porque",
        Regex("""(?i)\bcon respecto a\b""") to "sobre",
        Regex("""(?i)\bun gran n[uú]mero de\b""") to "muchos"
    )

    private fun raices(s: String): Set<String> =
        rxPalabra.findAll(Parsers.fold(s)).map { it.value.take(5) }.toSet()

    private fun parecidas(a: Set<String>, b: Set<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return a.count { it in b }.toDouble() / minOf(a.size, b.size) > 0.75
    }

    /** Resume lo que llegó de una página a, como mucho, maxChars: frases útiles, sin repetir y con giros cortos. */
    fun web(consulta: String, texto: String, maxChars: Int): String {
        if (texto.isBlank()) return ""
        val claves = raices(consulta)
        val frases = ArrayList<String>()
        for (linea in texto.split('\n')) {
            val l = linea.trim()
            if (l.isEmpty()) continue
            for (f in l.split(rxFrase)) {
                val s = f.trim()
                if (s.length < 25 || rxBasura.containsMatchIn(s)) continue
                frases.add(s)
            }
        }
        if (frases.isEmpty()) return texto.take(maxChars)
        val tokens = frases.map { raices(it) }
        val puntos = frases.indices.map { i ->
            var p = 0.0
            if (claves.isNotEmpty()) p += claves.count { it in tokens[i] }.toDouble() / claves.size
            if (frases[i].any { it.isDigit() }) p += 0.3       // cifras y fechas suelen ser el dato
            if (i < 3) p += 0.2                                 // lo primero suele ser la definición
            if (frases[i].length in 40..220) p += 0.1
            p
        }
        val elegidos = ArrayList<Int>()
        var usado = 0
        for (i in frases.indices.sortedByDescending { puntos[it] }) {
            val largo = frases[i].length + 1
            if (usado + largo > maxChars) continue
            if (elegidos.any { j -> parecidas(tokens[i], tokens[j]) }) continue
            elegidos.add(i)
            usado += largo
        }
        if (elegidos.isEmpty()) return frases.first().take(maxChars)
        elegidos.sort()
        var salida = elegidos.joinToString(" ") { frases[it] }
        for ((rx, nuevo) in giros) salida = rx.replace(salida, nuevo)
        return salida.replace(Regex("""\s{2,}"""), " ").trim()
    }

    /**
     * Historial para el prompt: las respuestas largas que ya no son de los dos últimos mensajes (un ensayo de hace diez
     * turnos) se acortan. Releerlas cuesta decenas de segundos y además el modelo las retoma sin que se lo pidas.
     * La última respuesta se deja entera, para poder continuarla.
     */
    fun historia(h: List<Pair<String, String>>): List<Pair<String, String>> {
        if (h.size <= 2) return h
        return h.mapIndexed { i, (rol, txt) ->
            if (i >= h.size - 2 || rol != "assistant" || txt.length <= 500) rol to txt
            else rol to (txt.take(350).trimEnd() + " […]")
        }
    }

    private val rxCierre = Regex(
        """(?i)^(?:espero que|no dudes en|si necesitas|si tienes (?:alguna|más|mas)|si quieres (?:que|saber)|""" +
            """¿?(?:hay|puedo)[^.?!]*algo m[aá]s|estoy aqu[ií] para|quedo (?:a tu|atento)|cualquier (?:otra )?(?:duda|cosa)|para cualquier)"""
    )

    /** Respuesta lista para la burbuja: sin frases repetidas ni cierres de relleno. El código no se toca. */
    fun burbuja(texto: String): String {
        if (texto.contains("```")) return texto
        val vistas = HashSet<String>()
        val lineas = ArrayList<String>()
        for (linea in texto.replace(Regex("""[ \t]+\n"""), "\n").split('\n')) {
            if (linea.isBlank()) { lineas.add(""); continue }
            val frases = linea.trim().split(rxFrase).filter { f ->
                val k = Parsers.fold(f).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
                k.length < 20 || vistas.add(k)      // las frases largas repetidas se quitan
            }
            if (frases.isNotEmpty()) lineas.add(frases.joinToString(" "))
        }
        // Cierres de relleno al final («Espero que te sirva. ¿Algo más?»)
        var fin = lineas.indexOfLast { it.isNotBlank() }
        while (fin >= 0) {
            val frases = lineas[fin].split(rxFrase).toMutableList()
            while (frases.size > 1 && rxCierre.containsMatchIn(frases.last().trim())) frases.removeAt(frases.lastIndex)
            lineas[fin] = frases.joinToString(" ")
            val sola = frases.size == 1 && rxCierre.containsMatchIn(frases[0].trim())
            if (sola && lineas.indexOfFirst { it.isNotBlank() } < fin) {
                lineas.removeAt(fin)
                fin = lineas.indexOfLast { it.isNotBlank() }
            } else break
        }
        return lineas.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
    }
}
