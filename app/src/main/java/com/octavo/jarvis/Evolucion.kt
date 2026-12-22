package com.octavo.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Parametro(val nombre: String, val descripcion: String, val min: Int, val max: Int, val defecto: Int, var valor: Int)

class Version(
    val numero: Int, val t: Long, val cambio: String, val motivo: String,
    val antes: Map<String, Int>,            // valores ANTES del cambio: es a lo que se vuelve si sale mal
    val metricaAntes: Double, val muestrasAntes: Int,
    var estado: String = "en prueba",       // en prueba, estable, revertida
    var metricaDespues: Double = 0.0
)

/**
 * Banco de parámetros versionado (puro, sin Android). Cada cambio guarda cómo estaba todo antes, se prueba con tráfico
 * real y se declara estable o se revierte solo si empeora la métrica. Los valores siempre se mantienen dentro de sus límites.
 */
class Ajustador {
    val params = LinkedHashMap<String, Parametro>()
    val versiones = ArrayList<Version>()
    private var sig = 1

    fun definir(nombre: String, descripcion: String, min: Int, max: Int, defecto: Int) {
        params[nombre] = Parametro(nombre, descripcion, min, max, defecto, defecto)
    }

    fun valor(nombre: String): Int = params[nombre]?.valor ?: 0

    private fun foto(): Map<String, Int> = params.mapValues { it.value.valor }

    /** Aplica un cambio dentro de límites y abre una versión «en prueba». Devuelve null si el parámetro no existe o no cambia nada. */
    fun aplicar(nombre: String, nuevo: Int, motivo: String, metrica: Double, muestras: Int, ahora: Long): Version? {
        val p = params[nombre] ?: return null
        val v = nuevo.coerceIn(p.min, p.max)
        if (v == p.valor) return null
        val antes = foto()
        val ver = Version(sig++, ahora, "$nombre: ${p.valor} → $v", motivo, antes, metrica, muestras)
        p.valor = v
        versiones.add(ver)
        while (versiones.size > 30) versiones.removeAt(0)
        return ver
    }

    fun enPrueba(): Version? = versiones.lastOrNull { it.estado == "en prueba" }

    /** Con suficientes muestras nuevas, compara (menor es mejor): si empeoró más de un 25 %, revierte; si no, queda estable. */
    fun evaluar(metricaAhora: Double, muestrasAhora: Int, minimoMuestras: Int = 10): String? {
        val v = enPrueba() ?: return null
        if (muestrasAhora - v.muestrasAntes < minimoMuestras) return null
        v.metricaDespues = metricaAhora
        return if (v.metricaAntes > 0 && metricaAhora > v.metricaAntes * 1.25) {
            revertir(v)
            "Revertí «${v.cambio}»: la métrica empeoró de %.1f a %.1f".format(v.metricaAntes, metricaAhora)
        } else {
            v.estado = "estable"
            "«${v.cambio}» quedó como estable (%.1f → %.1f)".format(v.metricaAntes, metricaAhora)
        }
    }

    fun revertir(v: Version) {
        for ((k, x) in v.antes) params[k]?.let { it.valor = x.coerceIn(it.min, it.max) }
        v.estado = "revertida"
    }

    /** Deshace el último cambio que no esté ya revertido. Devuelve su descripción. */
    fun revertirUltimo(): String? {
        val v = versiones.lastOrNull { it.estado != "revertida" } ?: return null
        revertir(v)
        return v.cambio
    }

    /** Vuelve a los valores de la última versión estable (o a los de fábrica si no hay ninguna). */
    fun restaurarEstable(): String {
        val e = versiones.lastOrNull { it.estado == "estable" }
        if (e == null) {
            params.values.forEach { it.valor = it.defecto }
            return "valores de fábrica"
        }
        // el estado estable es el que resultó de aplicar ese cambio: antes + el cambio
        val despues = HashMap(e.antes)
        val nombre = e.cambio.substringBefore(':')
        val destino = e.cambio.substringAfter("→ ", "").trim().toIntOrNull()
        if (destino != null) despues[nombre] = destino
        for ((k, x) in despues) params[k]?.let { it.valor = x.coerceIn(it.min, it.max) }
        return "la versión ${e.numero}"
    }

