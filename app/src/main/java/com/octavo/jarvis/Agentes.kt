package com.octavo.jarvis

import android.content.Context

/**
 * Sistema multiagente. Cada especialista está respaldado por código que ya existe y funciona (no hay «agentes» de
 * adorno): investigar delega en el agente de tareas, analizar usa la calculadora y el solucionador, auditar usa
 * el verificador de cuentas y el registro de auditoría, etc. El coordinador reparte, evita duplicados y arbitra.
 */
object Agentes {
    enum class Funcion(val etiqueta: String, val prioridad: Int) {
        SEGURIDAD("especialista en seguridad", 10),
        SUPERVISOR("supervisor", 9),
        AUDITOR("auditor", 8),
        ADMIN_MEMORIA("administrador de memoria", 7),
        ANALISTA("analista", 6),
        PLANIFICADOR("planificador", 5),
        INVESTIGADOR("investigador", 4),
        PROGRAMADOR("programador", 3),
        OPTIMIZADOR("optimizador", 2),
        COMUNICADOR("comunicador", 1)
    }

    class Resultado(val funcion: Funcion, val texto: String, val confianza: Int, val delegado: Boolean = false)

    abstract class Especialista(val funcion: Funcion, val respaldo: String) {
        /** 0..100: cuánto le corresponde este pedido. */
        abstract fun afinidad(f: String): Int
        abstract fun ejecutar(ctx: Context, pedido: String): Resultado
    }

    private fun rx(s: String) = Regex(s)

