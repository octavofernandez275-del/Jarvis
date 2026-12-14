package com.octavo.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Sub(
    var titulo: String,
    var funcion: String,            // "tarea": la ejecuta el agente de tareas; "usuario": un paso que confirma el usuario
    var dependeDe: Int = -1,        // índice de otro paso que debe estar hecho antes
    var estado: Int = Voluntad.S_PEND,
    var tareaId: Long = 0L,
    var intentos: Int = 0,
    var pedido: Boolean = false     // ya se le avisó o se le pidió aprobación (no se repite)
)

class Objetivo(
    val id: Long,
    var titulo: String,
    var prioridad: Int,             // 1..5
    var proyecto: String,
    val subs: MutableList<Sub>,
    var estado: Int = Voluntad.ACTIVO,
    val creado: Long = System.currentTimeMillis(),
    var vence: Long = 0L,
    var ultimoAvance: Long = System.currentTimeMillis()
) {
    fun progreso(): Int = if (subs.isEmpty()) 0 else subs.count { it.estado == Voluntad.S_HECHA } * 100 / subs.size
}

/**
 * Voluntad: objetivos persistentes con prioridad, fecha, proyecto y pasos con dependencias.
 * Divide lo complejo en pasos (por plantillas, sin inventar), elige el siguiente según importancia, urgencia y recursos,
 * lo ejecuta con el agente de tareas existente (si la gobernanza lo permite) o lo avisa/pide aprobación, y sobrevive a reinicios.
 */
object Voluntad {
    const val ACTIVO = 0
    const val PAUSADO = 1
    const val COMPLETO = 2
    const val BLOQUEADO = 3

    const val S_PEND = 0
    const val S_CURSO = 1
    const val S_HECHA = 2
    const val S_FALLO = 3

    private const val DIA = 86_400_000L

    private val lista = ArrayList<Objetivo>()
    @Volatile private var cargado = false
    private var sig = 1L

    // ---------- Persistencia ----------