    fun aJson(): JSONObject {
        val p = JSONObject()
        for ((k, v) in params) p.put(k, v.valor)
        val arr = JSONArray()
        for (v in versiones) {
            val a = JSONObject()
            for ((k, x) in v.antes) a.put(k, x)
            arr.put(
                JSONObject().put("n", v.numero).put("t", v.t).put("c", v.cambio).put("m", v.motivo)
                    .put("a", a).put("ma", v.metricaAntes).put("sa", v.muestrasAntes)
                    .put("e", v.estado).put("md", v.metricaDespues)
            )
        }
        return JSONObject().put("params", p).put("versiones", arr)
    }

    fun desdeJson(o: JSONObject) {
        o.optJSONObject("params")?.let { p ->
            for (k in params.keys) if (p.has(k)) params[k]?.let { it.valor = p.getInt(k).coerceIn(it.min, it.max) }
        }
        versiones.clear()
        o.optJSONArray("versiones")?.let { arr ->
            for (i in 0 until arr.length()) {
                val j = arr.getJSONObject(i)
                val antes = HashMap<String, Int>()
                j.optJSONObject("a")?.let { a -> for (k in a.keys()) antes[k] = a.getInt(k) }
                versiones.add(Version(j.getInt("n"), j.optLong("t", 0L), j.optString("c", ""), j.optString("m", ""), antes, j.optDouble("ma", 0.0), j.optInt("sa", 0), j.optString("e", "en prueba"), j.optDouble("md", 0.0)))
                if (j.getInt("n") >= sig) sig = j.getInt("n") + 1
            }
        }
    }
}

/**
 * Autoevolución real y acotada: mide cada módulo, detecta los que fallan o son lentos, propone ajustes de PARÁMETROS
 * del propio sistema (no reescribe código ni toca el modelo), los prueba con tráfico real, compara antes y después
 * y se revierte sola si empeora. Todo queda en un historial de versiones.
 */
object Evolucion {
    class Propuesta(val id: Int, val texto: String, val parametro: String?, val nuevo: Int, val motivo: String)

    val banco = Ajustador().apply {
        definir("contexto_cognitivo", "caracteres máximos de recuerdos y datos que se añaden al prompt", 150, 900, 450)
        definir("acciones_hora", "acciones autónomas máximas por hora", 5, 200, 40)
        definir("consolidar_horas", "cada cuántas horas se consolida la memoria", 6, 168, 24)
    }

    @Volatile private var cargado = false
    @Volatile private var propuestas: List<Propuesta> = emptyList()

    @Synchronized fun cargar(ctx: Context) {
        if (cargado) return
        cargado = true
        val t = Almacen.leer(ctx, "evolucion.json") ?: return
        try { banco.desdeJson(JSONObject(t)) } catch (e: Exception) { Bus.publicar("error.evolucion", "evolucion.json ilegible") }
        Gobernanza.fijarLimiteHora(banco.valor("acciones_hora"))
    }

    fun recargar(ctx: Context) {
        synchronized(this) { cargado = false }
        cargar(ctx)
    }

    fun guardar(ctx: Context) { Almacen.escribir(ctx, "evolucion.json", banco.aJson().toString()) }

    fun valor(nombre: String): Int = banco.valor(nombre)

    /** Analiza métricas reales y arma propuestas. Sin muestras suficientes no propone nada. */
    @Synchronized fun proponer(ctx: Context): List<Propuesta> {
        cargar(ctx)
        val r = ArrayList<Propuesta>()
        fun nueva(texto: String, param: String?, valor: Int, motivo: String) { r.add(Propuesta(r.size + 1, texto, param, valor, motivo)) }
        val primera = Telemetria.ema("primera_palabra_s")
        if (Telemetria.muestras("primera_palabra_s") >= 5 && primera > 8.0 && valor("contexto_cognitivo") > 200)
            nueva("Reducir el contexto cognitivo a ${valor("contexto_cognitivo") * 7 / 10} caracteres", "contexto_cognitivo", valor("contexto_cognitivo") * 7 / 10,
                "la primera palabra tarda %.1f s de media y menos texto en el prompt la adelanta".format(primera))
        if (Recursos.saturaciones() >= 5 && valor("acciones_hora") > 20)
            nueva("Bajar el límite de acciones autónomas a 20 por hora", "acciones_hora", 20, "el teléfono se saturó ${Recursos.saturaciones()} veces")
        if (Telemetria.muestras("confianza") >= 10 && Telemetria.ema("confianza") < 50)
            nueva("Activar la búsqueda en internet y el multimodelo si no lo están", null, 0, "la confianza media de mis respuestas es %.0f/100".format(Telemetria.ema("confianza")))
        for (f in Telemetria.filas()) {
            if (f.llamadas >= 5 && f.errores * 100 / f.llamadas >= 25)
                nueva("Revisar el módulo «${f.nombre}»: falla ${f.errores} de ${f.llamadas} veces", null, 0, "último error: ${f.ultimoError}")
        }
        val lecciones = Recuerdos.diario.lecciones(1)
        if (lecciones.isNotEmpty()) nueva("Repasar la corrección más reciente: ${lecciones.first().decision}", null, 0, lecciones.first().correccion.ifEmpty { lecciones.first().resultado })
        propuestas = r
        return r
    }

