package com.octavo.jarvis

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Modo multimodelo. El motor CENTRAL (Engine, puerto 8001, el modelo potente) sigue siendo el cerebro: hace las tareas,
 * redacta con los datos de internet y es el respaldo de todo. Los ESPECIALISTAS son otros llama-server más chicos:
 *   - CHARLA   (puerto 8002): conversación corriente, rápida.
 *   - BUSQUEDA (puerto 8003): decide si hace falta internet y redacta la consulta.
 * Se encienden cuando se necesitan y se apagan solos tras 5 min sin uso (menos RAM y menos calor).
 * Cualquier fallo (poca RAM, falta el modelo, no arranca) devuelve false: entonces contesta el central, como siempre.
 */
object Motores {
    enum class Rol(val puerto: Int, val etiqueta: String) {
        CHARLA(8002, "charla"),
        BUSQUEDA(8003, "búsqueda")
    }

    private class Ficha(val nombre: String, val archivo: String)

    private val fichas = mapOf(
        Rol.CHARLA to Ficha(
            "Gemma 3 1B (charla)",
            "modelo_charla.gguf"
        ),
        Rol.BUSQUEDA to Ficha(
            "Lucy 1.7B (búsqueda)",
            "modelo_busqueda.gguf"
        )
    )

    private const val PREFS = "jarvis"
    private const val CLAVE = "multimodelo"
    private const val INACTIVIDAD_MS = 5 * 60_000L

    private val procs = ConcurrentHashMap<Rol, Process>()
    private val ultimoUso = ConcurrentHashMap<Rol, Long>()
    private val candados = mapOf(Rol.CHARLA to Any(), Rol.BUSQUEDA to Any())
    @Volatile private var vigilando = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun activo(ctx: Context): Boolean = prefs(ctx).getBoolean(CLAVE, false)

    fun activar(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(CLAVE, on).apply()
        if (!on) detenerTodos()
    }

    private fun archivo(ctx: Context, rol: Rol) =
        File(ctx.getExternalFilesDir("models") ?: ctx.filesDir, fichas.getValue(rol).archivo)

    fun instalado(ctx: Context, rol: Rol): Boolean = Engine.archivoValido(archivo(ctx, rol))

    /** Ya no descarga nada: devuelve null si los especialistas están en el teléfono, o el motivo si faltan. */
    fun instalar(ctx: Context): String? {
        val faltan = Rol.values().filter { !instalado(ctx, it) }
        return if (faltan.isEmpty()) null
        else "Faltan los modelos de ${faltan.joinToString(" y ") { it.etiqueta }}. No descargo modelos: por ahora sigo con el central."
    }

    private fun saludable(rol: Rol): Boolean = try {
        val c = URL("http://127.0.0.1:${rol.puerto}/health").openConnection() as HttpURLConnection
        c.connectTimeout = 800
        c.readTimeout = 800
        val ok = c.responseCode == 200
        c.disconnect()
        ok
    } catch (_: Exception) {
        false
    }

    /** Hay RAM libre de sobra para cargar el modelo sin que Android cierre la app. */
    private fun ramSuficiente(ctx: Context, rol: Rol): Boolean = try {
        val mi = android.app.ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(mi)
        val bytes = archivo(ctx, rol).length()
        mi.availMem > bytes + bytes / 2 + 700_000_000L
    } catch (_: Exception) {
        false
    }

    /** Deja el especialista listo (lo enciende si hace falta). false = no se pudo: que conteste el central. */
    fun asegurar(ctx: Context, rol: Rol, estado: (String) -> Unit = {}): Boolean {
        if (!activo(ctx)) return false
        synchronized(candados.getValue(rol)) {
            ultimoUso[rol] = System.currentTimeMillis()
            if (procs[rol]?.isAlive == true && saludable(rol)) return true
            if (!instalado(ctx, rol)) return false
            // Con poca RAM, un solo especialista a la vez: el otro se apaga cuando termina lo que esté contestando
            if (Recursos.muestrear(ctx).ramTotalMb in 1L until 4_608L) {
                for (otro in Rol.values()) {
                    if (otro == rol || procs[otro] == null) continue
                    // Si el otro está respondiendo no se le espera ni se le corta: contesta el central
                    if (!Turno.intentar(otro.puerto) { procs.remove(otro)?.let { cerrarYEsperar(it) } }) return false
                }
            }
            if (!ramSuficiente(ctx, rol)) return false
            estado("Encendiendo el modelo de ${rol.etiqueta}…")
            return try {
                arrancar(ctx, rol) && esperarListo(rol, 120_000)
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun arrancar(ctx: Context, rol: Rol): Boolean {
        procs.remove(rol)?.destroyForcibly()
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libllama_server.so")
        if (!bin.exists()) return false
        val args = mutableListOf(
            bin.path, "-m", archivo(ctx, rol).path,
            "--host", "127.0.0.1", "--port", rol.puerto.toString(),
            "-c", if (rol == Rol.CHARLA) "8192" else "4096",
            "-t", Ajustes.hilosEfectivos(ctx).toString(), "-np", "1",
            "--chat-template-kwargs", "{\"enable_thinking\":false}",
            "--no-webui", "--context-shift", "--cache-reuse", "256"
        )
        val tb = Ajustes.hilosLecturaEfectivos(ctx)
        if (tb > 0) { args.add("-tb"); args.add(tb.toString()) }
        args.addAll(MemoriaMotor.argumentos(Recursos.muestrear(ctx).ramTotalMb))
        val pb = ProcessBuilder(args)
        pb.redirectErrorStream(true)
        val p = pb.start()
        procs[rol] = p
        // Hay que ir leyendo su salida, o el servidor se bloquea al llenarse el buffer
        Thread {
            try { p.inputStream.bufferedReader().forEachLine { } } catch (_: Exception) { }
        }.also { it.isDaemon = true }.start()
        vigilar()
        return true
    }

    private fun esperarListo(rol: Rol, timeoutMs: Long): Boolean {
        val fin = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < fin) {
            if (procs[rol]?.isAlive != true) return false
            if (saludable(rol)) return true
            Thread.sleep(200)
        }
        return false
    }

    /** Apaga los especialistas que llevan 5 minutos sin usarse. */
    private fun vigilar() {
        if (vigilando) return
        vigilando = true
        Thread {
            try {
                while (true) {
                    Thread.sleep(30_000)
                    val ahora = System.currentTimeMillis()
                    for (rol in Rol.values()) {
                        val p = procs[rol] ?: continue
                        if (!p.isAlive) { procs.remove(rol); continue }
                        if (ahora - (ultimoUso[rol] ?: 0L) > INACTIVIDAD_MS) detener(rol)
                    }
                }
            } catch (_: Exception) {
            }
            vigilando = false
        }.also { it.isDaemon = true }.start()
    }

    /** Anota que el especialista se acaba de usar (para que no se apague a mitad de una charla). */
    fun usado(rol: Rol) { ultimoUso[rol] = System.currentTimeMillis() }

    fun detener(rol: Rol) { procs.remove(rol)?.destroyForcibly() }

    fun detenerTodos() { for (rol in Rol.values()) detener(rol) }
}
