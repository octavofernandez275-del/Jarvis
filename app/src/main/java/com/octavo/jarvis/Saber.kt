package com.octavo.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Utilidades de texto del núcleo: palabras significativas sin tildes ni mayúsculas. */
object Texto {
    private val vacias = setOf(
        "para", "como", "pero", "porque", "sobre", "entre", "desde", "hasta", "donde", "cuando", "tambien", "esta", "este",
        "estos", "estas", "esto", "eso", "esos", "esas", "tiene", "tengo", "hacer", "puede", "puedo", "quiero", "dime",
        "jarvis", "algo", "alguna", "alguno", "cual", "cuales", "quien", "mucho", "muy", "mas", "menos", "todo", "toda"
    )

    fun palabras(s: String): Set<String> =
        Parsers.fold(s).split(Regex("[^a-z0-9ñ]+")).filter { it.length >= 4 && it !in vacias }.toSet()

    fun solapamiento(a: Set<String>, b: Set<String>): Int = a.count { it in b }
}

/** Un dato del grafo de conocimiento: sujeto —relación→ objeto, con tipo, fiabilidad y procedencia. */
class Hecho(
    val id: Long,
    val sujeto: String,
    val relacion: String,
    var objeto: String,
    var tipo: String,                      // HECHO, HIPOTESIS u OPINION
    var fiabilidad: Int,                   // 0..100
    val fuentes: MutableList<String> = mutableListOf(),
    var t: Long = 0L,
    var vigente: Boolean = true,
    var refuerzos: Int = 0,
    var nota: String = ""
)

/**
 * Grafo de conocimiento (puro, sin Android: se prueba en la JVM).
 * Separa hechos, hipótesis y opiniones; detecta contradicciones en relaciones de un solo valor
 * («vive en») y datos desactualizados; nunca borra lo reemplazado: lo marca como no vigente con su motivo.
 */
class Grafo(private val maximo: Int = 1500) {
    companion object {
        const val HECHO = "HECHO"
        const val HIPOTESIS = "HIPOTESIS"
        const val OPINION = "OPINION"
        val FUNCIONALES = setOf("se llama", "vive en", "trabaja en", "tiene edad", "nacio en", "estudia en")
        private val volatiles = Regex("""\b(precio|cotizacion|dolar|actual|presidente|campeon|resultado|clima|hoy|ultimo|ultima|vigente|record)\b""")
        const val DIA = 86_400_000L
    }

    val hechos = ArrayList<Hecho>()
    private var sig = 1L

    class Resultado(val hecho: Hecho, val nuevo: Boolean, val reemplazado: Hecho?, val rechazado: Boolean = false)

    private fun n(s: String) = Parsers.fold(s.trim()).replace(Regex("\\s+"), " ")

    @Synchronized fun agregar(
        sujeto: String, relacion: String, objeto: String, tipo: String = HECHO,
        fiabilidad: Int = 60, fuente: String = "", ahora: Long = System.currentTimeMillis()
    ): Resultado {
        val s = n(sujeto); val r = n(relacion); val o = n(objeto)
        val igual = hechos.firstOrNull { it.vigente && n(it.sujeto) == s && n(it.relacion) == r && n(it.objeto) == o }
        if (igual != null) {
            igual.refuerzos++
            igual.fiabilidad = minOf(100, maxOf(igual.fiabilidad, fiabilidad) + 5)
            igual.t = ahora
            if (fuente.isNotEmpty() && fuente !in igual.fuentes) igual.fuentes.add(fuente)
            return Resultado(igual, false, null)
        }
        val nuevo = Hecho(sig++, sujeto.trim(), relacion.trim(), objeto.trim(), tipo, fiabilidad.coerceIn(0, 100), t = ahora)
        if (fuente.isNotEmpty()) nuevo.fuentes.add(fuente)
        var reemplazado: Hecho? = null
        if (r in FUNCIONALES) {
            val previo = hechos.firstOrNull { it.vigente && n(it.sujeto) == s && n(it.relacion) == r }
            if (previo != null) {
                if (nuevo.fiabilidad >= previo.fiabilidad - 10) {       // a fiabilidad parecida gana lo más reciente
                    previo.vigente = false
                    previo.nota = "reemplazado por «${nuevo.objeto}»"
                    reemplazado = previo
                } else {
                    nuevo.vigente = false
                    nuevo.nota = "contradice un dato más fiable («${previo.objeto}»)"
                    hechos.add(nuevo)
                    recortar()
                    return Resultado(nuevo, true, null, rechazado = true)
                }
            }
        }
        hechos.add(nuevo)
        recortar()
        return Resultado(nuevo, true, reemplazado)
    }

