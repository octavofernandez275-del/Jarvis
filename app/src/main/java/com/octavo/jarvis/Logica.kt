package com.octavo.jarvis

/**
 * Detecta problemas de lógica o de cuentas con enunciado y les da el tratamiento que mejora a un modelo chico:
 * pasos cortos y numerados, comprobar el resultado, respuesta final clara y decir si falta un dato.
 * Se añade al mensaje del usuario solo en esos casos (no se guarda en el historial), para no alargar el resto de las charlas.
 */
object Logica {
    private val rxClave = Regex(
        """\b(acertijo|adivinanza|enigma|silogismo|razonamiento|logica|verdadero o falso|probabilidad|ecuacion|sistema de ecuaciones|""" +
            """problema de (?:logica|matematica|matematicas|razonamiento|calculo)|siguiente numero|sucesion|serie numerica|paradoja|contradiccion)\b"""
    )
    private val rxCantidad = Regex(
        """\b(cuantos|cuantas|cuanto|cuanta|cual es el (?:mayor|menor)|quien es (?:el|la) (?:mas|menos)|en que orden|quien (?:llego|gano|termino))\b"""
    )
    private val rxSi = Regex("""^si\b.*\b(entonces|cuantos|cuantas|cuanto|que pasa|que ocurre|se puede concluir)\b""")

    fun esProblema(texto: String): Boolean {
        val f = Parsers.fold(texto.trim())
        if (f.length < 15) return false
        if (rxClave.containsMatchIn(f)) return true
        val nums = Regex("""\d+""").findAll(f).count()
        if (nums >= 2 && rxCantidad.containsMatchIn(f)) return true
        return nums >= 1 && rxSi.containsMatchIn(f)
    }

    const val GUIA = "\n\n(Resuelve paso a paso, en pasos numerados cortos. Haz cada cuenta con cuidado y comprueba el resultado antes de responder. " +
        "Termina con «Respuesta:» y la conclusión en una frase. Si falta un dato o el enunciado es ambiguo, dilo en vez de inventarlo.)"

    /** Para un problema solo importan los últimos mensajes (menos texto = más rápido y menos confusión). */
    fun recortar(h: List<Pair<String, String>>): List<Pair<String, String>> {
        var base = h.takeLast(4)
        while (base.size > 1 && base.first().first != "user") base = base.drop(1)
        return base
    }
}