    fun resumenPropuestas(ctx: Context): String {
        val p = proponer(ctx)
        return if (p.isEmpty()) "No veo nada que mejorar con los datos que tengo." else "Mejoras posibles: " + p.joinToString("; ") { it.texto }
    }

    /** Aplica la propuesta n (solo las que cambian un parámetro). Devuelve lo ocurrido. */
    fun aplicar(ctx: Context, n: Int): String {
        cargar(ctx)
        val p = propuestas.getOrNull(n - 1) ?: return "No tengo la propuesta $n; diga «qué debes mejorar» primero."
        val param = p.parametro ?: return "Esa propuesta es una recomendación manual, no un ajuste que yo pueda hacer sola: ${p.texto}."
        val v = banco.aplicar(param, p.nuevo, p.motivo, Telemetria.ema("primera_palabra_s"), Telemetria.muestras("primera_palabra_s"), System.currentTimeMillis())
            ?: return "Ese ajuste no cambia nada."
        if (param == "acciones_hora") Gobernanza.fijarLimiteHora(banco.valor(param))
        guardar(ctx)
        Gobernanza.auditar("evolución", Gobernanza.Permiso.AJUSTAR_PARAMETROS, v.cambio, "versión ${v.numero} en prueba")
        Bus.publicar("evolucion.cambio", v.cambio)
        Recuerdos.diario.decidir("autoajuste", v.cambio, v.motivo, System.currentTimeMillis()); Recuerdos.marcar()
        return "Hecho: ${v.cambio} (versión ${v.numero}). La pruebo con las próximas respuestas y, si empeora, la revierto sola."
    }

    /** Lo llama el tic: cierra la prueba de la versión abierta. Devuelve un aviso si decidió algo. */
    fun vigilar(ctx: Context): String? {
        cargar(ctx)
        val msg = banco.evaluar(Telemetria.ema("primera_palabra_s"), Telemetria.muestras("primera_palabra_s")) ?: return null
        Gobernanza.fijarLimiteHora(banco.valor("acciones_hora"))
        guardar(ctx)
        Gobernanza.auditar("evolución", Gobernanza.Permiso.AJUSTAR_PARAMETROS, msg, "evaluación automática")
        Bus.publicar("evolucion.evaluada", msg)
        return msg
    }

    fun revertirUltimo(ctx: Context): String {
        cargar(ctx)
        val c = banco.revertirUltimo() ?: return "No hay ningún cambio que revertir."
        Gobernanza.fijarLimiteHora(banco.valor("acciones_hora"))
        guardar(ctx)
        return "Revertí «$c»."
    }

    fun restaurarEstable(ctx: Context): String {
        cargar(ctx)
        val d = banco.restaurarEstable()
        Gobernanza.fijarLimiteHora(banco.valor("acciones_hora"))
        guardar(ctx)
        return "Volví a $d."
    }

    fun historial(ctx: Context): String {
        cargar(ctx)
        if (banco.versiones.isEmpty()) return "Todavía no he cambiado ningún parámetro mío. Valores: " + banco.params.values.joinToString { "${it.nombre}=${it.valor}" } + "."
        val f = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        return "Historial de cambios:\n" + banco.versiones.takeLast(8).joinToString("\n") {
            "v${it.numero} ${f.format(Date(it.t))}: ${it.cambio} — ${it.estado} (${"%.1f".format(it.metricaAntes)} → ${"%.1f".format(it.metricaDespues)} s)"
        }
    }

    /** Rendimiento por módulo para el informe de estado. */
    fun rendimiento(): String {
        val filas = Telemetria.filas().take(6)
        if (filas.isEmpty()) return "sin mediciones todavía"
        return filas.joinToString("; ") { "${it.nombre}: ${it.llamadas} llamadas, ${it.mediaMs} ms, ${it.errores} errores" }
    }
}
