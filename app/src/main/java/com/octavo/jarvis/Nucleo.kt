package com.octavo.jarvis

import android.content.Context
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Núcleo cognitivo: el coordinador de todos los subsistemas (bus, memoria, saber, gobernanza, recursos, metacognición,
 * voluntad, agentes, evolución y extensiones). El resto de la app solo habla con esta fachada:
 *   iniciar · tic (cada minuto) · alEntrada · contexto · alSalida · medicion · cambioDeTema · iniciativa · comando.
 * Ninguna llamada puede romper el chat: todo se mide y se captura aquí.
 */
object Nucleo {
    private const val PREFS = "nucleo"
    private const val AUTODIAG_MS = 6 * 3_600_000L

    @Volatile private var app: Context? = null
    @Volatile var listo = false
        private set
    @Volatile private var ultimoVolcado = 0L
    @Volatile private var ultimoDiag = 0L
    private val avisos = ConcurrentLinkedQueue<String>()
    private val hilo by lazy { Hilos.unico("nucleo") }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Se llama una vez al arrancar la app (hilo principal). Lo pesado se carga en un hilo de fondo. */
    fun iniciar(ctx: Context) {
        if (app != null) return
        val c = ctx.applicationContext
        app = c
        Gobernanza.iniciar(c)
        hilo.execute {
            Telemetria.medir("nucleo.arranque", Unit) {
                Recuerdos.cargar(c)
                Evolucion.cargar(c)
                Voluntad.abiertos(c)
                conectarBus()
                Recursos.muestrear(c)
                if (Recuerdos.reparado.isNotEmpty()) avisar("Un archivo de mi memoria estaba dañado y lo recuperé desde el respaldo ${Recuerdos.reparado}.")
                listo = true
                Bus.publicar("nucleo.listo", "${Recuerdos.grafo.hechos.size} datos, ${Recuerdos.diario.episodios.size} episodios")
            }
        }
    }

    private fun conectarBus() {
        Bus.suscribir("nucleo", "gobernanza.anomalia") { e ->
            avisar("Frené mi autonomía por seguridad: ${e.dato}. Dígame «autonomía supervisada» si quiere que siga.")
            Recuerdos.diario.anotar("Anomalía de ritmo: ${e.dato}", "seguridad", -1, 4, e.t); Recuerdos.marcar()
        }
        Bus.suscribir("nucleo", "error.") { e ->
            val clave = "err:" + e.tema
            val ahora = e.t
            if (Recuerdos.diario.operativa(clave, ahora) == null) {         // un mismo error no llena la memoria
                Recuerdos.diario.operativa(clave, "1", ahora)
                Recuerdos.diario.anotar("Error en ${e.tema.removePrefix("error.")}: ${e.dato}", "errores", -1, 3, ahora)
                Recuerdos.marcar()
            }
        }
        Bus.suscribir("nucleo", "evolucion.evaluada") { e -> avisar("Autoajuste: ${e.dato}.") }
        Bus.suscribir("nucleo", "memoria.danada") { avisar("Un archivo de mi memoria está dañado y no hay respaldo válido. Dígame «diagnóstico» para ver el detalle.") }
    }

    // ---------- Ciclo de vida ----------

    /** Cada minuto desde el reloj de la app. Todo ocurre en el hilo de fondo del núcleo. */
    fun tic(ctx: Context) {
        val c = app ?: return
        if (!listo) return
        hilo.execute { Telemetria.medir("tic", Unit) { ticInterno(c) } }
    }

    private fun ticInterno(c: Context) {
        val ahora = System.currentTimeMillis()
        Recursos.muestrear(c)
        val cada = Evolucion.valor("consolidar_horas") * 3_600_000L
        if (ahora - prefs(c).getLong("consolidado", 0L) > cada && Recursos.permiteFondo(c)) {
            val n = Recuerdos.diario.consolidar(ahora)
            val viejos = Recuerdos.grafo.obsoletos(ahora)
            Recuerdos.marcar()
            Recuerdos.volcar(c)
            Almacen.respaldar(c)
            prefs(c).edit().putLong("consolidado", ahora).apply()
            Bus.publicar("memoria.consolidada", "$n episodios fusionados, ${viejos.size} datos posiblemente viejos")
        }
        Evolucion.vigilar(c)
        if (Gobernanza.nivel() != Gobernanza.APAGADA) Voluntad.avanzar(c)?.let { avisar(it) }
        if (ahora - ultimoDiag > AUTODIAG_MS) {
            ultimoDiag = ahora
            val graves = Metacognicion.autodiagnostico(c, true).filter { it.gravedad >= 3 }
            if (graves.isNotEmpty()) avisar("Mi autodiagnóstico encontró un problema grave: ${graves.first().texto}.")
        }
        if (ahora - ultimoVolcado > 30_000L) { Recuerdos.volcar(c); ultimoVolcado = ahora }
    }

    /** Algo que decir por iniciativa propia (aviso de objetivos, frenos, reparaciones). Lo consume Assistant. */
    fun iniciativa(): String? = avisos.poll()

    private fun avisar(t: String) { if (avisos.size < 20) avisos.add(t) }

    /** Fuerza el guardado (al cerrar el servicio). Seguro desde cualquier hilo. */
    fun guardar(ctx: Context) {
        if (!listo) return
        try { Recuerdos.marcar(); Recuerdos.volcar(ctx); Evolucion.guardar(ctx) } catch (_: Exception) {}
    }

