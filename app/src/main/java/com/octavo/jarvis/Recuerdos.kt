package com.octavo.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Episodio(
    val id: Long, val t: Long, var texto: String, var tema: String,
    var valor: Int,                 // -1 salió mal, 0 neutro, 1 salió bien
    var importancia: Int,           // 1..5
    var usos: Int = 0, var comprimido: Boolean = false
)

class Decision(
    val id: Long, val t: Long, val contexto: String, val decision: String, val motivo: String,
    var resultado: String = "", var correccion: String = ""
)

/**
 * Memoria episódica, operativa y de decisiones (pura, sin Android).
 * Operativa: lo que se maneja ahora mismo (caduca a los 10 min). Episódica: lo vivido, que se consolida con el tiempo:
 * los episodios viejos y poco importantes de un mismo tema se comprimen en uno y los muy viejos se olvidan.
 * Decisiones: qué se decidió, por qué, qué resultó y cómo se corrigió.
 */
class Diario(private val maxEpisodios: Int = 300, private val maxDecisiones: Int = 200) {
    companion object {
        const val DIA = 86_400_000L
        const val VIDA_OPERATIVA = 10 * 60_000L
    }

    val episodios = ArrayList<Episodio>()
    val decisiones = ArrayList<Decision>()
    private val memOperativa = LinkedHashMap<String, Pair<String, Long>>()
    private var sig = 1L

    @Synchronized fun operativa(clave: String, valor: String, ahora: Long) {
        memOperativa[clave] = valor to (ahora + VIDA_OPERATIVA)
        while (memOperativa.size > 12) memOperativa.remove(memOperativa.keys.first())
    }

    @Synchronized fun operativa(clave: String, ahora: Long): String? {
        val v = memOperativa[clave] ?: return null
        if (ahora > v.second) { memOperativa.remove(clave); return null }
        return v.first
    }

    @Synchronized fun anotar(texto: String, tema: String, valor: Int, importancia: Int, ahora: Long): Episodio {
        val e = Episodio(sig++, ahora, texto.trim().take(240), tema.trim().take(60), valor, importancia.coerceIn(1, 5))
        episodios.add(e)
        while (episodios.size > maxEpisodios) {
            val borrar = episodios.filter { it.importancia <= 2 }.minByOrNull { it.t } ?: episodios.minByOrNull { it.t } ?: break
            episodios.remove(borrar)
        }
        return e
    }

    /** Episodios que más se parecen a la consulta, con peso por importancia y por lo reciente. */
    @Synchronized fun recordar(consulta: String, max: Int, ahora: Long): List<Episodio> {
        val q = Texto.palabras(consulta)
        if (q.isEmpty()) return emptyList()
        return episodios.map { e ->
            val com = Texto.solapamiento(q, Texto.palabras(e.texto + " " + e.tema))
            val reciente = if (ahora - e.t < 2 * DIA) 1.0 else 0.0
            e to (com * 10 + e.importancia + reciente)
        }.filter { it.first.let { e -> Texto.solapamiento(q, Texto.palabras(e.texto + " " + e.tema)) > 0 } }
            .sortedByDescending { it.second }.take(max).map { it.first.also { e -> e.usos++ } }
    }

    /** Devuelve cuántos episodios se quitaron o fusionaron. */
    @Synchronized fun consolidar(ahora: Long): Int {
        val antes = episodios.size
        episodios.removeAll { it.importancia <= 1 && ahora - it.t > 30 * DIA }
        val viejos = episodios.filter { !it.comprimido && it.importancia <= 2 && ahora - it.t > 3 * DIA }
        for ((tema, grupo) in viejos.groupBy { it.tema.ifEmpty { "general" } }) {
            if (grupo.size < 3) continue
            val mejor = grupo.maxByOrNull { it.importancia * 10 + it.usos } ?: continue
            val balance = grupo.sumOf { it.valor }
            val resumen = "Sobre «$tema»: ${grupo.size} intercambios" + (if (balance < 0) " (con problemas)" else "") + "; ejemplo: " + mejor.texto.take(100)
            episodios.removeAll(grupo.toSet())
            episodios.add(Episodio(sig++, grupo.maxOf { it.t }, resumen, tema, if (balance < 0) -1 else 0, 2, comprimido = true))
        }
        return antes - episodios.size
    }