    private val especialistas: List<Especialista> = listOf(
        object : Especialista(Funcion.INVESTIGADOR, "agente de tareas (búsqueda web, contraste de fuentes)") {
            private val r = rx("""\b(investiga|averigua|busca|fuentes|compara|informate|que se sabe)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 80 else 0
            override fun ejecutar(ctx: Context, pedido: String): Resultado {
                val t = Tareas.agregar(ctx, "Investiga: " + pedido.replace(Regex("""(?i)^\s*(?:investiga|averigua|busca)\s+(?:sobre\s+)?"""), ""))
                Agente.ejecutar(ctx, t.id)
                return Resultado(funcion, "Puse la investigación en marcha como tarea; el agente la ejecuta en segundo plano y verá el resultado en Tareas.", 70, delegado = true)
            }
        },
        object : Especialista(Funcion.PROGRAMADOR, "agente de tareas (crear documentos y proyectos); no ejecuta ni compila código") {
            private val r = rx("""\b(programa|codigo|script|app|aplicacion|desarrolla|funcion)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 70 else 0
            override fun ejecutar(ctx: Context, pedido: String): Resultado {
                val o = Voluntad.crear(ctx, pedido.take(120), 3, "desarrollo")
                return Resultado(funcion, "No ejecuto ni compilo código aquí; creé el objetivo «${o.titulo}» con ${o.subs.size} pasos para llevarlo con orden.", 60)
            }
        },
        object : Especialista(Funcion.ANALISTA, "Calculo y Solver (cálculo exacto en código)") {
            private val r = rx("""\b(calcula|cuanto es|resuelve|ecuacion|porcentaje|promedio|analiza)\b|\d\s*[+\-*/x×÷^]\s*\d""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 85 else 0
            override fun ejecutar(ctx: Context, pedido: String): Resultado {
                val f = Parsers.fold(pedido)
                val r = Calculo.resolver(f) ?: Solver.resolver(f)
                return if (r != null) Resultado(funcion, r, 95) else Resultado(funcion, "No pude resolverlo con la calculadora; haría falta plantearlo con más datos.", 20)
            }
        },
        object : Especialista(Funcion.PLANIFICADOR, "Voluntad (objetivos, pasos y agenda)") {
            private val r = rx("""\b(planifica|plan|objetivo|proyecto|agenda|organiza|prioridades)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 75 else 0
            override fun ejecutar(ctx: Context, pedido: String): Resultado {
                val f = Parsers.fold(pedido)
                if (Regex("""\b(agenda|prioridades)\b""").containsMatchIn(f)) return Resultado(funcion, Voluntad.agenda(ctx), 90)
                val o = Voluntad.crear(ctx, pedido.take(120))
                return Resultado(funcion, "Creé el objetivo «${o.titulo}» con estos pasos: " + o.subs.joinToString("; ") { it.titulo }, 80)
            }
        },
        object : Especialista(Funcion.SUPERVISOR, "Metacognicion (confianza, autodiagnóstico)") {
            private val r = rx("""\b(supervisa|diagnostico|estas bien|salud del sistema|confianza)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 85 else 0
            override fun ejecutar(ctx: Context, pedido: String) = Resultado(funcion, Metacognicion.informe(ctx, false), 85)
        },
        object : Especialista(Funcion.AUDITOR, "Gobernanza (registro de auditoría) y Verificar (cuentas)") {
            private val r = rx("""\b(audita|auditoria|verifica|revisa las cuentas|registro de acciones)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 85 else 0
            override fun ejecutar(ctx: Context, pedido: String): Resultado {
                val errores = Verificar.errores(pedido)
                val txt = if (errores.isNotEmpty()) "Encontré cuentas mal hechas: " + errores.joinToString("; ")
                else "Últimas acciones registradas:\n" + Gobernanza.ultimasAuditorias(8).joinToString("\n").ifEmpty { "(sin registros todavía)" }
                return Resultado(funcion, txt, 85)
            }
        },
        object : Especialista(Funcion.ADMIN_MEMORIA, "Recuerdos y Saber (grafo, episodios, respaldos)") {
            private val r = rx("""\b(memoria|recuerda|respalda|consolida|olvida lo viejo)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 70 else 0
            override fun ejecutar(ctx: Context, pedido: String): Resultado {
                val quitados = Recuerdos.diario.consolidar(System.currentTimeMillis())
                Recuerdos.marcar()
                Recuerdos.volcar(ctx)
                val r = Almacen.respaldar(ctx)
                return Resultado(funcion, "Consolidé la memoria ($quitados episodio(s) fusionados o descartados)" + (if (r != null) " y la respaldé ($r)." else "."), 90)
            }
        },
        object : Especialista(Funcion.SEGURIDAD, "Gobernanza (permisos, autonomía, anomalías)") {
            private val r = rx("""\b(seguridad|permisos|autonomia|anomalia|aprobaciones)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 85 else 0
            override fun ejecutar(ctx: Context, pedido: String) = Resultado(funcion, Gobernanza.resumen(), 90)
        },
        object : Especialista(Funcion.OPTIMIZADOR, "Recursos y Evolución (modo de energía, parámetros)") {
            private val r = rx("""\b(optimiza|rendimiento|batería|bateria|temperatura|saturado|lento)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 75 else 0
            override fun ejecutar(ctx: Context, pedido: String) =
                Resultado(funcion, Recursos.descripcion(ctx) + ". " + Evolucion.resumenPropuestas(ctx), 85)
        },
        object : Especialista(Funcion.COMUNICADOR, "Charla y Compresor (redacción limpia y breve)") {
            private val r = rx("""\b(redacta|resume|reformula|di de otra forma|mas corto)\b""")
            override fun afinidad(f: String) = if (r.containsMatchIn(f)) 40 else 0
            override fun ejecutar(ctx: Context, pedido: String) = Resultado(funcion, Compresor.burbuja(Charla.limpiar(pedido)), 60)
        }
    )

    fun todos(): List<Especialista> = especialistas
    fun deFuncion(f: Funcion): Especialista = especialistas.first { it.funcion == f }
}

/** Reparte pedidos entre especialistas, evita duplicados recientes y arbitra cuando dos reclaman el mismo pedido. */
object Coordinador {
    class Despacho(val texto: String, val elegidos: List<Agentes.Funcion>, val resultados: List<Agentes.Resultado>, val duplicado: Boolean, val nota: String)

    private val recientes = LinkedHashMap<String, Long>()        // huella del pedido -> cuándo
    private const val VENTANA_DUP = 10 * 60_000L

    /** Puntúa a todos los especialistas (puro: se prueba sin Android). */
    fun puntuar(f: String): List<Pair<Agentes.Funcion, Int>> =
        Agentes.todos().map { it.funcion to it.afinidad(f) }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Agentes.Funcion, Int>> { it.second }.thenByDescending { it.first.prioridad })

    /** Si el primero y el segundo están a menos de 10 puntos, trabajan los dos; si no, solo el primero. */
    fun elegir(f: String): List<Agentes.Funcion> {
        val p = puntuar(f)
        if (p.isEmpty()) return emptyList()
        val tope = p.first().second
        return p.filter { tope - it.second < 10 }.take(2).map { it.first }
    }

    @Synchronized private fun esDuplicado(huella: String, ahora: Long): Boolean {
        recientes.entries.removeAll { ahora - it.value > VENTANA_DUP }
        if (recientes.containsKey(huella)) return true
        recientes[huella] = ahora
        while (recientes.size > 30) recientes.remove(recientes.keys.first())
        return false
    }

    fun despachar(ctx: Context, pedido: String): Despacho {
        val f = Parsers.fold(pedido.trim())
        val huella = f.replace(Regex("\\s+"), " ")
        val ahora = System.currentTimeMillis()
        if (esDuplicado(huella, ahora)) return Despacho(pedido, emptyList(), emptyList(), true, "Ese pedido ya lo repartí hace poco; no lo repito.")
        val funciones = elegir(f)
        if (funciones.isEmpty()) return Despacho(pedido, emptyList(), emptyList(), false, "Ningún especialista reclama este pedido; lo contesta el modelo.")
        val res = ArrayList<Agentes.Resultado>()
        for (fn in funciones) {
            val e = Agentes.deFuncion(fn)
            val r = Telemetria.medir("agente.${fn.name.lowercase()}", null as Agentes.Resultado?) { e.ejecutar(ctx, pedido) }
            if (r != null) res.add(r)
            Bus.publicar("agente.${fn.name.lowercase()}", pedido.take(60))
        }
        var nota = ""
        if (res.size > 1) {
            res.sortByDescending { it.confianza * 100 + it.funcion.prioridad }      // conflicto: gana la más segura (y, a igualdad, la de más rango)
            nota = "Hubo ${res.size} especialistas; priorizo a ${res.first().funcion.etiqueta} por su confianza."
        }
        Recuerdos.diario.decidir("pedido a especialistas", funciones.joinToString { it.etiqueta }, nota.ifEmpty { "un solo especialista afín" }, ahora)
        Recuerdos.marcar()
        return Despacho(pedido, funciones, res, false, nota)
    }

    fun informe(d: Despacho): String {
        if (d.duplicado || d.resultados.isEmpty()) return d.nota
        val sb = StringBuilder()
        for (r in d.resultados) sb.append(r.funcion.etiqueta.replaceFirstChar { it.uppercase() }).append(": ").append(r.texto).append('\n')
        if (d.nota.isNotEmpty()) sb.append(d.nota)
        return sb.toString().trim()
    }
}