    // ---------- Ganchos del chat ----------

    /** Lo que el usuario cuenta de sí mismo entra al grafo. Devuelve una nota si cambia algo que ya sabía. */
    fun alEntrada(texto: String): String? {
        if (!listo) return null
        return Telemetria.medir("nucleo.entrada", null as String?) {
            val choques = Recuerdos.grafo.choques(texto)
            var cambios = 0
            for ((s, r, o) in Extractor.triples(texto)) {
                Recuerdos.grafo.agregar(s, r, o, Grafo.HECHO, 80, "usuario")
                cambios++
            }
            if (cambios > 0) Recuerdos.marcar()
            if (choques.isEmpty()) null else "Corregido en mi memoria: " + choques.joinToString("; ")
        }
    }

    /** Recuerdos y datos relevantes para esta consulta, dentro del presupuesto que el teléfono aguanta. Vacío si no hay nada. */
    fun contexto(ctx: Context, consulta: String): String {
        if (!listo) return ""
        return Telemetria.medir("nucleo.contexto", "") {
            val b = Recuerdos.bloque(consulta, Recursos.presupuestoCognitivo(ctx, Evolucion.valor("contexto_cognitivo")))
            if (b.isEmpty()) "" else "\n\n[Recuerdos relevantes]\n$b"
        }
    }

    fun cambioDeTema(texto: String, anteriorUsuario: String?): Boolean =
        Telemetria.medir("nucleo.tema", false) { Metacognicion.cambioDeTema(texto, anteriorUsuario) }

    /** Segundos hasta la primera palabra y tokens por segundo de la última respuesta. */
    fun medicion(esperaMs: Long, tps: Float) {
        Telemetria.anotar("primera_palabra_s", esperaMs / 1000.0)
        if (tps > 0f) Telemetria.anotar("tok_s", tps.toDouble())
    }

    /** Cierra el ciclo de una respuesta: evalúa confianza, aprende, anota episodio y decisión. Corre en el hilo de respuesta. */
    fun alSalida(ctx: Context, pregunta: String, respuesta: String, hayEvidencia: Boolean, factual: Boolean, confianzaProceso: String, fuentes: List<String>) {
        if (!listo || respuesta.isBlank()) return
        Telemetria.medir("nucleo.salida", Unit) {
            val ahora = System.currentTimeMillis()
            val j = Metacognicion.evaluar(respuesta, hayEvidencia, factual, confianzaProceso, emptyList())
            Telemetria.anotar("confianza", j.confianza.toDouble())
            Proceso.paso("Metacognición: confianza ${j.etiqueta} (${j.confianza}/100)" + (if (j.alertas.isNotEmpty()) "; " + j.alertas.joinToString("; ") else ""))
            val tema = Texto.palabras(pregunta).take(2).joinToString(" ")
            Recuerdos.diario.anotar("P: ${pregunta.take(90)} → R: ${respuesta.take(110)}", tema, if (j.confianza < 40) -1 else 0, if (hayEvidencia) 3 else 2, ahora)
            Recuerdos.diario.decidir(pregunta, Proceso.resumenUltimo(), "confianza ${j.etiqueta}", ahora)
            if (fuentes.isNotEmpty() && j.confianza >= 40) {
                val fiab = Fiabilidad.deFuentes(fuentes)
                val doms = fuentes.map { Fiabilidad.dominio(it) }.filter { it.isNotEmpty() }.toSet()
                val primera = respuesta.trim().split(Regex("(?<=[.!?])\\s+")).firstOrNull { it.length >= 25 }?.take(160)
                if (primera != null && tema.isNotEmpty()) {
                    val tipo = if (doms.size >= 2 && fiab >= 70) Grafo.HECHO else Grafo.HIPOTESIS     // una sola fuente no basta para un hecho
                    Recuerdos.grafo.agregar(tema, "afirma", primera, tipo, fiab, "web:" + (doms.firstOrNull() ?: "?"), ahora)
                }
            }
            Recuerdos.marcar()
            if (ahora - ultimoVolcado > 30_000L) { Recuerdos.volcar(ctx); ultimoVolcado = ahora }
        }
    }

    // ---------- Comandos de voz y texto ----------

    private fun si(f: String, rx: Regex) = rx.matches(f)

