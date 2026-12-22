package com.octavo.jarvis

import android.content.Context
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Una extensión: añade respuestas o herramientas sin tocar el núcleo. Declara los permisos que necesita. */
interface Plugin {
    val id: String
    val nombre: String
    val version: String
    val descripcion: String
    val permisos: Set<Gobernanza.Permiso>
    val hosts: Set<String> get() = emptySet()
    /** Devuelve la respuesta, o null si el mensaje no le corresponde. Debe terminar en menos de 2 s. */
    fun responder(ctx: Context, texto: String): String?
}

/**
 * Registro de extensiones. Una extensión nunca está activa hasta que el usuario la habilita; solo corre si todos
 * sus permisos están concedidos; se ejecuta en un hilo aparte con límite de tiempo y se desactiva sola tras 3 fallos seguidos.
 * El aislamiento es por hilo y tiempo, no por proceso.
 */
object Plugins {
    private const val PREFS = "extensiones"
    private val registro = ArrayList<Plugin>()
    private val fallosSeguidos = HashMap<String, Int>()
    private val hilo: ExecutorService by lazy { Hilos.unico("extensiones") }

    @Synchronized fun registrar(p: Plugin) {
        if (registro.none { it.id == p.id }) registro.add(p)
        Bus.publicar("plugin.registrado", p.id)
    }

    @Synchronized fun quitar(id: String) { registro.removeAll { it.id == id }; fallosSeguidos.remove(id) }
    @Synchronized fun todos(): List<Plugin> = registro.toList()

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun habilitado(ctx: Context, p: Plugin): Boolean = prefs(ctx).getBoolean("on_" + p.id, false)

    fun habilitar(ctx: Context, id: String, on: Boolean): Boolean {
        val p = todos().firstOrNull { it.id == id } ?: return false
        prefs(ctx).edit().putBoolean("on_$id", on).apply()
        if (on) synchronized(this) { fallosSeguidos[id] = 0 }
        Gobernanza.auditar("usuario", Gobernanza.Permiso.USAR_EXTENSIONES, (if (on) "habilitó " else "deshabilitó ") + p.nombre, "ok")
        return true
    }

    @Synchronized fun fallos(p: Plugin): Int = fallosSeguidos[p.id] ?: 0

    fun hostAutorizado(p: Plugin, host: String): Boolean = p.hosts.any { host == it || host.endsWith(".$it") }

    /** Pregunta a las extensiones activas; la primera que responda gana. */
    fun despachar(ctx: Context, texto: String): String? {
        for (p in todos()) {
            if (!habilitado(ctx, p) || fallos(p) >= 3) continue
            if (p.permisos.any { !Gobernanza.permisoActivo(it) }) continue
            val futuro = hilo.submit<String?> { p.responder(ctx.applicationContext, texto) }
            val t0 = System.nanoTime()
            try {
                val r = futuro.get(2, TimeUnit.SECONDS)
                Telemetria.registrar("plugin.${p.id}", (System.nanoTime() - t0) / 1_000_000, true)
                synchronized(this) { fallosSeguidos[p.id] = 0 }
                if (r != null) {
                    Gobernanza.auditar("extensión ${p.id}", Gobernanza.Permiso.USAR_EXTENSIONES, texto.take(60), "respondió")
                    return r
                }
            } catch (e: TimeoutException) {
                futuro.cancel(true)
                falla(p, "tardó más de 2 s")
            } catch (e: Exception) {
                falla(p, e.cause?.message ?: e.message ?: "error")
            }
        }
        return null
    }

    private fun falla(p: Plugin, motivo: String) {
        Telemetria.registrar("plugin.${p.id}", 2000, false, motivo)
        val n = synchronized(this) { val x = (fallosSeguidos[p.id] ?: 0) + 1; fallosSeguidos[p.id] = x; x }
        Bus.publicar("error.plugin.${p.id}", motivo)
        if (n >= 3) Gobernanza.auditar("núcleo", Gobernanza.Permiso.USAR_EXTENSIONES, "extensión ${p.id} suspendida", "3 fallos seguidos: $motivo")
    }

    fun resumen(ctx: Context): String {
        val t = todos()
        if (t.isEmpty()) return "No hay extensiones instaladas todavía. La interfaz de extensiones está lista; cada una debe declarar sus permisos y usted la habilita."
        return "Extensiones:\n" + t.joinToString("\n") {
            "- ${it.nombre} v${it.version}: ${if (habilitado(ctx, it)) "activa" else "desactivada"}" +
                (if (fallos(it) >= 3) " (suspendida por fallos)" else "") + " — ${it.descripcion}"
        }
    }
}

/** Documentación técnica generada a partir de lo que de verdad hay registrado en este momento. */
object Documentacion {
    fun generar(ctx: Context): String {
        val sb = StringBuilder()
        sb.append("# J.A.R.V.I.S. — arquitectura cognitiva (generado automáticamente)\n\n")
        sb.append("Estado: ").append(Recursos.descripcion(ctx)).append("\n\n")
        sb.append("## Especialistas\n")
        for (e in Agentes.todos().sortedByDescending { it.funcion.prioridad }) sb.append("- **${e.funcion.etiqueta}** — respaldo: ${e.respaldo}\n")
        sb.append("\n## Capacidades (comprobadas ahora)\n")
        for (c in Metacognicion.capacidades(ctx)) sb.append("- ${c.nombre}: ${c.estado} — ${c.detalle}\n")
        sb.append("\n## Limitaciones conocidas\n")
        for (l in Metacognicion.limitaciones) sb.append("- $l\n")
        sb.append("\n## Parámetros propios (autoajustables)\n")
        for (p in Evolucion.banco.params.values) sb.append("- `${p.nombre}` = ${p.valor} (rango ${p.min}–${p.max}, defecto ${p.defecto}): ${p.descripcion}\n")
        sb.append("\n## Permisos de gobernanza\n")
        for (p in Gobernanza.Permiso.values()) sb.append("- ${p.etiqueta}: ${if (p.sensible) "sensible" else "seguro"}, ${if (Gobernanza.permisoActivo(p)) "concedido" else "retirado"}\n")
        sb.append("\n## Extensiones\n").append(Plugins.resumen(ctx)).append("\n")
        sb.append("\n## Eventos del bus (conteo)\n")
        for ((k, v) in Bus.conteos().entries.sortedByDescending { it.value }.take(20)) sb.append("- $k: $v\n")
        sb.append("\n## Rendimiento por módulo\n").append(Evolucion.rendimiento()).append("\n")
        sb.append("\n").append(Evolucion.historial(ctx)).append("\n")
        return sb.toString()
    }

    /** Escribe el documento en la carpeta de la app y devuelve la ruta. */
    fun guardar(ctx: Context): String? = try {
        val dir = ctx.getExternalFilesDir("docs") ?: File(ctx.filesDir, "docs")
        dir.mkdirs()
        val f = File(dir, "ARQUITECTURA.md")
        f.writeText(generar(ctx))
        f.absolutePath
    } catch (e: Exception) {
        null
    }
}
