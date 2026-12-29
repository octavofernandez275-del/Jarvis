package com.octavo.jarvis

import android.content.Context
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

    fun correr(ctx: Context) {
        if (corriendo) return
        corriendo = true
        Thread {
            val antes = Experimento.actual(ctx)
            val informe = StringBuilder()
            var aprobadas = 0
            var falladas = 0
            var cortada = false
            val inicio = SystemClock.elapsedRealtime()
            fun anotar(ok: Boolean, texto: String) {
                if (ok) aprobadas++ else falladas++
                val linea = (if (ok) "✅ " else "❌ ") + texto
                informe.append(linea).append('\n')
                registrar(ctx, linea)
            }
            try {
                SystemClock.sleep(3000)
                val ahorro = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
                for ((i, paso) in PASOS.withIndex()) {
                    check(Termico.nivel(ctx) < Termico.CRITICO) { "el teléfono está demasiado caliente" }
                    Assistant.prueba = "Autoprueba ${i + 1}/${PASOS.size + 1}"
                    Assistant.estado("reinicio en modo «$paso»")
                    val desdePaso = SystemClock.elapsedRealtime()
                    val viejo = Diagnostico.proceso(Engine.PORT).pid
                    Experimento.fijar(ctx, paso)
                    esperarMotor(viejo)
                    registrar(ctx, "$paso: motor listo y preparado en ${(SystemClock.elapsedRealtime() - desdePaso) / 1000} s")
                    val motores = Diagnostico.procesos().filter { it.valor("--port") == Engine.PORT.toString() }
                    val m = motores.firstOrNull()
                    anotar(motores.size == 1, "$paso: ${motores.size} proceso, PID ${m?.pid}")
                    anotar(m?.valor("-t") == "4" && m.valor("-tb") == "6", "$paso: hilos ${m?.valor("-t")}/${m?.valor("-tb")}")
                    val esperados = Experimento.OPCIONES.getValue(paso).joinToString(" ")
                    anotar(Engine.experimentoActivo == paso && m != null && m.args.contains(esperados), "$paso: argumentos aplicados")
                }
                informe.append(if (ahorro) "El ahorro de batería estaba activado.\n"
                    else "El ahorro de batería estaba apagado: para probarlo, actívalo y repite «autoprueba».\n")
                val desde = System.currentTimeMillis()
                val terminado = java.util.concurrent.CountDownLatch(1)
                Assistant.prueba = "Autoprueba ${PASOS.size + 1}/${PASOS.size + 1}"
                check(Medidor.banco(ctx) { terminado.countDown() }) { "ya hay otro benchmark en marcha" }
                check(terminado.await(30, java.util.concurrent.TimeUnit.MINUTES)) { "el benchmark no terminó" }
                revisarCsv(ctx, desde, ::anotar)
            } catch (e: Exception) {
                cortada = true
                anotar(false, "Se cortó: ${e.message}")
                registrar(ctx, Log.getStackTraceString(e))
            } finally {
                Assistant.prueba = ""
                Experimento.fijar(ctx, antes)
                if (!Assistant.recargarModelo()) registrar(ctx, "no pude reiniciar el motor para reponer «$antes»: estaba ocupado")
                corriendo = false
            }
            val resumen = RegistroPrueba.resumen(cortada, aprobadas, falladas, (SystemClock.elapsedRealtime() - inicio) / 1000)
            registrar(ctx, resumen)
            Assistant.avisar(resumen + "\n" + informe)
            Medidor.compartir(ctx)
        }.start()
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
        anotar(todas("real_t", "4") && todas("real_tb", "6"), "todas las filas con 4/6")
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
