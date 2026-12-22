package com.octavo.jarvis

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Bus central de eventos: los módulos del núcleo cognitivo se avisan entre sí por aquí sin conocerse.
 * Los suscriptores se ejecutan en el hilo que publica y un fallo en uno nunca afecta a los demás.
 */
object Bus {
    class Evento(val t: Long, val tema: String, val dato: String)

    private class Suscripcion(val id: String, val prefijo: String, val f: (Evento) -> Unit)

    private val subs = CopyOnWriteArrayList<Suscripcion>()
    private val recientes = ArrayDeque<Evento>()
    private val conteo = ConcurrentHashMap<String, Int>()

    /** Un mismo `id` + `prefijo` solo se registra una vez (se puede llamar varias veces sin duplicar). */
    fun suscribir(id: String, prefijo: String, f: (Evento) -> Unit) {
        subs.removeAll { it.id == id && it.prefijo == prefijo }
        subs.add(Suscripcion(id, prefijo, f))
    }

    fun publicar(tema: String, dato: String = "") {
        val e = Evento(System.currentTimeMillis(), tema, dato.take(300))
        synchronized(recientes) {
            recientes.addLast(e)
            while (recientes.size > 200) recientes.removeFirst()
        }
        conteo.merge(tema, 1) { a, b -> a + b }
        for (s in subs) {
            if (!tema.startsWith(s.prefijo)) continue
            try {
                s.f(e)
            } catch (x: Exception) {
                conteo.merge("bus.fallo_suscriptor", 1) { a, b -> a + b }
            }
        }
    }

    fun ultimos(n: Int, prefijo: String = ""): List<Evento> = synchronized(recientes) {
        recientes.filter { it.tema.startsWith(prefijo) }.takeLast(n)
    }

    fun conteos(): Map<String, Int> = HashMap(conteo)

    fun suscriptores(): Int = subs.size
}

/** Métricas de uso: latencias por módulo, errores y series suavizadas (primera palabra, tok/s…). */
object Telemetria {
    class Fila(val nombre: String, val llamadas: Long, val errores: Long, val mediaMs: Long, val maxMs: Long, val ultimoError: String)

    private class Modulo {
        var llamadas = 0L
        var errores = 0L
        var totalMs = 0L
        var maxMs = 0L
        var ultimoError = ""
    }

    private class Serie {
        var n = 0
        var ema = 0.0
    }

    private val mods = HashMap<String, Modulo>()
    private val series = HashMap<String, Serie>()

    @Synchronized fun registrar(modulo: String, ms: Long, ok: Boolean, error: String = "") {
        val m = mods.getOrPut(modulo) { Modulo() }
        m.llamadas++
        m.totalMs += ms
        if (ms > m.maxMs) m.maxMs = ms
        if (!ok) {
            m.errores++
            m.ultimoError = error.take(120)
        }
    }

    /** Ejecuta el bloque midiendo tiempo; si falla, lo registra y devuelve `defecto` (el núcleo nunca rompe el chat). */
    inline fun <T> medir(modulo: String, defecto: T, bloque: () -> T): T {
        val t0 = System.nanoTime()
        return try {
            val r = bloque()
            registrar(modulo, (System.nanoTime() - t0) / 1_000_000, true)
            r
        } catch (e: Exception) {
            registrar(modulo, (System.nanoTime() - t0) / 1_000_000, false, e.message ?: e.javaClass.simpleName)
            Bus.publicar("error.$modulo", e.message ?: e.javaClass.simpleName)
            defecto
        }
    }

    /** Media móvil exponencial: pesa más lo reciente (alfa 0.2). */
    @Synchronized fun anotar(nombre: String, valor: Double) {
        val s = series.getOrPut(nombre) { Serie() }
        s.ema = if (s.n == 0) valor else s.ema * 0.8 + valor * 0.2
        s.n++
    }

    @Synchronized fun ema(nombre: String): Double = series[nombre]?.ema ?: 0.0
    @Synchronized fun muestras(nombre: String): Int = series[nombre]?.n ?: 0

    @Synchronized fun filas(): List<Fila> = mods.map { (k, m) ->
        Fila(k, m.llamadas, m.errores, if (m.llamadas > 0) m.totalMs / m.llamadas else 0L, m.maxMs, m.ultimoError)
    }.sortedByDescending { it.llamadas }

    @Synchronized fun reiniciar() { mods.clear(); series.clear() }
}