    private val rxEstado = Regex("""(?:estado cognitivo|estado del sistema|como estas por dentro|informe de estado|estado interno)""")
    private val rxDiag = Regex("""(?:autodiagnostico|diagnostico|diagnostica(?:te)?|haz un diagnostico|revisate)""")
    private val rxCap = Regex("""(?:tus capacidades|tus limitaciones|inventario de capacidades|capacidades y limitaciones|que sabes hacer y que no)""")
    private val rxNuevoObj = Regex("""^(?:nuevo objetivo|objetivo nuevo|mi objetivo es|crea (?:el |un )?objetivo)[: ]+(.+)$""")
    private val rxAgenda = Regex("""(?:mis objetivos|agenda|mi agenda|agenda de hoy|que tengo pendiente|prioridades)""")
    private val rxObjAccion = Regex("""^(pausa|pausar|reanuda|reanudar|elimina|borra) (?:el )?objetivo (\d+)$""")
    private val rxPaso = Regex("""^completa (?:el )?paso (\d+) (?:del )?objetivo (\d+)$""")
    private val rxAvanza = Regex("""(?:avanza(?: con)? (?:mis )?objetivos|sigue con mis objetivos)""")
    private val rxApagaAut = Regex("""(?:apaga|desactiva|detene|deten|frena) (?:la )?autonomia""")
    private val rxEnciendeAut = Regex("""(?:enciende|activa|reanuda) (?:la )?autonomia""")
    private val rxNivelAut = Regex("""^autonomia (?:nivel )?(0|1|2|3|apagada|solo permiso|supervisada|amplia)$""")
    private val rxEstadoAut = Regex("""(?:estado de (?:la )?autonomia|autonomia|seguridad)""")
    private val rxPendientes = Regex("""(?:aprobaciones pendientes|pendientes de aprobacion|que esta pendiente de aprobar)""")
    private val rxAprueba = Regex("""^(?:aprueba|aprobar|autoriza)(?: (?:la )?(?:accion )?(?:numero )?(\d+))?$""")
    private val rxRechaza = Regex("""^(?:rechaza|rechazar)(?: (?:la )?(?:accion )?(?:numero )?(\d+))?$""")
    private val rxAuditoria = Regex("""(?:auditoria|registro de auditoria|que has hecho por tu cuenta)""")
    private val rxRecModo = Regex("""^(?:modo de recursos|recursos) (automatico|rendimiento|equilibrado|ahorro)$""")
    private val rxRecursos = Regex("""(?:estado de (?:los )?recursos|recursos|metricas|telemetria)""")
    private val rxRespalda = Regex("""(?:respalda(?: la)? memoria|respaldo de (?:la )?memoria|haz un respaldo)""")
    private val rxRestaura = Regex("""(?:restaura(?: la)? memoria|restaurar respaldo)""")
    private val rxConsolida = Regex("""consolida(?: la)? memoria""")
    private val rxObsoleto = Regex("""(?:datos desactualizados|conocimiento obsoleto|que esta desactualizado)""")
    private val rxMejorar = Regex("""(?:que debes mejorar|mejoras propuestas|como puedes mejorar)""")
    private val rxAplicaMejora = Regex("""^aplica la mejora (\d+)$""")
    private val rxRevierte = Regex("""(?:revierte|deshaz) (?:el )?ultimo cambio""")
    private val rxHistorial = Regex("""(?:historial de cambios|versiones)""")
    private val rxEstable = Regex("""restaura(?: la)? version estable""")
    private val rxPruebas = Regex("""(?:pruebas del sistema|autoprueba|ejecuta las pruebas|prueba tus modulos)""")
    private val rxDocs = Regex("""(?:documenta(?: el sistema)?|genera la documentacion)""")
    private val rxExt = Regex("""(?:extensiones|plugins)""")
    private val rxExtOn = Regex("""^(habilita|activa|deshabilita|desactiva) (?:la )?extension (.+)$""")
    private val rxCoordina = Regex("""^(?:coordina|delega|reparte)[: ]+(.+)$""")
    private val rxCierres = Regex("""(?:por que te cerraste|por que se cerro (?:la app|jarvis)|motivo del cierre|cierres|por que te cierras)""")
    private val rxEspecialistas = Regex("""(?:especialistas|tus especialistas|quienes son tus especialistas)""")

    /** `orig` conserva mayúsculas; `f` es el mismo texto sin tildes ni mayúsculas (mismo largo). */
    fun comando(ctx: Context, orig: String, f: String): Reply? {
        if (app == null) return null
        return try {
            interpretar(ctx, orig, f)
        } catch (e: Exception) {
            Bus.publicar("error.nucleo.comando", e.message ?: e.javaClass.simpleName)
            Reply("Fallé al ejecutarlo: ${e.message}")
        }
    }

