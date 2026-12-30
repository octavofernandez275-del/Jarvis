package com.octavo.jarvis

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.File

/** Las pruebas de una vez: reinicios, argumentos reales, un solo proceso, benchmark y revisión del CSV. */
object Autoprueba {
    @Volatile private var corriendo = false
    val activa get() = corriendo

    private fun archivo(ctx: Context) = File(ctx.filesDir, "autoprueba.log")

    @Synchronized fun registrar(ctx: Context, texto: String) {
        Log.i("Autoprueba", texto)
        runCatching { archivo(ctx).appendText(RegistroPrueba.linea(texto, System.currentTimeMillis())) }
    }

    /** Empieza un registro nuevo al recibir el comando. */
    fun recibida(ctx: Context) {
        runCatching { archivo(ctx).delete() }
        registrar(ctx, "comando recibido (motor listo=${Assistant.listo}, preparando=${Assistant.calentando}, respondiendo=${Assistant.ocupado})")
    }

    fun verRegistro(ctx: Context): String {
        val t = runCatching { archivo(ctx).readText() }.getOrDefault("")
        if (t.isEmpty()) return "No hay registro de autoprueba."
        return (if (corriendo) "La autoprueba SIGUE en marcha.\n" else "La autoprueba no está en marcha.\n") + t.trimEnd().lines().takeLast(12).joinToString("\n")
    }

    private val PASOS = listOf("normal", "poll 0", "sin repack", "normal")

    private const val ENFRIAR_MS = 180_000L

    /** Todas las pruebas, una tras otra, y un solo informe al final. */
    fun correr(ctx: Context) {
        if (corriendo) return
        corriendo = true
        Thread {
            val informe = StringBuilder()
            var aprobadas = 0
            var falladas = 0
            var cortada = false
            var numero = 0
            val inicio = SystemClock.elapsedRealtime()
            val desdeTodo = System.currentTimeMillis()
            fun anotar(ok: Boolean, texto: String) {
                if (ok) aprobadas++ else falladas++
                val linea = (if (ok) "✅ " else "❌ ") + texto
                informe.append(linea).append('\n')
                registrar(ctx, linea)
            }
            fun nota(texto: String) { informe.append(texto).append('\n'); registrar(ctx, texto) }
            fun etapa(nombre: String) {
                numero++
                Assistant.prueba = "Autoprueba etapa $numero/4"
                Assistant.estado(nombre)
                nota("\n$numero. $nombre")
            }
            val energia = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            val despierto = energia.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:autoprueba")
            despierto.acquire(4 * 60 * 60_000L)
            val puntoPropio = Optimizador.guardarPunto(ctx)
            var experimentoFinal = Experimento.actual(ctx)
            try {
                SystemClock.sleep(3000)
                nota(if (energia.isPowerSaveMode) "Ahorro de batería: activado." else "Ahorro de batería: apagado.")

                etapa("Reinicios y argumentos")
                for (paso in PASOS) {
                    check(Termico.nivel(ctx) < Termico.CRITICO) { "el teléfono está demasiado caliente" }
                    val viejo = Diagnostico.proceso(Engine.PORT).pid
                    Experimento.fijar(ctx, paso)
                    esperarMotor(viejo)
                    val motores = Diagnostico.procesos().filter { it.valor("--port") == Engine.PORT.toString() }
                    val m = motores.firstOrNull()
                    anotar(motores.size == 1, "$paso: ${motores.size} proceso, PID ${m?.pid}")
                    val (t, tb) = hilosEsperados(ctx)
                    anotar(m?.valor("-t") == t && m?.valor("-tb") == tb, "$paso: hilos ${m?.valor("-t")}/${m?.valor("-tb")}")
                    val esperados = Experimento.OPCIONES.getValue(paso).joinToString(" ")
                    anotar(Engine.experimentoActivo == paso && m != null && m.args.contains(esperados), "$paso: argumentos aplicados")
                }
                Experimento.fijar(ctx, experimentoFinal)

                etapa("Benchmark antes de optimizar")
                val antes = medirBanco(ctx, ::anotar)
                nota(ResumenBanco.linea(antes))

                etapa("Hilos y ajustes del motor")
                val opt = Optimizador.ejecutar(ctx, true, "Autoprueba 3/4 · ")
                experimentoFinal = Experimento.actual(ctx)
                anotar(opt.ok, opt.texto)

                etapa("Benchmark después de optimizar")
                if (opt.ok) {
                    val despues = medirBanco(ctx, ::anotar)
                    nota(ResumenBanco.linea(despues))
                    nota("\nRESULTADO: " + ResumenBanco.comparar(antes, despues))
                } else nota("Omitido: no se aplicó ninguna optimización.")
            } catch (e: Exception) {
                cortada = true
                anotar(false, "Se cortó en la etapa $numero: ${e.message}")
                registrar(ctx, Log.getStackTraceString(e))
            } finally {
                Assistant.prueba = ""
                Experimento.fijar(ctx, experimentoFinal)
                if (puntoPropio) Optimizador.borrarPunto(ctx)
                if (!Assistant.recargarModelo()) registrar(ctx, "no pude reiniciar el motor al terminar: estaba ocupado")
                if (despierto.isHeld) despierto.release()
                corriendo = false
            }
            val resumen = RegistroPrueba.resumen(cortada, aprobadas, falladas, (SystemClock.elapsedRealtime() - inicio) / 1000)
            registrar(ctx, resumen)
            val completo = resumen + "\n" + informe
            Assistant.avisar(completo)
            compartir(ctx, completo, desdeTodo)
        }.start()
    }

