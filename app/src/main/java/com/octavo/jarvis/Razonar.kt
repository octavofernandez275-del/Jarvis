package com.octavo.jarvis

/**
 * Decide si una pregunta debe "pensar" antes de contestar. En un teléfono el razonamiento es MUY lento
 * (el modelo escribe cientos de palabras ocultas a pocos tokens por segundo), así que solo se activa
 * cuando se pide de forma explícita: "razona...", "piensa...", "con calma".
 * "Paso a paso" no cuenta: pide el formato de la respuesta, no que piense en oculto.
 */
object Razonar {
    private val rxExplicito = Regex(
        """\b(razona|razonalo|razonar|piensa|piensalo|pensalo|pensar bien|con calma|""" +
            """analiza a fondo|resuelvelo bien)\b"""
    )

    fun necesita(texto: String): Boolean = rxExplicito.containsMatchIn(Parsers.fold(texto.trim()))
}