    private fun recortar() {
        while (hechos.size > maximo) {
            val i = hechos.indexOfFirst { !it.vigente }
            if (i >= 0) hechos.removeAt(i)
            else hechos.remove(hechos.minByOrNull { it.fiabilidad * 1000L + it.t / DIA } ?: break)
        }
    }

    @Synchronized fun buscar(consulta: String, max: Int = 5): List<Hecho> {
        val q = Texto.palabras(consulta)
        if (q.isEmpty()) return emptyList()
        return hechos.filter { it.vigente }
            .map { h -> h to Texto.solapamiento(q, Texto.palabras(h.sujeto + " " + h.relacion + " " + h.objeto)) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Hecho, Int>> { it.second }.thenByDescending { it.first.fiabilidad })
            .take(max).map { it.first }
    }

    /** Vecinos a un salto de una entidad: con qué está relacionada en el grafo. */
    @Synchronized fun relacionados(entidad: String): Set<String> {
        val e = n(entidad)
        val r = HashSet<String>()
        for (h in hechos) {
            if (!h.vigente) continue
            if (n(h.sujeto) == e) r.add(h.objeto)
            if (n(h.objeto) == e) r.add(h.sujeto)
        }
        return r
    }

    /** Datos vigentes que probablemente ya no valen: hipótesis sin refuerzo, datos volátiles viejos, datos web muy viejos. */
    @Synchronized fun obsoletos(ahora: Long): List<Hecho> = hechos.filter { h ->
        if (!h.vigente) return@filter false
        val edad = ahora - h.t
        val deWeb = h.fuentes.any { it.startsWith("web:") }
        when {
            h.tipo == HIPOTESIS && h.refuerzos == 0 && edad > 30 * DIA -> true
            volatiles.containsMatchIn(n(h.sujeto + " " + h.relacion + " " + h.objeto)) && deWeb && edad > DIA -> true
            deWeb && edad > 120 * DIA -> true
            else -> false
        }
    }

    @Synchronized fun marcarObsoleto(h: Hecho, motivo: String) { h.vigente = false; h.nota = motivo }

    /** Pares vigentes que se contradicen (no debería haber ninguno si todo entró por `agregar`; sirve de auditoría). */
    @Synchronized fun contradicciones(): List<Pair<Hecho, Hecho>> {
        val r = ArrayList<Pair<Hecho, Hecho>>()
        val vig = hechos.filter { it.vigente && n(it.relacion) in FUNCIONALES }
        for (i in vig.indices) for (j in i + 1 until vig.size) {
            if (n(vig[i].sujeto) == n(vig[j].sujeto) && n(vig[i].relacion) == n(vig[j].relacion) && n(vig[i].objeto) != n(vig[j].objeto)) r.add(vig[i] to vig[j])
        }
        return r
    }

    /** Lo que el usuario acaba de afirmar choca con un dato vigente y fiable: devuelve qué cambia. */
    @Synchronized fun choques(texto: String): List<String> {
        val r = ArrayList<String>()
        for ((s, rel, o) in Extractor.triples(texto)) {
            if (n(rel) !in FUNCIONALES) continue
            val previo = hechos.firstOrNull { it.vigente && n(it.sujeto) == n(s) && n(it.relacion) == n(rel) }
            if (previo != null && n(previo.objeto) != n(o) && previo.fiabilidad >= 50) r.add("antes: ${previo.relacion} ${previo.objeto}; ahora: $rel $o")
        }
        return r
    }

    fun aJson(): JSONObject {
        val arr = JSONArray()
        synchronized(this) {
            for (h in hechos) arr.put(
                JSONObject().put("id", h.id).put("s", h.sujeto).put("r", h.relacion).put("o", h.objeto).put("tipo", h.tipo)
                    .put("f", h.fiabilidad).put("fuentes", JSONArray(h.fuentes)).put("t", h.t).put("v", h.vigente)
                    .put("ref", h.refuerzos).put("nota", h.nota)
            )
        }
        return JSONObject().put("hechos", arr)
    }

