package com.octavo.jarvis

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

/** Las pruebas de una vez: reinicios, argumentos reales, un solo proceso, benchmark y revisión del CSV. */
object Autoprueba {
    @Volatile private var corriendo = false
    private val PASOS = listOf("normal", "poll 0", "sin repack", "normal")

    fun correr(ctx: Context) {
        if (corriendo) return
        if (MotorMnn.activo(ctx)) { Assistant.avisar("Esa prueba es del motor llama. Di «motor llama» primero."); return }
        corriendo = true
        Thread {
            val antes = Experimento.actual(ctx)
            val informe = StringBuilder("Resultado de la autoprueba:\n")
            fun anotar(ok: Boolean, texto: String) { informe.append(if (ok) "✅ " else "❌ ").append(texto).append('\n') }
            try {
                SystemClock.sleep(3000)
                val ahorro = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
                for (paso in PASOS) {
                    check(Termico.nivel(ctx) < Termico.CRITICO) { "el teléfono está demasiado caliente" }
                    Assistant.estado("Autoprueba: $paso")
                    val viejo = Diagnostico.proceso(Engine.PORT).pid
                    Experimento.fijar(ctx, paso)
                    esperarMotor(viejo)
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
                Medidor.banco(ctx) { terminado.countDown() }
                check(terminado.await(30, java.util.concurrent.TimeUnit.MINUTES)) { "el benchmark no terminó" }
                revisarCsv(ctx, desde, ::anotar)
            } catch (e: Exception) {
                anotar(false, "Se cortó: ${e.message}")
            } finally {
                Experimento.fijar(ctx, antes)
                Assistant.recargarModelo()
                corriendo = false
            }
            Assistant.avisar(informe.toString())
            Medidor.compartir(ctx)
        }.start()
    }

    internal fun esperarMotor(viejo: String) {
        Assistant.recargarModelo()
        val limite = SystemClock.elapsedRealtime() + 300_000
        while (true) {
            SystemClock.sleep(1000)
            val pid = Diagnostico.proceso(Engine.PORT).pid
            if (pid.isNotEmpty() && pid != viejo && Assistant.listo && !Assistant.calentando) return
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