    private fun interpretar(ctx: Context, orig: String, f: String): Reply? {
        if (si(f, rxEstado)) return Reply(estado(ctx))
        if (si(f, rxDiag)) return Reply(Metacognicion.informe(ctx, true))
        if (si(f, rxCap)) return Reply(
            "Capacidades ahora mismo:\n" + Metacognicion.capacidades(ctx).joinToString("\n") { "- ${it.nombre}: ${it.estado} (${it.detalle})" } +
                "\nLimitaciones:\n" + Metacognicion.limitaciones.joinToString("\n") { "- $it" }
        )
        rxNuevoObj.find(f)?.let { m ->
            val g = m.groups[1] ?: return null
            return Reply(crearObjetivo(ctx, orig.substring(g.range.first, g.range.last + 1)))
        }
        if (si(f, rxAgenda)) return Reply(Voluntad.agenda(ctx))
        rxObjAccion.find(f)?.let { m ->
            val n = m.groupValues[2].toInt()
            val ok = when (m.groupValues[1]) {
                "pausa", "pausar" -> Voluntad.pausar(ctx, n)
                "reanuda", "reanudar" -> Voluntad.reanudar(ctx, n)
                else -> Voluntad.eliminar(ctx, n)
            }
            return Reply(if (ok) "Hecho con el objetivo $n." else "No encuentro el objetivo $n. Diga «mis objetivos» para ver la lista.")
        }
        rxPaso.find(f)?.let { m ->
            val t = Voluntad.completarPaso(ctx, m.groupValues[2].toInt(), m.groupValues[1].toInt())
            return Reply(if (t != null) "Anotado como hecho: $t." else "No encuentro ese paso u objetivo.")
        }
        if (si(f, rxAvanza)) return Reply(Voluntad.avanzar(ctx) ?: "No hay un paso listo ahora: o no queda nada pendiente, o el teléfono está ocupado, caliente o en ahorro.")
        if (si(f, rxApagaAut)) { Gobernanza.fijarNivel(Gobernanza.APAGADA); return Reply("Autonomía apagada: no haré nada por mi cuenta hasta que me lo diga.") }
        if (si(f, rxEnciendeAut)) { Gobernanza.fijarNivel(Gobernanza.SUPERVISADA); return Reply("Autonomía supervisada: hago sola lo seguro y le pido permiso para lo sensible.") }
        rxNivelAut.find(f)?.let { m ->
            val n = when (m.groupValues[1]) { "0", "apagada" -> 0; "1", "solo permiso" -> 1; "2", "supervisada" -> 2; else -> 3 }
            Gobernanza.fijarNivel(n)
            return Reply("Autonomía ${Gobernanza.nombreNivel(n)}.")
        }
        if (si(f, rxEstadoAut)) return Reply(Gobernanza.resumen())
        if (si(f, rxPendientes)) {
            val p = Gobernanza.pendientes()
            return Reply(if (p.isEmpty()) "No hay nada esperando su aprobación." else "Esperan su aprobación:\n" + p.joinToString("\n") { "#${it.id}: ${it.accion}" })
        }
        rxAprueba.find(f)?.let { m -> return Reply(Gobernanza.aprobar(m.groupValues[1].toIntOrNull())) }
        rxRechaza.find(f)?.let { m -> return Reply(Gobernanza.rechazar(m.groupValues[1].toIntOrNull())) }
        if (si(f, rxAuditoria)) {
            val u = Gobernanza.ultimasAuditorias(8)
            return Reply(if (u.isEmpty()) "El registro de auditoría está vacío." else "Últimas acciones auditadas:\n" + u.joinToString("\n"))
        }
        rxRecModo.find(f)?.let { m ->
            val v = m.groupValues[1]
            Recursos.forzar(ctx, if (v == "automatico") null else Recursos.Modo.values().first { it.etiqueta == v })
            return Reply("Recursos en modo " + (if (v == "automatico") "automático" else v) + ". " + Recursos.descripcion(ctx) + ".")
        }
        if (si(f, rxRecursos)) return Reply(Recursos.descripcion(ctx) + ". Rendimiento: " + Evolucion.rendimiento() + ".")
        if (si(f, rxRespalda)) {
            Recuerdos.marcar(); Recuerdos.volcar(ctx)
            val r = Almacen.respaldar(ctx)
            return Reply(if (r != null) "Respaldo hecho ($r). Guardo los 5 más recientes." else "No había nada que respaldar todavía.")
        }
        if (si(f, rxRestaura)) {
            val r = Almacen.restaurar(ctx)
            if (r != null) { Recuerdos.recargar(ctx); Voluntad.recargar(ctx); Evolucion.recargar(ctx) }
            return Reply(if (r != null) "Restauré mi memoria desde el respaldo $r." else "No encontré ningún respaldo válido.")
        }
        if (si(f, rxConsolida)) {
            val n = Recuerdos.diario.consolidar(System.currentTimeMillis())
            Recuerdos.marcar(); Recuerdos.volcar(ctx)
            return Reply("Memoria consolidada: $n episodio(s) fusionados o descartados; ${Recuerdos.diario.episodios.size} quedan.")
        }
        if (si(f, rxObsoleto)) {
            val o = Recuerdos.grafo.obsoletos(System.currentTimeMillis())
            return Reply(if (o.isEmpty()) "No veo datos desactualizados." else "Posiblemente desactualizados:\n" + o.take(8).joinToString("\n") { "- ${it.sujeto} ${it.relacion} ${it.objeto.take(80)}" })
        }
        if (si(f, rxMejorar)) {
            val p = Evolucion.proponer(ctx)
            return Reply(if (p.isEmpty()) "Con lo que he medido no veo nada que mejorar." else "Puedo mejorar:\n" + p.joinToString("\n") { "${it.id}. ${it.texto} — ${it.motivo}" } + "\nDiga «aplica la mejora N» para las que son ajustes.")
        }
        rxAplicaMejora.find(f)?.let { m -> return Reply(Evolucion.aplicar(ctx, m.groupValues[1].toInt())) }
        if (si(f, rxRevierte)) return Reply(Evolucion.revertirUltimo(ctx))
        if (si(f, rxHistorial)) return Reply(Evolucion.historial(ctx))
        if (si(f, rxEstable)) return Reply(Evolucion.restaurarEstable(ctx))
        if (si(f, rxPruebas)) return Reply(Pruebas.informe(ctx))
        if (si(f, rxDocs)) {
            val r = Documentacion.guardar(ctx)
            return Reply(if (r != null) "Documentación generada en $r." else "No pude escribir la documentación.")
        }
        if (si(f, rxExt)) return Reply(Plugins.resumen(ctx))
        rxExtOn.find(f)?.let { m ->
            val on = m.groupValues[1] in setOf("habilita", "activa")
            val nombre = m.groupValues[2].trim()
            val p = Plugins.todos().firstOrNull { Parsers.fold(it.nombre) == nombre || it.id == nombre }
            return Reply(if (p != null && Plugins.habilitar(ctx, p.id, on)) "Extensión ${p.nombre} ${if (on) "activada" else "desactivada"}." else "No conozco esa extensión.")
        }
        if (si(f, rxCierres)) return Reply(Cierres.resumen(ctx))
        if (si(f, rxEspecialistas)) return Reply("Mis especialistas:\n" + Agentes.todos().sortedByDescending { it.funcion.prioridad }.joinToString("\n") { "- ${it.funcion.etiqueta}: ${it.respaldo}" })
        rxCoordina.find(f)?.let { m ->
            val g = m.groups[1] ?: return null
            return Reply(Coordinador.informe(Coordinador.despachar(ctx, orig.substring(g.range.first, g.range.last + 1))))
        }
        return Plugins.despachar(ctx, orig)?.let { Reply(it) }
    }