    @Synchronized fun desdeJson(o: JSONObject) {
        hechos.clear()
        val arr = o.optJSONArray("hechos") ?: return
        for (i in 0 until arr.length()) {
            val j = arr.getJSONObject(i)
            val h = Hecho(
                j.getLong("id"), j.getString("s"), j.getString("r"), j.getString("o"), j.optString("tipo", HECHO),
                j.optInt("f", 50), t = j.optLong("t", 0L), vigente = j.optBoolean("v", true),
                refuerzos = j.optInt("ref", 0), nota = j.optString("nota", "")
            )
            j.optJSONArray("fuentes")?.let { a -> for (k in 0 until a.length()) h.fuentes.add(a.getString(k)) }
            hechos.add(h)
            if (h.id >= sig) sig = h.id + 1
        }
    }
}

/** Saca datos del propio usuario de lo que dice («vivo en Posadas», «mi perro se llama Rex»). Solo reglas: no gasta modelo. */
object Extractor {
    private const val FIN = """(?=[.,;:!?]|\s+(?:y|pero|aunque|porque|que)\s|$)"""
    private val reglas = listOf(
        Triple(Regex("""\b(?:me llamo|mi nombre es)\s+([a-zñ]+(?:\s+[a-zñ]+){0,2})$FIN"""), "se llama", "usuario"),
        Triple(Regex("""\bvivo en\s+([a-zñ]+(?:\s+[a-zñ]+){0,3})$FIN"""), "vive en", "usuario"),
        Triple(Regex("""\btrabajo (?:en|de|como)\s+([a-zñ]+(?:\s+[a-zñ]+){0,3})$FIN"""), "trabaja en", "usuario"),
        Triple(Regex("""\btengo\s+(\d{1,3})\s+anos$FIN"""), "tiene edad", "usuario"),
        Triple(Regex("""\bme gusta(?:n)?\s+(?:el |la |los |las )?([a-zñ]+(?:\s+[a-zñ]+){0,3})$FIN"""), "le gusta", "usuario")
    )
    private val rxPosesivo = Regex("""\bmi\s+([a-zñ]+)\s+se llama\s+([a-zñ]+)$FIN""")

    /** (sujeto, relación, objeto); el objeto conserva mayúsculas del original cuando el largo coincide. */
    fun triples(texto: String): List<Triple<String, String, String>> {
        val f = Parsers.fold(texto.trim())
        val orig = if (texto.trim().length == f.length) texto.trim() else f
        val r = ArrayList<Triple<String, String, String>>()
        for ((rx, rel, suj) in reglas) {
            val m = rx.find(f) ?: continue
            val g = m.groups[1] ?: continue
            r.add(Triple(suj, rel, orig.substring(g.range.first, g.range.last + 1).trim()))
        }
        rxPosesivo.find(f)?.let { m ->
            val a = m.groups[1]; val b = m.groups[2]
            if (a != null && b != null) r.add(Triple("su " + a.value, "se llama", orig.substring(b.range.first, b.range.last + 1)))
        }
        return r
    }
}

/** Fiabilidad de una fuente por su dominio, y de un conjunto de fuentes independientes. Heurística, no un veredicto. */
object Fiabilidad {
    private val altas = listOf(".gov", ".gob.", ".gov.", ".edu", ".ac.uk", "who.int", "un.org", "nature.com", "science.org", "nih.gov", "reuters.com", "apnews.com", "bbc.com", "bbc.co.uk", "britannica.com")
    private val bajas = listOf("reddit.com", "quora.com", "medium.com", "blogspot.", "wordpress.com", "facebook.com", "tiktok.com", "twitter.com", "x.com", "answers.yahoo.", "pinterest.")

    fun dominio(url: String): String = try {
        (URI(url.trim()).host ?: "").lowercase().removePrefix("www.")
    } catch (e: Exception) {
        ""
    }

    fun puntaje(dom: String): Int = when {
        dom.isEmpty() -> 40
        bajas.any { dom == it || dom.endsWith(".$it") || (it.endsWith(".") && dom.contains(it)) } -> 35
        dom.endsWith("wikipedia.org") -> 75
        altas.any { if (it.startsWith(".")) dom.contains(it) else (dom == it || dom.endsWith(".$it")) } -> 85
        else -> 55
    }

    /** La mejor fuente, más un bonus por cada dominio independiente adicional; con una sola fuente el tope es 70. */
    fun deFuentes(urls: List<String>): Int {
        val doms = urls.map { dominio(it) }.filter { it.isNotEmpty() }.toSet()
        if (doms.isEmpty()) return 40
        val base = doms.maxOf { puntaje(it) }
        val total = base + minOf(24, 8 * (doms.size - 1))
        return minOf(if (doms.size == 1) 70 else 100, total)
    }

    fun etiqueta(p: Int): String = when {
        p >= 80 -> "alta"
        p >= 55 -> "media"
        else -> "baja"
    }
}
