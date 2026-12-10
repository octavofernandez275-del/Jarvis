package com.octavo.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Coordinador del modo multimodelo. Decide con reglas (sin gastar el modelo) a quién le toca cada cosa:
 *  - charla corriente             -> especialista de CHARLA
 *  - actualidad / datos dudosos   -> especialista de BÚSQUEDA decide qué buscar; el CENTRAL redacta con los datos
 *  - tareas, explicaciones, cálculos, razonar y todo lo demás -> el modelo CENTRAL
 * Si un especialista no está disponible, contesta el central.
 */
object Orquestador {
    private val rxCentral = Regex(
        """\b(explica|explicame|explicar|por que|porque|como funciona|compara|diferencia|analiza|resume|resumen|traduce|""" +
            """redacta|escribe|programa|codigo|calcula|paso a paso|define|definicion|que es|que son|ensename|detalla|""" +
            """ventajas|desventajas|tarea|presentacion|documento|proyecto|plan de)\b"""
    )

    /** Conversación corriente: mensajes cortos que no piden explicar, calcular, redactar ni razonar. */
    fun esCharla(texto: String): Boolean {
        val f = Parsers.fold(texto.trim())
        if (f.length > 180) return false
        if (Razonar.necesita(f)) return false
        return !rxCentral.containsMatchIn(f)
    }

    const val SISTEMA_CHARLA = "Eres J.A.R.V.I.S., el asistente personal del usuario, y ahora solo conversas. " +
        "Hablas español natural, cálido y breve (1 a 3 frases), con un toque de ingenio seco; a veces llamas «señor» al usuario. " +
        "No inventes datos ni cifras: si no sabes algo, dilo y ofrece buscarlo. No menciones enlaces ni fuentes."

    /** Dos intercambios de ejemplo (van como turnos reales del chat) para fijar el tono en un modelo chico. */
    val EJEMPLOS_CHARLA: List<Pair<String, String>> = listOf(
        "user" to "¿Cómo andas?",
        "assistant" to "Todo en orden, señor. ¿En qué le echo una mano?",
        "user" to "Estoy cansado hoy.",
        "assistant" to "Entonces conviene bajar el ritmo un rato. ¿Quiere que deje anotado lo pendiente para mañana?"
    )

    private const val SISTEMA_BUSQUEDA = "Decides si una pregunta necesita datos de internet. Respondes solo con JSON: " +
        "{\"buscar\": true o false, \"consulta\": \"palabras clave\"}. " +
        "buscar=true solo para hechos que cambian o que no se saben de memoria: noticias, precios, resultados deportivos, " +
        "estrenos, datos de personas, empresas o lugares concretos. " +
        "buscar=false para saludos, charla, opiniones, consejos, explicaciones generales, cálculos y preguntas sobre el asistente. " +
        "La consulta son de 3 a 7 palabras clave, sin signos. Ejemplos: " +
        "«hola, cómo andas» -> {\"buscar\": false, \"consulta\": \"\"}; " +
        "«quién ganó anoche el partido de Boca» -> {\"buscar\": true, \"consulta\": \"Boca resultado partido anoche\"}; " +
        "«cuánto cuesta un iPhone 16 en Argentina» -> {\"buscar\": true, \"consulta\": \"precio iPhone 16 Argentina\"}; " +
        "«explícame qué es la fotosíntesis» -> {\"buscar\": false, \"consulta\": \"\"}."

    private fun esquemaBusqueda(): JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties", JSONObject()
                .put("buscar", JSONObject().put("type", "boolean"))
                .put("consulta", JSONObject().put("type", "string"))
        )
        .put("required", JSONArray().put("buscar").put("consulta"))

    /**
     * Pregunta al especialista de búsqueda si hace falta internet. Devuelve la consulta a buscar, o null si no hace falta
     * (o si el especialista no está disponible: sin él, lo dudoso se contesta en local).
     */
    fun consultaBusqueda(ctx: Context, texto: String, estado: (String) -> Unit): String? {
        if (!Motores.asegurar(ctx, Motores.Rol.BUSQUEDA, estado)) return null
        return try {
            val out = Chat.completarEn(
                Motores.Rol.BUSQUEDA,
                listOf("system" to SISTEMA_BUSQUEDA, "user" to texto),
                60, esquemaBusqueda()
            )
            Motores.usado(Motores.Rol.BUSQUEDA)
            val j = JSONObject(out)
            val q = j.optString("consulta", "").trim()
            if (j.optBoolean("buscar", false) && q.length in 3..140) q else null
        } catch (_: Exception) {
            null
        }
    }
}