    private fun crearObjetivo(ctx: Context, crudo: String): String {
        val fp = Parsers.fold(crudo)
        val prio = when {
            Regex("""\bprioridad (?:alta|maxima)\b""").containsMatchIn(fp) -> 5
            Regex("""\bprioridad baja\b""").containsMatchIn(fp) -> 1
            else -> 3
        }
        val dias = Regex("""\b(?:para|en) (\d{1,3}) dias?\b""").find(fp)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val proyecto = Regex("""\bproyecto ([a-zñ0-9]+)\b""").find(fp)?.let { crudo.substring(it.groups[1]!!.range.first, it.groups[1]!!.range.last + 1) } ?: ""
        val titulo = crudo.replace(Regex("""(?i)[,;]?\s*\bprioridad (?:alta|maxima|baja|media)\b"""), "")
            .replace(Regex("""(?i)[,;]?\s*\b(?:para|en) \d{1,3} d[ií]as?\b"""), "")
            .replace(Regex("""(?i)[,;]?\s*\bproyecto [\p{L}0-9]+\b"""), "").trim().trim(',', ';', '.')
        val o = Voluntad.crear(ctx, titulo.ifEmpty { crudo.trim() }, prio, proyecto, dias)
        return "Objetivo creado: «${o.titulo}» (prioridad $prio" + (if (dias > 0) ", vence en $dias días" else "") + (if (proyecto.isNotEmpty()) ", proyecto $proyecto" else "") +
            "). Lo dividí en ${o.subs.size} pasos: " + o.subs.joinToString("; ") { it.titulo } + "."
    }

    fun estado(ctx: Context): String {
        val sb = StringBuilder("Estado interno:\n")
        sb.append("- Recursos: ").append(Recursos.descripcion(ctx)).append('\n')
        sb.append("- ").append(Gobernanza.resumen()).append('\n')
        sb.append("- Memoria: ${Recuerdos.grafo.hechos.count { it.vigente }} datos vigentes, ${Recuerdos.diario.episodios.size} episodios, ${Recuerdos.diario.decisiones.size} decisiones; ${Almacen.respaldos(ctx).size} respaldo(s).\n")
        sb.append("- Objetivos activos: ${Voluntad.activos(ctx)}; tareas abiertas: ${Tareas.abiertas(ctx).size}.\n")
        if (Telemetria.muestras("primera_palabra_s") > 0) sb.append("- Primera palabra: %.1f s de media reciente; confianza media %.0f/100.\n".format(Telemetria.ema("primera_palabra_s"), Telemetria.ema("confianza")))
        val h = Metacognicion.autodiagnostico(ctx, false)
        sb.append(if (h.isEmpty()) "- Salud: sin hallazgos." else "- Salud: ${h.size} hallazgo(s); el más importante: ${h.first().modulo}: ${h.first().texto}.")
        return sb.toString()
    }
}

/**
 * Pruebas de integración propias. `puras()` no necesita Android: la misma batería corre como prueba JUnit en la JVM y
 * en el teléfono con «pruebas del sistema». Cada prueba comprueba un invariante real y reporta su motivo si falla.
 */
object Pruebas {
    class Resultado(val nombre: String, val ok: Boolean, val detalle: String)

    private fun prueba(nombre: String, bloque: () -> String?): Resultado = try {
        val fallo = bloque()
        Resultado(nombre, fallo == null, fallo ?: "ok")
    } catch (e: Throwable) {
        Resultado(nombre, false, "excepción: ${e.javaClass.simpleName}: ${e.message}")
    }

    private fun exige(cond: Boolean, msg: String): String? = if (cond) null else msg

    /** Igual que Commands.interpretar: sin signos de apertura/cierre y sin tildes. */
    private fun ent(s: String): String = Parsers.fold(s.trim().trim('¿', '¡', ' ', '.', '!', '?', ','))