    private fun hilosEsperados(ctx: Context): Pair<String, String> {
        val (g, l) = Ajustes.leerHilos(ctx)
        val h = Ensayo.hilos(g, l, Termico.nivel(ctx) >= Termico.CRITICO)
        return h.generar.toString() to h.leer.toString()
    }

    private fun filasCsv(ctx: Context) = File(ctx.filesDir, "mediciones_v5.csv").readLines()

    /** Enfría, corre el benchmark de siempre, revisa sus filas y devuelve las medias. */
    private fun medirBanco(ctx: Context, anotar: (Boolean, String) -> Unit): ResumenBanco.Datos {
        Assistant.estado("enfriando 3 minutos")
        SystemClock.sleep(ENFRIAR_MS)
        esperarMotor(Diagnostico.proceso(Engine.PORT).pid)
        val desde = System.currentTimeMillis()
        val terminado = java.util.concurrent.CountDownLatch(1)
        check(Medidor.banco(ctx, avisar = false) { terminado.countDown() }) { "ya hay otro benchmark en marcha" }
        check(terminado.await(30, java.util.concurrent.TimeUnit.MINUTES)) { "el benchmark no terminó" }
        revisarCsv(ctx, desde, anotar)
        return checkNotNull(ResumenBanco.leer(filasCsv(ctx), desde)) { "el benchmark no dejó mediciones" }
    }

