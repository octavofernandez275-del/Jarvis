package com.octavo.jarvis

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock

/**
 * Mide el teléfono (RAM, batería, temperatura, estado térmico) y decide solo el modo de trabajo:
 * rendimiento, equilibrado o ahorro. Detecta saturación y suspende lo opcional. No hay ajustes manuales
 * que hacer; el modo se puede forzar, pero por defecto es automático.
 */
object Recursos {
    enum class Modo(val etiqueta: String) { RENDIMIENTO("rendimiento"), EQUILIBRADO("equilibrado"), AHORRO("ahorro") }

    class Muestra(
        val ramLibreMb: Long, val ramTotalMb: Long, val bajaMemoria: Boolean,
        val bateria: Int, val cargando: Boolean, val tempC: Float, val termico: Int, val ahorroSO: Boolean
    )

    private const val PREFS = "recursos"
    private const val VIGENCIA_MS = 20_000L

    @Volatile var ultima: Muestra? = null
        private set
    @Volatile private var ultimoMs = -VIGENCIA_MS
    @Volatile private var saturaciones = 0

    /** Parte pura (se prueba en la JVM): el modo que corresponde a unas medidas. */
    fun calcularModo(bateria: Int, cargando: Boolean, termico: Int, ahorroSO: Boolean, ramLibreMb: Long, bajaMemoria: Boolean): Modo = when {
        ahorroSO || (!cargando && bateria in 0..19) || termico >= Termico.CALIENTE -> Modo.AHORRO
        (cargando || bateria >= 60) && termico == Termico.NORMAL && ramLibreMb >= 600 && !bajaMemoria -> Modo.RENDIMIENTO
        else -> Modo.EQUILIBRADO
    }

    fun saturado(m: Muestra): Boolean = m.bajaMemoria || m.ramLibreMb < 300 || m.termico >= Termico.CALIENTE

    /** Lectura barata: se reutiliza durante 20 s. */
    fun muestrear(ctx: Context): Muestra {
        val previa = ultima
        val ahora = SystemClock.elapsedRealtime()
        if (previa != null && ahora - ultimoMs < VIGENCIA_MS) return previa
        val app = ctx.applicationContext
        var libre = 0L
        var total = 0L
        var baja = false
        try {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            libre = mi.availMem / 1048576L
            total = mi.totalMem / 1048576L
            baja = mi.lowMemory
        } catch (_: Exception) {
        }
        var bat = -1
        var carg = false
        try {
            val i: Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                bat = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                carg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Exception) {
        }
        val m = Muestra(libre, total, baja, bat, carg, Termico.temperaturaBateria(app), Termico.nivel(app), Termico.ahorroEnergia(app))
        ultima = m
        ultimoMs = ahora
        if (saturado(m)) {
            saturaciones++
            Bus.publicar("recursos.saturado", "RAM libre ${m.ramLibreMb} MB, térmico ${m.termico}")
        }
        Telemetria.anotar("ram_libre_mb", m.ramLibreMb.toDouble())
        return m
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** null = automático. */
    fun forzado(ctx: Context): Modo? = try { Modo.valueOf(prefs(ctx).getString("modo", "") ?: "") } catch (e: Exception) { null }
    fun forzar(ctx: Context, m: Modo?) { prefs(ctx).edit().putString("modo", m?.name ?: "").apply(); Bus.publicar("recursos.modo", m?.etiqueta ?: "automático") }

    /** Modo vigente según la última medición (no bloquea ni mide por su cuenta: seguro de llamar desde cualquier hilo). */
    fun modo(ctx: Context): Modo {
        forzado(ctx)?.let { return it }
        val m = ultima ?: return Modo.EQUILIBRADO
        return calcularModo(m.bateria, m.cargando, m.termico, m.ahorroSO, m.ramLibreMb, m.bajaMemoria)
    }

    fun saturaciones(): Int = saturaciones

    /** El teléfono está en condiciones de hacer trabajo opcional (tareas de fondo, consolidación…). */
    fun permiteFondo(ctx: Context): Boolean {
        val m = ultima ?: return Termico.permiteFondo(ctx)
        return modo(ctx) != Modo.AHORRO && !saturado(m) && Termico.permiteFondo(ctx)
    }

    /** Cuánto del historial de chat conservar: menos contexto = menos RAM y primera palabra más rápida cuando el teléfono sufre. */
    fun factorHistorial(ctx: Context): Double {
        val m = ultima
        return when {
            m != null && saturado(m) -> 0.7
            modo(ctx) == Modo.AHORRO -> 0.8
            else -> 1.0
        }
    }

    /** Máximo de caracteres de contexto cognitivo (recuerdos y datos) que se añaden al prompt. */
    fun presupuestoCognitivo(ctx: Context, base: Int): Int = when (modo(ctx)) {
        Modo.RENDIMIENTO -> base
        Modo.EQUILIBRADO -> base * 2 / 3
        Modo.AHORRO -> base / 3
    }

    fun descripcion(ctx: Context): String {
        val m = ultima ?: muestrear(ctx)
        val forz = forzado(ctx)
        return "modo ${modo(ctx).etiqueta}" + (if (forz != null) " (forzado)" else " (automático)") +
            ", RAM libre ${m.ramLibreMb} de ${m.ramTotalMb} MB" +
            (if (m.bateria >= 0) ", batería ${m.bateria}%" + (if (m.cargando) " cargando" else "") else "") +
            ", " + Termico.descripcion(ctx) + (if (saturado(m)) ", SATURADO" else "")
    }
}