    fun puras(): List<Resultado> {
        val r = ArrayList<Resultado>()
        r.add(prueba("grafo: un dato nuevo reemplaza al viejo en relaciones de un solo valor") {
            val g = Grafo()
            g.agregar("usuario", "vive en", "Posadas", fiabilidad = 80, ahora = 1000L)
            val res = g.agregar("usuario", "vive en", "Corrientes", fiabilidad = 80, ahora = 2000L)
            exige(res.reemplazado != null && g.hechos.count { it.vigente && it.relacion == "vive en" } == 1 && g.hechos.first { it.vigente }.objeto == "Corrientes", "no reemplazó")
        })
        r.add(prueba("grafo: un dato menos fiable no pisa a uno más fiable") {
            val g = Grafo()
            g.agregar("usuario", "vive en", "Posadas", fiabilidad = 90, ahora = 1000L)
            val res = g.agregar("usuario", "vive en", "Lima", fiabilidad = 40, ahora = 2000L)
            exige(res.rechazado && g.hechos.first { it.vigente }.objeto == "Posadas", "el dato débil ganó")
        })
        r.add(prueba("grafo: repetir un dato lo refuerza sin duplicarlo") {
            val g = Grafo()
            g.agregar("usuario", "le gusta", "el mate", fiabilidad = 60, ahora = 1L)
            g.agregar("usuario", "le gusta", "el mate", fiabilidad = 60, ahora = 2L)
            exige(g.hechos.size == 1 && g.hechos[0].refuerzos == 1 && g.hechos[0].fiabilidad > 60, "no reforzó")
        })
        r.add(prueba("grafo: detecta choques y obsolescencia, y sobrevive a JSON") {
            val g = Grafo()
            g.agregar("usuario", "vive en", "Posadas", fiabilidad = 80, ahora = 1L)
            val choque = g.choques("ahora vivo en Lima")
            g.agregar("dolar", "afirma", "vale 1000", Grafo.HECHO, 70, "web:ejemplo.com", 1L)
            val viejos = g.obsoletos(1L + 3 * Grafo.DIA)
            val g2 = Grafo()
            g2.desdeJson(g.aJson())
            exige(choque.size == 1 && viejos.size == 1 && g2.hechos.size == g.hechos.size, "choques=${choque.size} obsoletos=${viejos.size} json=${g2.hechos.size}")
        })
        r.add(prueba("extractor: datos personales con mayúsculas conservadas") {
            val t = Extractor.triples("Vivo en Posadas y mi perro se llama Rex")
            exige(t.any { it.second == "vive en" && it.third == "Posadas" } && t.any { it.first == "su perro" && it.third == "Rex" }, "triples=$t")
        })
        r.add(prueba("fiabilidad: gobierno > desconocido > foro; más fuentes independientes suben") {
            val a = Fiabilidad.puntaje(Fiabilidad.dominio("https://www.nih.gov/x"))
            val b = Fiabilidad.puntaje(Fiabilidad.dominio("https://algo.com/x"))
            val c = Fiabilidad.puntaje(Fiabilidad.dominio("https://www.reddit.com/r/x"))
            val una = Fiabilidad.deFuentes(listOf("https://algo.com/a"))
            val tres = Fiabilidad.deFuentes(listOf("https://algo.com/a", "https://otro.org/b", "https://tercero.net/c"))
            exige(a > b && b > c && tres > una && una <= 70, "a=$a b=$b c=$c una=$una tres=$tres")
        })
        r.add(prueba("diario: recuerda lo relacionado y consolida lo viejo") {
            val d = Diario()
            val dia = Diario.DIA
            for (i in 1..4) d.anotar("pregunta $i sobre la fotosintesis de las plantas", "fotosintesis", 0, 2, 0L)
            d.anotar("receta de milanesa con papas", "cocina", 0, 3, 5 * dia)
            val rec = d.recordar("explicame la fotosintesis", 3, 5 * dia)
            val quitados = d.consolidar(5 * dia)
            exige(rec.isNotEmpty() && quitados >= 3 && d.episodios.any { it.comprimido }, "rec=${rec.size} quitados=$quitados")
        })
        r.add(prueba("diario: la operativa caduca") {
            val d = Diario()
            d.operativa("k", "v", 0L)
            exige(d.operativa("k", 1000L) == "v" && d.operativa("k", Diario.VIDA_OPERATIVA + 1) == null, "no caducó")
        })
        r.add(prueba("ajustador: aplica, evalúa y revierte solo si empeora") {
            val a = Ajustador()
            a.definir("x", "prueba", 0, 100, 50)
            a.aplicar("x", 30, "prueba", 4.0, 5, 1L)
            val msgMal = a.evaluar(9.0, 20)
            val tras = a.valor("x")
            a.aplicar("x", 20, "prueba", 4.0, 20, 2L)
            val msgBien = a.evaluar(3.0, 40)
            exige(msgMal != null && tras == 50 && msgBien != null && a.valor("x") == 20 && a.versiones.last().estado == "estable", "tras=$tras bien=${a.valor("x")}")
        })
        r.add(prueba("ajustador: respeta límites y JSON conserva versiones") {
            val a = Ajustador()
            a.definir("x", "prueba", 10, 20, 15)
            a.aplicar("x", 999, "fuera de rango", 1.0, 0, 1L)
            val b = Ajustador()
            b.definir("x", "prueba", 10, 20, 15)
            b.desdeJson(a.aJson())
            exige(a.valor("x") == 20 && b.valor("x") == 20 && b.versiones.size == 1, "x=${a.valor("x")} b=${b.valor("x")}")
        })
        for (p in Evolucion.banco.params.values) {
            r.add(prueba("parámetro ${p.nombre}: cambiar y revertir restaura el valor") {
                val a = Ajustador()
                a.definir(p.nombre, p.descripcion, p.min, p.max, p.defecto)
                a.aplicar(p.nombre, p.max, "prueba", 0.0, 0, 1L)
                a.revertirUltimo()
                exige(a.valor(p.nombre) == p.defecto, "quedó en ${a.valor(p.nombre)}")
            })
        }
        r.add(prueba("bus: un suscriptor que falla no afecta a los demás") {
            var llegados = 0
            Bus.suscribir("prueba.malo", "prueba.t1") { throw IllegalStateException("a propósito") }
            Bus.suscribir("prueba.bueno", "prueba.t1") { llegados++ }
            Bus.publicar("prueba.t1", "x")
            exige(llegados == 1, "llegados=$llegados")
        })
        r.add(prueba("metacognición: detecta bucles y no confunde separadores") {
            val bucle = "Primero hay que pensar. " + "y entonces repetimos esta frase larga otra vez. ".repeat(14)
            val tabla = "| a | b |\n" + "|----------------------------------------|\n".repeat(20)
            val limpio = Metacognicion.recortarBucle(bucle)
            exige(Metacognicion.hayBucle(bucle) && !Metacognicion.hayBucle(tabla) && limpio.length < bucle.length / 2, "bucle=${Metacognicion.hayBucle(bucle)} tabla=${Metacognicion.hayBucle(tabla)} limpio=${limpio.length}")
        })
        r.add(prueba("metacognición: la confianza sube con fuentes y baja con dudas") {
            val a = Metacognicion.evaluar("El resultado fue 3 a 1 según las crónicas.", true, true, "alta (respaldada por fuentes)", emptyList())
            val b = Metacognicion.evaluar("Creo que tal vez fue 3 a 1, no estoy seguro.", false, true, "baja (cifras de memoria, sin verificar)", emptyList())
            exige(a.confianza > b.confianza + 30, "a=${a.confianza} b=${b.confianza}")
        })
        r.add(prueba("recursos: modo según batería, calor y memoria") {
            val ahorro = Recursos.calcularModo(10, false, 0, false, 2000, false)
            val rend = Recursos.calcularModo(80, true, 0, false, 2000, false)
            val caliente = Recursos.calcularModo(80, true, 2, false, 2000, false)
            val medio = Recursos.calcularModo(45, false, 0, false, 400, false)
            exige(ahorro == Recursos.Modo.AHORRO && rend == Recursos.Modo.RENDIMIENTO && caliente == Recursos.Modo.AHORRO && medio == Recursos.Modo.EQUILIBRADO, "$ahorro $rend $caliente $medio")
        })
        r.add(prueba("gobernanza: la matriz de autonomía") {
            val ap = Gobernanza.veredictoPara(Gobernanza.APAGADA, Gobernanza.Permiso.LEER_MEMORIA)
            val pr = Gobernanza.veredictoPara(Gobernanza.SOLO_PREGUNTA, Gobernanza.Permiso.LEER_MEMORIA)
            val su = Gobernanza.veredictoPara(Gobernanza.SUPERVISADA, Gobernanza.Permiso.BUSCAR_WEB)
            val se = Gobernanza.veredictoPara(Gobernanza.SUPERVISADA, Gobernanza.Permiso.CREAR_ARCHIVOS)
            val am = Gobernanza.veredictoPara(Gobernanza.AMPLIA, Gobernanza.Permiso.CREAR_ARCHIVOS)
            val de = Gobernanza.veredictoPara(Gobernanza.AMPLIA, Gobernanza.Permiso.DESCARGAR)
            exige(ap == Gobernanza.Veredicto.DENEGAR && pr == Gobernanza.Veredicto.PEDIR && su == Gobernanza.Veredicto.PERMITIR &&
                se == Gobernanza.Veredicto.PEDIR && am == Gobernanza.Veredicto.PERMITIR && de == Gobernanza.Veredicto.PEDIR, "$ap $pr $su $se $am $de")
        })
        r.add(prueba("voluntad: pasos con dependencias y prioridad por urgencia") {
            val pasos = Voluntad.descomponer("Haz un informe sobre energía solar")
            val o = Objetivo(1, "x", 3, "", pasos.toMutableList(), creado = 0L)
            val primero = Voluntad.pasoListo(o)
            o.subs[0].estado = Voluntad.S_HECHA
            val segundo = Voluntad.pasoListo(o)
            val dia = 86_400_000L
            val urgente = Voluntad.puntaje(3, 0L, 2 * dia, 0L)
            val calmado = Voluntad.puntaje(3, 0L, 40 * dia, 0L)
            exige(pasos.size == 3 && primero == 0 && segundo == 1 && urgente > calmado, "pasos=${pasos.size} $primero $segundo $urgente $calmado")
        })
        r.add(prueba("coordinador: reparte por afinidad y arbitra por rango") {
            val calculo = Coordinador.elegir("calcula 15 por ciento de 80")
            val investiga = Coordinador.elegir("investiga la fotosintesis")
            val nada = Coordinador.elegir("hola que tal")
            exige(calculo.firstOrNull() == Agentes.Funcion.ANALISTA && investiga.firstOrNull() == Agentes.Funcion.INVESTIGADOR && nada.isEmpty(), "$calculo $investiga $nada")
        })
        r.add(prueba("cierres: el motivo de Android se traduce a lenguaje claro") {
            val m = Cierres.nombre(3); val c = Cierres.nombre(4); val x = Cierres.nombre(99)
            exige(m.contains("MEMORIA") && c.contains("excepción") && x.contains("99"), "m=$m c=$c x=$x")
        })
        r.add(prueba("enrutador: una pregunta de contenido no es charla; el saludo sí") {
            val abs = Orquestador.esCharla("¿Cómo funcionan los frenos ABS?")
            val cpu = Orquestador.esCharla("¿Qué procesadores usan los celulares Android?")
            val hola = Orquestador.esCharla("hola Jarvis, ¿cómo andas hoy?")
            val dia = Orquestador.esCharla("qué tal tu día")
            exige(!abs && !cpu && hola && dia, "abs=$abs cpu=$cpu hola=$hola dia=$dia")
        })
        r.add(prueba("calculadora: 347 × 829 con el símbolo × y por escrito") {
            val a = Calculo.resolver(ent("¿Cuánto es 347 × 829?"))
            val b = Calculo.resolver(ent("calcula 347 x 829"))
            val c = Calculo.resolver(ent("cuanto es 347x829"))
            val d = Calculo.resolver(ent("mi pantalla es 1920x1080"))
            exige(a == "El resultado es 287663." && b == a && c == a && d == null, "a=$a b=$b c=$c d=$d")
        })
        r.add(prueba("calculadora: descuento y recargo con $ y puntos de miles") {
            val a = Calculo.resolver(ent("¿Cuánto es un descuento del 18% sobre $85.000?"))
            val b = Calculo.resolver(ent("si un producto cuesta $85.000 y tiene 18% de descuento"))
            val c = Calculo.resolver(ent("calcula el iva del 21% sobre 1.000"))
            exige(a == "El descuento es $15.300 y el precio final queda en $69.700." && b == a && c == "El iva es $210 y el total queda en $1.210.", "a=$a b=$b c=$c")
        })
        r.add(prueba("verificador: corrige un resultado con punto de miles y respeta un enunciado con miles") {
            val mal = Verificar.corregirTexto("El resultado es 347 × 829 = 288.563 en total.")
            val bien = Verificar.corregirTexto("Son 347 × 829 = 287.663.")
            val ambiguo = Verificar.corregirTexto("1.200 + 300 = 1500")
            exige(mal.contains("287.663") && !mal.contains("288.563") && bien == "Son 347 × 829 = 287.663." && ambiguo == "1.200 + 300 = 1500", "mal=$mal bien=$bien amb=$ambiguo")
        })
        r.add(prueba("telemetría: mide, cuenta errores y no propaga excepciones") {
            val v = Telemetria.medir("prueba.modulo", -1) { throw IllegalStateException("x") }
            val f = Telemetria.filas().firstOrNull { it.nombre == "prueba.modulo" }
            exige(v == -1 && f != null && f.errores >= 1, "v=$v f=${f?.errores}")
        })
        return r
    }