    @Synchronized private fun cargar(ctx: Context) {
        if (cargado) return
        cargado = true
        val t = Almacen.leer(ctx, "objetivos.json") ?: return
        try {
            val arr = JSONObject(t).optJSONArray("objetivos") ?: return
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val subs = ArrayList<Sub>()
                o.optJSONArray("subs")?.let { a ->
                    for (k in 0 until a.length()) {
                        val s = a.getJSONObject(k)
                        subs.add(Sub(s.getString("t"), s.optString("f", "usuario"), s.optInt("d", -1), s.optInt("e", S_PEND), s.optLong("tarea", 0L), s.optInt("n", 0), false))   // «pedido» no se conserva: las aprobaciones pendientes no sobreviven a un reinicio
                    }
                }
                val ob = Objetivo(o.getLong("id"), o.getString("t"), o.optInt("p", 3), o.optString("proy", ""), subs, o.optInt("e", ACTIVO), o.optLong("c", 0L), o.optLong("v", 0L), o.optLong("u", 0L))
                lista.add(ob)
                if (ob.id >= sig) sig = ob.id + 1
            }
        } catch (e: Exception) {
            lista.clear()
            Bus.publicar("error.voluntad", "objetivos.json ilegible: ${e.message}")
        }
    }

    private fun guardar(ctx: Context) {
        val arr = JSONArray()
        synchronized(this) {
            for (o in lista) {
                val subs = JSONArray()
                for (s in o.subs) subs.put(JSONObject().put("t", s.titulo).put("f", s.funcion).put("d", s.dependeDe).put("e", s.estado).put("tarea", s.tareaId).put("n", s.intentos).put("p", s.pedido))
                arr.put(JSONObject().put("id", o.id).put("t", o.titulo).put("p", o.prioridad).put("proy", o.proyecto).put("e", o.estado).put("c", o.creado).put("v", o.vence).put("u", o.ultimoAvance).put("subs", subs))
            }
        }
        Almacen.escribir(ctx, "objetivos.json", JSONObject().put("objetivos", arr).toString())
    }

    // ---------- Plantillas de descomposición (puras) ----------

    private val rxInvestigar = Regex("""^(?:investiga|investigar|averigua|estudia|analiza|busca|compara)\b""")
    private val rxDocumento = Regex("""\b(informe|documento|presentacion|reporte|pdf|word|powerpoint)\b""")
    private val rxProgramar = Regex("""\b(programa|programar|app|aplicacion|codigo|script|desarrolla|desarrollar|sitio web)\b""")

    /** Pasos para un objetivo. Son plantillas honestas: solo se delegan al agente los pasos que él sabe hacer de verdad. */
    fun descomponer(titulo: String): List<Sub> {
        val f = Parsers.fold(titulo.trim())
        val tema = titulo.trim()
            .replace(Regex("""(?i)^(?:haz|hazme|crea|genera|prepara|escribe|redacta)\s+(?:me\s+)?(?:un|una)?\s*(?:informe|documento|presentaci[oó]n|reporte)\s+(?:sobre|de|acerca de)?\s*"""), "")
            .replace(Regex("""(?i)^(?:investiga|investigar|averigua|estudia|analiza|busca|compara)\s+(?:sobre\s+|acerca de\s+)?"""), "")
            .ifEmpty { titulo.trim() }
        return when {
            rxDocumento.containsMatchIn(f) -> listOf(
                Sub("Investiga: $tema", "tarea"),
                Sub("Crea un informe sobre $tema", "tarea", dependeDe = 0),
                Sub("Revisar el documento generado y corregir lo que haga falta", "usuario", dependeDe = 1)
            )
            rxProgramar.containsMatchIn(f) -> listOf(
                Sub("Definir los requisitos y qué significa «terminado»", "usuario"),
                Sub("Diseñar la estructura (pantallas, datos, módulos)", "usuario", dependeDe = 0),
                Sub("Implementar la primera versión", "usuario", dependeDe = 1),
                Sub("Probar en el teléfono y anotar los fallos", "usuario", dependeDe = 2)
            )
            rxInvestigar.containsMatchIn(f) -> listOf(
                Sub("Investiga: $tema", "tarea"),
                Sub("Revisar el resumen y decidir qué hacer con él", "usuario", dependeDe = 0)
            )
            else -> listOf(
                Sub("Definir el alcance y el resultado esperado", "usuario"),
                Sub("Investiga: $tema", "tarea", dependeDe = 0),
                Sub("Ejecutar el plan con lo reunido", "usuario", dependeDe = 1),
                Sub("Revisar resultados y corregir el plan", "usuario", dependeDe = 2)
            )
        }
    }

    /** Importancia + urgencia + antigüedad. Un objetivo vencido sube mucho. */
    fun puntaje(prioridad: Int, creado: Long, vence: Long, ahora: Long): Double {
        var p = prioridad * 20.0
        if (vence > 0) {
            val dias = (vence - ahora) / DIA.toDouble()
            p += if (dias < 0) 40.0 else maxOf(0.0, 30.0 - dias * 3)
        }
        return p + minOf(10.0, (ahora - creado) / DIA.toDouble())
    }

    /** Índice del primer paso pendiente cuya dependencia ya está hecha, o -1. */
    fun pasoListo(o: Objetivo): Int {
        for ((i, s) in o.subs.withIndex()) {
            if (s.estado != S_PEND) continue
            if (s.dependeDe < 0 || (s.dependeDe < o.subs.size && o.subs[s.dependeDe].estado == S_HECHA)) return i
        }
        return -1
    }

    // ---------- Gestión ----------

    @Synchronized fun crear(ctx: Context, titulo: String, prioridad: Int = 3, proyecto: String = "", dias: Int = 0): Objetivo {
        cargar(ctx)
        val ahora = System.currentTimeMillis()
        val o = Objetivo(sig++, titulo.trim().take(160), prioridad.coerceIn(1, 5), proyecto.trim().take(40), descomponer(titulo).toMutableList(), vence = if (dias > 0) ahora + dias * DIA else 0L, creado = ahora)
        lista.add(o)
        guardar(ctx)
        Bus.publicar("objetivo.nuevo", o.titulo)
        Recuerdos.diario.decidir("nuevo objetivo", o.titulo, "dividido en ${o.subs.size} pasos", ahora)
        Recuerdos.marcar()
        return o
    }

    /** Los que no están completos, del más viejo al más nuevo: así los numera la voz («objetivo 2»). */
    @Synchronized fun abiertos(ctx: Context): List<Objetivo> {
        cargar(ctx)
        return lista.filter { it.estado != COMPLETO }.sortedBy { it.creado }
    }

    @Synchronized fun porNumero(ctx: Context, n: Int): Objetivo? = abiertos(ctx).getOrNull(n - 1)

    @Synchronized fun pausar(ctx: Context, n: Int): Boolean {
        val o = porNumero(ctx, n) ?: return false
        o.estado = PAUSADO
        guardar(ctx)
        return true
    }

    @Synchronized fun reanudar(ctx: Context, n: Int): Boolean {
        val o = porNumero(ctx, n) ?: return false
        o.estado = ACTIVO
        o.subs.filter { it.estado == S_FALLO }.forEach { it.estado = S_PEND; it.intentos = 0; it.pedido = false }
        guardar(ctx)
        return true
    }

    @Synchronized fun eliminar(ctx: Context, n: Int): Boolean {
        val o = porNumero(ctx, n) ?: return false
        lista.remove(o)
        guardar(ctx)
        return true
    }

    /** El usuario confirma que un paso manual (o cualquiera) está hecho. */
    @Synchronized fun completarPaso(ctx: Context, nObj: Int, nPaso: Int): String? {
        val o = porNumero(ctx, nObj) ?: return null
        val s = o.subs.getOrNull(nPaso - 1) ?: return null
        s.estado = S_HECHA
        o.ultimoAvance = System.currentTimeMillis()
        revisarCierre(ctx, o)
        guardar(ctx)
        return s.titulo
    }

    private fun revisarCierre(ctx: Context, o: Objetivo) {
        if (o.estado != COMPLETO && o.subs.isNotEmpty() && o.subs.all { it.estado == S_HECHA }) {
            o.estado = COMPLETO
            val ahora = System.currentTimeMillis()
            Recuerdos.diario.anotar("Objetivo cumplido: ${o.titulo}", o.proyecto.ifEmpty { "objetivos" }, 1, 4, ahora)
            Recuerdos.marcar()
            Bus.publicar("objetivo.completo", o.titulo)
        }
    }

    // ---------- Sincronización con el agente de tareas ----------

    /** Pone al día los pasos delegados leyendo el estado real de sus tareas. Devuelve avisos para el usuario. */
    @Synchronized fun sincronizar(ctx: Context): List<String> {
        cargar(ctx)
        val avisos = ArrayList<String>()
        var cambio = false
        for (o in lista) {
            if (o.estado == COMPLETO) continue
            for (s in o.subs) {
                if (s.estado != S_CURSO) continue
                val t = Tareas.buscar(ctx, s.tareaId)
                when {
                    t == null -> { s.estado = S_PEND; s.tareaId = 0L; s.pedido = false; cambio = true }       // la borraron: se reintenta
                    t.estado == Tareas.HECHA -> {
                        s.estado = S_HECHA; o.ultimoAvance = System.currentTimeMillis(); cambio = true
                        avisos.add("Avancé en «${o.titulo}»: terminé «${s.titulo}».")
                    }
                    t.estado == Tareas.FALLO -> {
                        s.intentos++; cambio = true
                        Recuerdos.diario.decidir("paso de «${o.titulo}»", s.titulo, "delegado al agente de tareas", System.currentTimeMillis())
                            .also { Recuerdos.diario.resolver(it.id, "mal: falló (intento ${s.intentos})") }
                        Recuerdos.marcar()
                        if (s.intentos < 2) { s.estado = S_PEND; s.tareaId = 0L; s.pedido = false }
                        else {
                            s.estado = S_FALLO; o.estado = BLOQUEADO
                            avisos.add("El objetivo «${o.titulo}» quedó bloqueado: «${s.titulo}» falló dos veces. Dígame «reanuda el objetivo» cuando quiera reintentarlo.")
                        }
                    }
                }
            }
            revisarCierre(ctx, o)
        }
        if (cambio) guardar(ctx)
        return avisos
    }

    /**
     * Da el siguiente paso de lo más importante. Respeta recursos y gobernanza; un paso a la vez.
     * Devuelve un mensaje para el usuario si hay algo que decirle (avance, paso manual, petición de aprobación).
     */
    fun avanzar(ctx: Context): String? {
        val avisos = sincronizar(ctx)
        if (avisos.isNotEmpty()) return avisos.joinToString(" ")
        if (!Recursos.permiteFondo(ctx)) return null
        if (Tareas.todas(ctx).any { it.estado == Tareas.EN_CURSO }) return null
        val ahora = System.currentTimeMillis()
        val elegido: Pair<Objetivo, Int>? = synchronized(this) {
            lista.filter { it.estado == ACTIVO }
                .sortedByDescending { puntaje(it.prioridad, it.creado, it.vence, ahora) }
                .map { it to pasoListo(it) }.firstOrNull { it.second >= 0 }
        }
        val (o, i) = elegido ?: return null
        val s = o.subs[i]
        if (s.funcion == "usuario") {
            if (s.pedido) return null
            s.pedido = true
            guardar(ctx)
            val n = abiertos(ctx).indexOf(o) + 1
            return "Siguiente paso de «${o.titulo}»: ${s.titulo}. Dígame «completa el paso ${i + 1} del objetivo $n» cuando esté hecho."
        }
        if (s.pedido) return null
        val d = Gobernanza.decidir(Gobernanza.Permiso.TAREAS_FONDO, "«${o.titulo}»: ${s.titulo}", ahora)
        val lanzar: () -> String = {
            val t = Tareas.agregar(ctx, s.titulo)
            synchronized(this) { s.estado = S_CURSO; s.tareaId = t.id; s.pedido = true }
            guardar(ctx)
            Agente.ejecutar(ctx, t.id)
            "Empecé «${s.titulo}» para el objetivo «${o.titulo}»."
        }
        return when (d.veredicto) {
            Gobernanza.Veredicto.PERMITIR -> if (Ajustes.piloto(ctx)) lanzar() else pedir(ctx, o, s, lanzar)
            Gobernanza.Veredicto.PEDIR -> pedir(ctx, o, s, lanzar)
            Gobernanza.Veredicto.DENEGAR -> null
        }
    }

    private fun pedir(ctx: Context, o: Objetivo, s: Sub, lanzar: () -> String): String {
        s.pedido = true
        guardar(ctx)
        Gobernanza.solicitar(Gobernanza.Permiso.TAREAS_FONDO, "Objetivo «${o.titulo}»: ${s.titulo}", lanzar)
        return "Tengo listo un paso de «${o.titulo}»: ${s.titulo}. Necesito su aprobación: diga «aprueba»."
    }

    // ---------- Informes ----------

    fun riesgos(ctx: Context, ahora: Long = System.currentTimeMillis()): List<String> {
        val r = ArrayList<String>()
        val abiertos = abiertos(ctx)
        for (o in abiertos) {
            if (o.estado == BLOQUEADO) r.add("«${o.titulo}» está bloqueado")
            else if (o.vence > 0 && ahora > o.vence) r.add("«${o.titulo}» está vencido")
            else if (o.estado == ACTIVO && ahora - o.ultimoAvance > 7 * DIA) r.add("«${o.titulo}» lleva más de una semana sin avanzar")
        }
        if (abiertos.count { it.estado == ACTIVO } > 5) r.add("hay más de 5 objetivos activos a la vez: conviene pausar alguno")
        return r
    }

    fun agenda(ctx: Context): String {
        sincronizar(ctx)
        val ahora = System.currentTimeMillis()
        val abiertos = abiertos(ctx)
        val tareas = Tareas.abiertas(ctx)
        if (abiertos.isEmpty() && tareas.isEmpty()) return "No tengo objetivos ni tareas abiertas, señor. Dígame «nuevo objetivo …» y lo divido en pasos."
        val sb = StringBuilder()
        if (abiertos.isNotEmpty()) {
            sb.append("Objetivos (por importancia):")
            val orden = abiertos.sortedByDescending { puntaje(it.prioridad, it.creado, it.vence, ahora) }
            for (o in orden) {
                val n = abiertos.indexOf(o) + 1
                val estado = when (o.estado) { PAUSADO -> " [pausado]"; BLOQUEADO -> " [bloqueado]"; else -> "" }
                val prox = pasoListo(o).let { if (it >= 0 && o.estado == ACTIVO) " → siguiente: ${o.subs[it].titulo}" else "" }
                sb.append("\n$n. ${o.titulo}$estado, ${o.progreso()}%")
                if (o.proyecto.isNotEmpty()) sb.append(" (proyecto ${o.proyecto})")
                sb.append(prox)
            }
        }
        if (tareas.isNotEmpty()) sb.append("\nTareas abiertas: ${tareas.size}.")
        val riesgos = riesgos(ctx, ahora)
        if (riesgos.isNotEmpty()) sb.append("\nObstáculos a la vista: ").append(riesgos.joinToString("; ")).append('.')
        return sb.toString()
    }

    /** Vuelve a leer desde disco (tras restaurar un respaldo). */
    fun recargar(ctx: Context) {
        synchronized(this) { cargado = false; lista.clear(); sig = 1L }
        cargar(ctx)
    }

    fun activos(ctx: Context): Int = abiertos(ctx).count { it.estado == ACTIVO }
}
