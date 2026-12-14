package com.octavo.jarvis

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Seguridad y gobernanza de todo lo que Jarvis hace POR SU CUENTA (lo que tú le pides directamente no pasa por aquí).
 * Permisos granulares, niveles de autonomía con interruptor general, aprobación humana, límites de ritmo,
 * detección de ritmo anómalo (freno automático) y auditoría en un archivo local.
 */
object Gobernanza {
    enum class Permiso(val etiqueta: String, val sensible: Boolean) {
        LEER_MEMORIA("leer mi memoria", false),
        ESCRIBIR_MEMORIA("escribir en mi memoria", false),
        BUSCAR_WEB("buscar en internet", false),
        TAREAS_FONDO("trabajar en segundo plano", false),
        CREAR_ARCHIVOS("crear archivos", true),
        DESCARGAR("descargar archivos", true),
        AJUSTAR_PARAMETROS("ajustar mis propios parámetros", true),
        USAR_EXTENSIONES("usar extensiones", true)
    }

    const val APAGADA = 0
    const val SOLO_PREGUNTA = 1
    const val SUPERVISADA = 2
    const val AMPLIA = 3

    enum class Veredicto { PERMITIR, PEDIR, DENEGAR }

    class Dictamen(val veredicto: Veredicto, val motivo: String)

    class Pendiente(val id: Int, val permiso: Permiso, val accion: String, val t: Long, val ejecutar: (() -> String)?)

    private const val PREFS = "gobernanza"
    private const val VIGENCIA_PEND = 24 * 3_600_000L
    private const val LIMITE_HORA_DEFECTO = 40

    @Volatile private var app: Context? = null
    private val cola = ArrayList<Pendiente>()
    private var sigPend = 1
    private val acciones = ArrayList<Pair<Long, String>>()        // (hora, permiso): ventana deslizante para el ritmo
    private val ultimas = ArrayDeque<String>()

    fun iniciar(ctx: Context) { app = ctx.applicationContext }

    private fun prefs() = app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun nivel(): Int = prefs()?.getInt("nivel", SUPERVISADA) ?: SUPERVISADA
    fun fijarNivel(n: Int, motivo: String = "orden del usuario") {
        val v = n.coerceIn(APAGADA, AMPLIA)
        prefs()?.edit()?.putInt("nivel", v)?.apply()
        auditar("gobernanza", null, "autonomía a ${nombreNivel(v)}", motivo)
        Bus.publicar("gobernanza.nivel", nombreNivel(v))
    }

    fun nombreNivel(n: Int): String = when (n) {
        APAGADA -> "apagada"
        SOLO_PREGUNTA -> "solo con permiso (pregunta todo)"
        SUPERVISADA -> "supervisada (solo lo seguro sola)"
        else -> "amplia (pide solo lo muy sensible)"
    }

    fun limiteHora(): Int = prefs()?.getInt("limite_hora", LIMITE_HORA_DEFECTO) ?: LIMITE_HORA_DEFECTO
    fun fijarLimiteHora(n: Int) { prefs()?.edit()?.putInt("limite_hora", n.coerceIn(5, 200))?.apply() }

    fun permisoActivo(p: Permiso): Boolean = prefs()?.getBoolean("p_" + p.name, true) ?: true
    fun fijarPermiso(p: Permiso, on: Boolean) {
        prefs()?.edit()?.putBoolean("p_" + p.name, on)?.apply()
        auditar("gobernanza", p, if (on) "permiso concedido" else "permiso retirado", "orden del usuario")
    }

    /** Decide si una acción autónoma puede hacerse ya, necesita tu aprobación o está prohibida. */
    @Synchronized fun decidir(permiso: Permiso, accion: String, ahora: Long = System.currentTimeMillis()): Dictamen {
        val d = evaluar(permiso, ahora)
        auditar("núcleo", permiso, accion, d.veredicto.name + ": " + d.motivo)
        return d
    }

    /** La regla de niveles, sin estado (se prueba en la JVM). */
    fun veredictoPara(nivel: Int, permiso: Permiso): Veredicto = when {
        nivel <= APAGADA -> Veredicto.DENEGAR
        nivel == SOLO_PREGUNTA -> Veredicto.PEDIR
        permiso == Permiso.DESCARGAR || permiso == Permiso.USAR_EXTENSIONES -> Veredicto.PEDIR
        permiso.sensible && nivel < AMPLIA -> Veredicto.PEDIR
        else -> Veredicto.PERMITIR
    }