    /** Pruebas que necesitan el teléfono (archivos, extensiones). */
    fun dispositivo(ctx: Context): List<Resultado> {
        val r = ArrayList<Resultado>()
        r.add(prueba("almacén: escritura atómica, lectura y validación") {
            val ok = Almacen.escribir(ctx, "prueba.json", "{\"a\":1}")
            val leido = Almacen.leer(ctx, "prueba.json")
            val malo = Almacen.valido("no es json")
            java.io.File(Almacen.dir(ctx), "prueba.json").delete()
            exige(ok && leido == "{\"a\":1}" && Almacen.valido(leido) && !malo, "ok=$ok leido=$leido")
        })
        r.add(prueba("cambio de tema: sin palabras en común se corta; un seguimiento no") {
            val otro = Metacognicion.cambioDeTema("explícame cómo funciona la fotosíntesis en las plantas verdes", "cuál es la capital de Francia y su población")
            val sigue = Metacognicion.cambioDeTema("¿y su población actual?", "cuál es la capital de Francia y su población")
            exige(otro && !sigue, "otro=$otro sigue=$sigue")
        })
        r.add(prueba("extensiones: una extensión que falla 3 veces se suspende") {
            val p = object : Plugin {
                override val id = "prueba_falla"
                override val nombre = "Prueba"
                override val version = "0"
                override val descripcion = "solo para pruebas"
                override val permisos = emptySet<Gobernanza.Permiso>()
                override fun responder(ctx: Context, texto: String): String? = throw IllegalStateException("a propósito")
            }
            Plugins.registrar(p)
            Plugins.habilitar(ctx, p.id, true)
            repeat(3) { Plugins.despachar(ctx, "hola") }
            val fallos = Plugins.fallos(p)
            Plugins.habilitar(ctx, p.id, false)
            Plugins.quitar(p.id)
            exige(fallos >= 3, "fallos=$fallos")
        })
        r.add(prueba("memoria cognitiva: bloque relevante y vacío cuando no hay relación") {
            val g = Grafo()
            g.agregar("usuario", "vive en", "Posadas", fiabilidad = 80, ahora = 1L)
            val rel = g.buscar("dónde vive el usuario", 3)
            val nada = g.buscar("quantum chromodynamics", 3)
            exige(rel.isNotEmpty() && nada.isEmpty(), "rel=${rel.size} nada=${nada.size}")
        })
        return r
    }

    fun informe(ctx: Context): String {
        val todas = puras() + dispositivo(ctx)
        val malas = todas.filter { !it.ok }
        val sb = StringBuilder("Pruebas del sistema: ${todas.size - malas.size} de ${todas.size} correctas.")
        for (m in malas) sb.append("\n✗ ").append(m.nombre).append(": ").append(m.detalle)
        Bus.publicar("pruebas.ejecutadas", "${todas.size - malas.size}/${todas.size}")
        return sb.toString()
    }
}
