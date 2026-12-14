package com.octavo.jarvis

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * La estructura de pensamiento de Jarvis: un proceso con puertas de control, como el de una empresa seria.
 *
 *   1 ACLARAR     ¿se entiende lo que pide? Si es ambiguo («y en Brasil»), se pregunta: no se adivina.
 *   2 CLASIFICAR  ¿local, charla, central, búsqueda? Con reglas, sin gastar el modelo (Commands, Orquestador, Web).
 *   3 EVIDENCIA   datos de internet comprimidos y memoria acotada (Compresor).
 *   4 GENERAR     el modelo que toca.
 *   5 CONTROLAR   cuentas (Verificar), calidad (Charla) y, aquí, datos sin respaldo: horas y cifras que no salen de
 *                 nada de lo que se le dio al modelo no se dan por buenas.
 *   6 ENTREGAR    con la confianza anotada, y cada decisión queda en una traza: «por qué respondiste eso».
 *
 * Todo con reglas: corre en el teléfono y no gasta tiempo de modelo.
 */
object Proceso {
    // ---------- Traza de decisiones ----------

    class Traza(val hora: Long, val mensaje: String) {
        val pasos = ArrayList<String>()
        var confianza = ""
    }

    private val trazas = ArrayDeque<Traza>()

    @Synchronized fun abrir(mensaje: String) {
        trazas.addLast(Traza(System.currentTimeMillis(), mensaje.trim().take(60)))
        while (trazas.size > 12) trazas.removeFirst()
    }

    @Synchronized fun paso(texto: String) {
        trazas.lastOrNull()?.pasos?.add(texto)
    }

    @Synchronized fun confianza(c: String) {
        if (c.isNotEmpty()) trazas.lastOrNull()?.confianza = c
    }

    @Synchronized fun ultimaConfianza(): String = trazas.lastOrNull()?.confianza.orEmpty()

    /** Los pasos de la última decisión en una línea (para el registro de decisiones del núcleo). */
    @Synchronized fun resumenUltimo(): String = trazas.lastOrNull()?.pasos?.joinToString(" → ")?.take(200).orEmpty()