    private fun evaluar(permiso: Permiso, ahora: Long): Dictamen {
        val n = nivel()
        if (n == APAGADA) return Dictamen(Veredicto.DENEGAR, "la autonomía está apagada")
        if (!permisoActivo(permiso)) return Dictamen(Veredicto.DENEGAR, "permiso retirado: ${permiso.etiqueta}")
        acciones.removeAll { ahora - it.first > 3_600_000L }
        if (acciones.size >= limiteHora()) {
            frenar("más de ${limiteHora()} acciones autónomas en una hora")
            return Dictamen(Veredicto.DENEGAR, "límite de ritmo superado")
        }
        val v = veredictoPara(n, permiso)
        if (v == Veredicto.PERMITIR) acciones.add(ahora to permiso.name)
        return Dictamen(v, if (v == Veredicto.PERMITIR) "permitido por el nivel ${nombreNivel(n)}" else "requiere su aprobación")
    }

    /** Freno automático ante un ritmo anómalo: baja a «solo con permiso» y lo avisa. */
    private fun frenar(motivo: String) {
        if (nivel() > SOLO_PREGUNTA) {
            prefs()?.edit()?.putInt("nivel", SOLO_PREGUNTA)?.apply()
            auditar("gobernanza", null, "freno automático", motivo)
            Bus.publicar("gobernanza.anomalia", motivo)
        }
    }

    // ---------- Aprobación humana ----------

    /** Deja una acción esperando tu «aprueba». Las pendientes no sobreviven a un reinicio de la app (la acción es código). */
    @Synchronized fun solicitar(permiso: Permiso, accion: String, ejecutar: (() -> String)?): Int {
        val ahora = System.currentTimeMillis()
        cola.removeAll { ahora - it.t > VIGENCIA_PEND }
        cola.firstOrNull { it.accion == accion }?.let { return it.id }
        while (cola.size >= 10) cola.removeAt(0)
        val p = Pendiente(sigPend++, permiso, accion, ahora, ejecutar)
        cola.add(p)
        auditar("núcleo", permiso, accion, "esperando aprobación #${p.id}")
        Bus.publicar("gobernanza.pide", "#${p.id} $accion")
        return p.id
    }

    @Synchronized fun pendientes(): List<Pendiente> = cola.toList()

    /** Aprueba (y ejecuta) la pendiente `id`, o la más antigua si es null. Devuelve lo que ocurrió. */
    fun aprobar(id: Int?): String {
        if (nivel() == APAGADA) return "La autonomía está apagada: no ejecuto nada pendiente. Enciéndala primero si quiere seguir."
        val p = synchronized(this) {
            if (id == null && cola.size > 1) return "Hay ${cola.size} acciones esperando: diga «aprueba» y el número (#${cola.joinToString { it.id.toString() }})."
            val x = if (id == null) cola.firstOrNull() else cola.firstOrNull { it.id == id }
            if (x != null) cola.remove(x)
            x
        } ?: return "No hay nada pendiente de aprobar, señor."
        auditar("usuario", p.permiso, p.accion, "aprobada #${p.id}")
        val f = p.ejecutar ?: return "Aprobado: ${p.accion}."
        return try {
            f()
        } catch (e: Exception) {
            auditar("núcleo", p.permiso, p.accion, "falló: ${e.message}")
            "Aprobé «${p.accion}», pero falló: ${e.message}"
        }
    }

    @Synchronized fun rechazar(id: Int?): String {
        val p = (if (id == null) cola.firstOrNull() else cola.firstOrNull { it.id == id })
            ?: return "No hay nada pendiente, señor."
        cola.remove(p)
        auditar("usuario", p.permiso, p.accion, "rechazada #${p.id}")
        return "Descartado: ${p.accion}."
    }

    // ---------- Auditoría ----------

    private fun archivo(): File? = app?.let { File(Almacen.dir(it), "auditoria.log") }

    fun auditar(actor: String, permiso: Permiso?, accion: String, resultado: String) {
        val hora = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val linea = "$hora | $actor | ${permiso?.name ?: "-"} | ${accion.replace('\n', ' ').take(120)} | ${resultado.replace('\n', ' ').take(120)}"
        synchronized(ultimas) {
            ultimas.addLast(linea)
            while (ultimas.size > 100) ultimas.removeFirst()
        }
        try {
            val f = archivo() ?: return
            if (f.exists() && f.length() > 300_000L) f.renameTo(File(f.path + ".1"))
            f.appendText(linea + "\n")
        } catch (_: Exception) {
        }
    }

    fun ultimasAuditorias(n: Int): List<String> = synchronized(ultimas) { ultimas.toList().takeLast(n) }

    fun resumen(): String {
        val sb = StringBuilder("Autonomía ${nombreNivel(nivel())}; límite ${limiteHora()} acciones por hora.")
        val retirados = Permiso.values().filter { !permisoActivo(it) }
        if (retirados.isNotEmpty()) sb.append(" Permisos retirados: ").append(retirados.joinToString { it.etiqueta }).append('.')
        val n = pendientes().size
        if (n > 0) sb.append(" Hay $n acción(es) esperando su aprobación.")
        return sb.toString()
    }
}
