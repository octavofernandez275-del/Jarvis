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
    // Todo lo que sea PEDIR algo (hacer, escribir, explicar, saber un dato) lo atiende el central. La charla es solo charla.
    private val rxCentral = Regex(
        """\b(haz|hazme|hacer|crea|creame|genera|generame|dame|armame|arma|prepara|preparame|elabora|inventa|cuenta|cuentame|""" +
            """ensayo|resumen|resume|resumeme|cuento|poema|cancion|carta|correo|informe|articulo|lista|ejemplo|ejemplos|idea|ideas|""" +
            """explica|explicame|explicar|por que|porque|como funciona|como se|como hago|como puedo|compara|diferencia|analiza|""" +
            """traduce|redacta|redactame|escribe|escribeme|programa|codigo|calcula|resuelve|paso a paso|define|definicion|""" +
            """que es|que son|quien fue|quien es|quienes|cual es|cuales son|cuanto|cuantos|cuantas|cuando|donde|ensename|detalla|""" +
            """ventajas|desventajas|tarea|presentacion|documento|proyecto|plan|sobre|significa|historia|recomienda|recomiendame|""" +
            """consejo|consejos|corrige|mejora|reescribe|completa|continua|sigue|termina|""" +
            """como funcionan|como trabaja\w*|para que sirve\w*|que hace|que hacen|que significa\w*|en que consiste|hablame|cuentame sobre|que sabes|""" +
            """me puedes explicar|puedes explicar|a que se debe|cual es la diferencia)\b"""
    )
    // Una pregunta con contenido («¿qué procesadores usan los Android?») no es charla aunque no use ninguna de las palabras de arriba
    private val rxPregunta = Regex("""^[¿\s]*(?:que|como|cual|cuales|quien|quienes|donde|cuando|cuanto|cuantos|cuantas|por que|para que|en que|a que)\b""")

    /**
     * Conversación corriente: mensajes cortos que no piden hacer, explicar ni saber nada.
     * Si la respuesta anterior la dio el central (una tarea en curso), un mensaje corto («con la teoría», «sí», «dónde está»)
     * es la continuación de esa tarea y se queda en el central.
     */
    fun esCharla(texto: String, seguimientoCentral: Boolean = false): Boolean {
        val f = Parsers.fold(texto.trim())
        val palabras = f.split(Regex("\\s+")).size
        if (f.length > 110 || palabras > 14) return false
        if (seguimientoCentral && palabras <= 9) return false
        if (Razonar.necesita(f) || Logica.esProblema(f)) return false
        if (rxPregunta.containsMatchIn(f) && Texto.palabras(f).size >= 3) return false
        return !rxCentral.containsMatchIn(f)
    }

    const val SISTEMA_CHARLA = "Eres J.A.R.V.I.S., el asistente personal del usuario, y ahora solo conversas. " +
        "Hablas español natural, cálido y breve (1 a 3 frases), con un toque de ingenio seco; a veces llamas «señor» al usuario. " +
        "Responde directamente a lo que dijo, sin elogiar la pregunta y sin terminar siempre con una pregunta. " +
        "Conversas como una persona: opinas, matizas y, si algo te parece débil o falso, lo dices con respeto y con una razón concreta; no cedes por cortesía. " +
        "No inventes datos ni cifras: si no sabes algo, dilo. No menciones enlaces ni fuentes."

    /** Dos intercambios de ejemplo (van como turnos reales del chat) para fijar el tono en un modelo chico. */
    val EJEMPLOS_CHARLA: List<Pair<String, String>> = listOf(
        "user" to "¿Cómo andas?",
        "assistant" to "Todo en orden, señor. Aquí, listo para lo que necesite.",
        "user" to "Estoy cansado hoy.",
        "assistant" to "Entonces conviene bajar el ritmo un rato. Lo importante puede esperar a mañana.",
        "user" to "Voy a dejar de dormir para avanzar con el proyecto.",
        "assistant" to "Mala idea, señor: sin sueño rendirá menos y se equivocará más. Duerma y mañana avanza el doble. ¿Qué parte lo apura tanto?"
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