    /** Explica la última decisión paso a paso (comando «por qué respondiste eso»). */
    @Synchronized fun ultima(): String {
        val t = trazas.lastOrNull()
            ?: return "Todavía no he contestado nada con el modelo, señor, así que no hay decisión que explicar."
        val hora = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t.hora))
        val sb = StringBuilder("Así decidí sobre «${t.mensaje}» (a las $hora):")
        t.pasos.forEachIndexed { i, p -> sb.append("\n${i + 1}. $p") }
        if (t.confianza.isNotEmpty()) sb.append("\nConfianza: ${t.confianza}.")
        return sb.toString()
    }

    // ---------- Puerta 1: aclarar ----------

    class Aclaracion(val texto: String, val tema: String, val hasta: Long, val pregunta: String)

    /** La pregunta que Jarvis acaba de hacer y espera que contestes con el mensaje siguiente. */
    @Volatile var aclaracion: Aclaracion? = null

    /**
     * Un seguimiento corto que cambia de lugar o persona («y en Brasil», «y de Francia») sin una búsqueda reciente no se
     * adivina con la memoria del modelo (inventa): se pregunta a qué se refiere.
     */
    fun evaluarAclaracion(texto: String, previo: String?, hayBusquedaReciente: Boolean, ahora: Long): Aclaracion? {
        if (hayBusquedaReciente || !Web.esCambioDeEntidad(texto)) return null
        val t = texto.trim()
        val tema = previo?.trim().orEmpty()
        val pregunta = if (tema.length < 8)
            "¿«$t» qué, señor? No tengo de qué veníamos hablando: dígame el tema completo."
        else
            "¿«$t» respecto a qué, señor? Antes hablábamos de «${tema.take(60)}». ¿Quiere que lo busque en internet o se lo explico con lo que sé?"
        return Aclaracion(t, tema, ahora + 180_000, pregunta)
    }

    enum class Eleccion { BUSCAR, EXPLICAR, CANCELAR, OTRA }

    private val rxBuscar = Regex("""^(?:si|dale|ok|okay|claro|busca|buscalo|buscala|en internet|internet|por internet|online)\b""")
    private val rxExplicar = Regex("""^(?:explicamelo|explicalo|explicala|explica|con lo que sabes|lo que sepas|de memoria|sin internet|no busques)\b""")
    private val rxCancelar = Regex("""^(?:no|nada|olvidalo|cancela|cancelar|dejalo|mejor no)\b""")

    /** Qué contestaste a la pregunta de aclaración. */
    fun eleccion(texto: String): Eleccion {
        val f = Parsers.fold(texto.trim())
        return when {
            rxExplicar.containsMatchIn(f) -> Eleccion.EXPLICAR
            rxCancelar.containsMatchIn(f) -> Eleccion.CANCELAR
            rxBuscar.containsMatchIn(f) -> Eleccion.BUSCAR
            else -> Eleccion.OTRA
        }
    }

    /** «busca Fórmula 1 y en Brasil» -> «Fórmula 1 en Brasil»: lo que de verdad se le pregunta al buscador. */
    fun limpiarConsulta(q: String): String =
        q.replace(Regex("""(?i)^\s*(?:busca(?:me)?|buscalo|investiga(?:me)?|averigua)\s+"""), "")
            .replace(Regex("""(?i)\s+\by\b\s+(?=(?:en|de|con|para|por)\b)"""), " ")
            .trim()

    // ---------- Puerta 5: controlar ----------

    class Control(val texto: String, val confianza: String, val notas: List<String>)

    private val rxNum = Regex("""\d[\d.,]*\d|\d""")
    private val rxHoraReloj = Regex("""\b\d{1,2}:\d{2}\b""")
    private val rxFrase = Regex("""(?<=[.!?])\s+""")
    private val rxOperacion = Regex("""[=+×÷*/^]|\s[-−]\s""")

    /** Cifras de 3 o más dígitos (años, precios, cantidades), sin puntos ni comas: «1.250» y «1250» son la misma. */
    private fun cifras(s: String): Set<String> =
        rxNum.findAll(s).map { m -> m.value.filter { it.isDigit() } }.filter { it.length >= 3 }.toSet()

    /**
     * Revisa la respuesta contra TODO lo que el modelo tenía delante (`conocido`: internet, memoria, guías, historial, fecha):
     *  - una hora de reloj que no está en ninguna parte se quita (el modelo no tiene reloj: la inventa);
     *  - con fuentes de internet, la frase que trae una cifra que no sale de ellas se quita (es la forma típica de inventar);
     *  - sin fuentes, en una pregunta de hechos, las cifras de memoria se avisan como no verificadas.
     * Las cuentas («2 + 3 = 5») y el código no se tocan aquí: de eso se ocupa Verificar.
     */
    fun controlar(respuesta: String, conocido: String, hayEvidencia: Boolean, factual: Boolean): Control {
        if (respuesta.isBlank() || respuesta.contains("```")) return Control(respuesta, "", emptyList())
        // Lo que el modelo tenía delante + los resultados de las cuentas que escribe en la propia respuesta (Verificar ya revisa esas cuentas)
        val cuentas = respuesta.split('\n').flatMap { it.split(rxFrase) }.filter { rxOperacion.containsMatchIn(it) }.joinToString(" ")
        val cifrasConocidas = cifras(conocido) + cifras(cuentas)
        val horasConocidas = rxHoraReloj.findAll(conocido).map { it.value }.toSet()
        val notas = ArrayList<String>()
        var quitadas = 0
        val lineas = respuesta.split('\n').map { linea ->
            if (linea.isBlank()) linea else {
                linea.split(rxFrase).filter { f ->
                    val horaInventada = rxHoraReloj.findAll(f).any { it.value !in horasConocidas }
                    val cifraSinRespaldo = hayEvidencia && !rxOperacion.containsMatchIn(f) && cifras(f).any { it !in cifrasConocidas }
                    val quitar = horaInventada || cifraSinRespaldo
                    if (quitar) quitadas++
                    !quitar
                }.joinToString(" ")
            }
        }
        var texto = lineas.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
        if (quitadas > 0) notas.add("quité $quitadas frase(s) con horas o cifras que no salen de ningún dato que tuviera")
        if (texto.isBlank()) return Control("No tengo ese dato confirmado, señor. ¿Quiere que lo busque otra vez?", "baja", notas)
        val deMemoria = !hayEvidencia && factual && !texto.contains('=') && cifras(texto).any { it !in cifrasConocidas }
        val confianza = when {
            deMemoria -> "baja (cifras de memoria, sin verificar)"
            quitadas > 0 -> "media (se quitaron datos sin respaldo)"
            hayEvidencia -> "alta (respaldada por fuentes)"
            else -> ""
        }
        if (deMemoria) {
            texto += "\n(Ojo: las cifras son de memoria y no las he podido verificar.)"
            notas.add("cifras de memoria sin verificar")
        }
        return Control(texto, confianza, notas)
    }
}