    @Synchronized fun decidir(contexto: String, decision: String, motivo: String, ahora: Long): Decision {
        val d = Decision(sig++, ahora, contexto.trim().take(80), decision.trim().take(120), motivo.trim().take(200))
        decisiones.add(d)
        while (decisiones.size > maxDecisiones) decisiones.removeAt(0)
        return d
    }

    @Synchronized fun resolver(id: Long, resultado: String) { decisiones.firstOrNull { it.id == id }?.resultado = resultado.take(120) }
    @Synchronized fun corregir(id: Long, correccion: String) { decisiones.firstOrNull { it.id == id }?.correccion = correccion.take(160) }

    /** Lecciones: decisiones corregidas o con mal resultado, las más recientes primero. */
    @Synchronized fun lecciones(max: Int): List<Decision> =
        decisiones.filter { it.correccion.isNotEmpty() || it.resultado.startsWith("mal") }.takeLast(max).reversed()

    fun aJson(): JSONObject {
        val ep = JSONArray()
        val de = JSONArray()
        synchronized(this) {
            for (e in episodios) ep.put(
                JSONObject().put("id", e.id).put("t", e.t).put("x", e.texto).put("tema", e.tema).put("v", e.valor)
                    .put("i", e.importancia).put("u", e.usos).put("c", e.comprimido)
            )
            for (d in decisiones) de.put(
                JSONObject().put("id", d.id).put("t", d.t).put("ctx", d.contexto).put("d", d.decision).put("m", d.motivo)
                    .put("r", d.resultado).put("c", d.correccion)
            )
        }
        return JSONObject().put("episodios", ep).put("decisiones", de)
    }

    @Synchronized fun desdeJson(o: JSONObject) {
        episodios.clear(); decisiones.clear()
        o.optJSONArray("episodios")?.let { a ->
            for (i in 0 until a.length()) {
                val j = a.getJSONObject(i)
                episodios.add(Episodio(j.getLong("id"), j.optLong("t", 0L), j.optString("x", ""), j.optString("tema", ""), j.optInt("v", 0), j.optInt("i", 1), j.optInt("u", 0), j.optBoolean("c", false)))
                if (j.getLong("id") >= sig) sig = j.getLong("id") + 1
            }
        }
        o.optJSONArray("decisiones")?.let { a ->
            for (i in 0 until a.length()) {
                val j = a.getJSONObject(i)
                decisiones.add(Decision(j.getLong("id"), j.optLong("t", 0L), j.optString("ctx", ""), j.optString("d", ""), j.optString("m", ""), j.optString("r", ""), j.optString("c", "")))
                if (j.getLong("id") >= sig) sig = j.getLong("id") + 1
            }
        }
    }
}

/** Archivos del núcleo: escritura atómica, validación y respaldos con rotación (se conservan 5). */
object Almacen {
    val ARCHIVOS = listOf("grafo.json", "diario.json", "objetivos.json", "evolucion.json")
    private const val MAX_RESPALDOS = 5

    fun dir(ctx: Context): File = File(ctx.applicationContext.filesDir, "nucleo").also { it.mkdirs() }

    fun leer(ctx: Context, nombre: String): String? = try {
        val f = File(dir(ctx), nombre)
        if (f.exists()) f.readText() else null
    } catch (e: Exception) {
        null
    }

    @Synchronized fun escribir(ctx: Context, nombre: String, texto: String): Boolean = try {
        val f = File(dir(ctx), nombre)
        val tmp = File(dir(ctx), "$nombre.tmp")
        tmp.writeText(texto)
        if (!tmp.renameTo(f)) { f.writeText(texto); tmp.delete() }
        true
    } catch (e: Exception) {
        false
    }

    fun valido(texto: String?): Boolean = try {
        texto != null && JSONObject(texto).length() >= 0
    } catch (e: Exception) {
        false
    }

    private fun raiz(ctx: Context) = File(dir(ctx), "respaldos").also { it.mkdirs() }

    /** Copia todos los archivos válidos a una carpeta con fecha. Devuelve su nombre, o null si no había nada que copiar. */
    @Synchronized fun respaldar(ctx: Context): String? = try {
        val nombre = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val destino = File(raiz(ctx), nombre)
        var n = 0
        for (a in ARCHIVOS) {
            val t = leer(ctx, a) ?: continue
            if (!valido(t)) continue          // un archivo dañado nunca pisa un respaldo bueno
            destino.mkdirs()
            File(destino, a).writeText(t)
            n++
        }
        val todos = (raiz(ctx).listFiles() ?: emptyArray()).filter { it.isDirectory }.sortedBy { it.name }
        if (todos.size > MAX_RESPALDOS) todos.take(todos.size - MAX_RESPALDOS).forEach { it.deleteRecursively() }
        if (n > 0) nombre else null
    } catch (e: Exception) {
        null
    }