    /** Un solo envío: el informe y debajo las mediciones de esta ejecución. */
    private fun compartir(ctx: Context, informe: String, desde: Long) {
        val csv = runCatching {
            val l = filasCsv(ctx)
            (listOf(l.first()) + l.drop(1).filter { (it.substringBefore(',').toLongOrNull() ?: 0) >= desde }).joinToString("\n")
        }.getOrDefault("")
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, informe + "\n" + csv.takeLast(60_000))
        runCatching { ctx.startActivity(Intent.createChooser(i, "Autoprueba").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    internal fun esperarMotor(viejo: String) {
        // Si el motor se está cargando o respondiendo, el reinicio se rechaza: se espera y se vuelve a pedir
        var limite = SystemClock.elapsedRealtime() + 300_000
        var anterior = Diagnostico.proceso(Engine.PORT).pid
        while (!Assistant.recargarModelo()) {
            check(SystemClock.elapsedRealtime() < limite) { "el motor siguió ocupado 5 minutos" }
            SystemClock.sleep(1000)
            anterior = Diagnostico.proceso(Engine.PORT).pid
        }
        limite = SystemClock.elapsedRealtime() + 300_000
        while (true) {
            SystemClock.sleep(1000)
            val pid = Diagnostico.proceso(Engine.PORT).pid
            if (pid.isNotEmpty() && pid != viejo && pid != anterior && Assistant.listo && !Assistant.calentando) return
            check(SystemClock.elapsedRealtime() < limite) { "el motor no se reinició" }
        }
    }

    private fun revisarCsv(ctx: Context, desde: Long, anotar: (Boolean, String) -> Unit) {
        val lineas = File(ctx.filesDir, "mediciones_v5.csv").readLines()
        val coma = Regex(""",(?=(?:[^"]*"[^"]*")*[^"]*$)""")
        val nombres = lineas.first().split(',')
        val filas = lineas.drop(1).map { it.split(coma) }.filter { f ->
            f.size == nombres.size && (f[0].toLongOrNull() ?: 0) >= desde && f[nombres.indexOf("origen")].matches(Regex(".+-p[12]"))
        }
        fun todas(columna: String, valor: String) = filas.isNotEmpty() && filas.all { it[nombres.indexOf(columna)] == valor }
        anotar(filas.size == 12, "benchmark: ${filas.size} de 12 filas")
        val (t, tb) = hilosEsperados(ctx)
        anotar(todas("real_t", t) && todas("real_tb", tb), "todas las filas con $t/$tb")
        anotar(todas("completa", "1"), "todas las respuestas completas")
        anotar(todas("peticiones_a_la_vez", "1"), "una sola petición activa")
        anotar(filas.map { it[nombres.indexOf("id_peticion")] }.toSet().size == filas.size, "identificadores sin repetir")
        val tiempos = filas.map { it[nombres.indexOf("inicio_ms")].toLong() to it[nombres.indexOf("fin_ms")].toLong() }
        anotar(tiempos.zipWithNext().all { (a, b) -> a.second <= b.first }, "cada una empezó al terminar la anterior")
    }
}

/** Textos de la autoprueba. Sin Android, para probarlos en la JVM. */
object RegistroPrueba {
    fun conPrefijo(prueba: String, estado: String) = if (prueba.isEmpty()) estado else "$prueba · $estado"

    fun linea(texto: String, ahoraMs: Long): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(ahoraMs)) + " " + texto + "\n"

    fun resumen(cortada: Boolean, aprobadas: Int, falladas: Int, segundos: Long) =
        "Autoprueba " + (if (cortada) "INTERRUMPIDA" else "TERMINADA") +
            ": $aprobadas aprobadas, $falladas fallidas, en $segundos s."
}

/** Medias del benchmark a partir del CSV. Sin Android, para probarlo en la JVM. */
object ResumenBanco {
    class Datos(val primeraMs: Double, val totalMs: Double, val tokS: Double, val ramPicoMb: Long)

    private val COMA = Regex(""",(?=(?:[^"]*"[^"]*")*[^"]*$)""")

    fun leer(lineas: List<String>, desde: Long): Datos? {
        val nombres = lineas.firstOrNull()?.split(',') ?: return null
        val filas = lineas.drop(1).map { it.split(COMA) }.filter { f ->
            f.size == nombres.size && (f[0].toLongOrNull() ?: 0) >= desde && f[nombres.indexOf("origen")].matches(Regex(".+-p[12]"))
        }
        if (filas.isEmpty()) return null
        fun numeros(c: String) = filas.mapNotNull { it[nombres.indexOf(c)].toDoubleOrNull() }
        return Datos(
            numeros("ttft_peticion_ms").average(), numeros("total_peticion_ms").average(),
            numeros("tok_s").average(), numeros("ram_pico_mb").maxOrNull()?.toLong() ?: 0
        )
    }

    private fun n(v: Double) = String.format(java.util.Locale.US, "%.1f", v)

    fun linea(d: Datos) = "Primera palabra ${n(d.primeraMs / 1000)} s, respuesta completa ${n(d.totalMs / 1000)} s, " +
        "${n(d.tokS)} tokens por segundo, RAM máxima ${d.ramPicoMb} MB."

    /** Compara el tiempo medio por respuesta. Menos de un 5 % se considera sin cambio. */
    fun comparar(antes: Datos, despues: Datos): String {
        val cambio = (antes.totalMs - despues.totalMs) * 100 / antes.totalMs
        val texto = when {
            cambio >= 5 -> "${n(cambio)} % menos de tiempo por respuesta"
            cambio <= -5 -> "${n(-cambio)} % MÁS de tiempo por respuesta (escribe «experimento normal» y «modo automático»)"
            else -> "sin cambio claro"
        }
        return "$texto (de ${n(antes.totalMs / 1000)} a ${n(despues.totalMs / 1000)} s)."
    }
}