    fun respaldos(ctx: Context): List<String> =
        (raiz(ctx).listFiles() ?: emptyArray()).filter { it.isDirectory }.map { it.name }.sorted()

    /** Restaura desde el respaldo más reciente que tenga todos sus archivos válidos. Devuelve su nombre o null. */
    @Synchronized fun restaurar(ctx: Context): String? {
        val carpetas = (raiz(ctx).listFiles() ?: emptyArray()).filter { it.isDirectory }.sortedByDescending { it.name }
        for (c in carpetas) {
            val archivos = c.listFiles()?.filter { it.isFile } ?: continue
            if (archivos.isEmpty() || archivos.any { !valido(try { it.readText() } catch (e: Exception) { null }) }) continue
            for (f in archivos) escribir(ctx, f.name, f.readText())
            return c.name
        }
        return null
    }
}

/** Memoria cognitiva persistente: diario (episodios y decisiones) + grafo de conocimiento, con autorreparación al cargar. */
object Recuerdos {
    val diario = Diario()
    val grafo = Grafo()
    @Volatile private var cargado = false
    @Volatile private var sucio = false
    @Volatile var reparado = ""          // nombre del respaldo usado si hubo que recuperar al cargar

    @Synchronized fun cargar(ctx: Context) {
        if (cargado) return
        cargado = true
        var danado = false
        val g = Almacen.leer(ctx, "grafo.json")
        if (g != null) { try { grafo.desdeJson(JSONObject(g)) } catch (e: Exception) { danado = true } }
        val d = Almacen.leer(ctx, "diario.json")
        if (d != null) { try { diario.desdeJson(JSONObject(d)) } catch (e: Exception) { danado = true } }
        if (danado) {
            val r = Almacen.restaurar(ctx)
            if (r != null) {
                reparado = r
                try { Almacen.leer(ctx, "grafo.json")?.let { grafo.desdeJson(JSONObject(it)) } } catch (_: Exception) {}
                try { Almacen.leer(ctx, "diario.json")?.let { diario.desdeJson(JSONObject(it)) } } catch (_: Exception) {}
                Bus.publicar("memoria.reparada", r)
            } else {
                Bus.publicar("memoria.danada", "sin respaldo válido")
            }
        }
    }

    fun marcar() { sucio = true }

    /** Vuelve a leer todo desde disco (tras restaurar un respaldo). */
    fun recargar(ctx: Context) {
        synchronized(this) { cargado = false; sucio = false }
        cargar(ctx)
    }

    /** Guarda si hubo cambios. Pensado para hilos de fondo. */
    fun volcar(ctx: Context) {
        if (!sucio) return
        sucio = false
        val ok = Almacen.escribir(ctx, "grafo.json", grafo.aJson().toString()) and Almacen.escribir(ctx, "diario.json", diario.aJson().toString())
        if (!ok) { sucio = true; Bus.publicar("error.memoria.guardado", "no se pudo escribir en disco") }
    }

    /**
     * Resumen breve de lo que de verdad tiene relación con la consulta (nada si no hay coincidencias):
     * así el prompt no crece en vano y la primera respuesta no se retrasa.
     */
    fun bloque(consulta: String, maxChars: Int, ahora: Long = System.currentTimeMillis()): String {
        if (maxChars < 60) return ""
        val sb = StringBuilder()
        for (h in grafo.buscar(consulta, 3)) {
            val etiqueta = if (h.tipo == Grafo.HECHO) "" else " (${h.tipo.lowercase()})"
            val linea = "- ${h.sujeto} ${h.relacion} ${h.objeto}$etiqueta\n"
            if (sb.length + linea.length > maxChars) break
            sb.append(linea)
        }
        for (e in diario.recordar(consulta, 2, ahora)) {
            val linea = "- Antes: ${e.texto.take(110)}\n"
            if (sb.length + linea.length > maxChars) break
            sb.append(linea)
        }
        return sb.toString().trimEnd()
    }
}
