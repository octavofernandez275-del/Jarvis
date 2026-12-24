package com.octavo.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import java.io.File

/** normal, poll 0 y sin repack con el mismo trabajo, en orden de ida y vuelta. */
object Comparativo {
    @Volatile private var corriendo = false
    private val EXPERIMENTOS = listOf("normal", "poll 0", "sin repack")
    private const val TOKENS = 64
    private const val SISTEMA = "Eres un asistente. Responde en español."

    private fun temperatura(ctx: Context) =
        (ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra("temperature", 0) ?: 0) / 10.0

    fun correr(ctx: Context) {
        if (corriendo) return
        corriendo = true
        Thread {
            val antes = Experimento.actual(ctx)
            val sesion = System.currentTimeMillis()
            val informe = StringBuilder("Comparativo $sesion\n")
            var csv = ""
            try {
                SystemClock.sleep(3000)
                val inicial = temperatura(ctx)
                for ((ronda, orden) in listOf(EXPERIMENTOS, EXPERIMENTOS.reversed()).withIndex()) for (exp in orden) {
                    val limite = SystemClock.elapsedRealtime() + 600_000
                    while (temperatura(ctx) > inicial + 1.0 && SystemClock.elapsedRealtime() < limite) {
                        Assistant.estado("Enfriando: ${temperatura(ctx)} °C (empecé a $inicial)")
                        SystemClock.sleep(15_000)
                    }
                    check(Termico.nivel(ctx) < Termico.CRITICO) { "el teléfono está demasiado caliente" }
                    informe.append("ronda ${ronda + 1}, $exp: empieza a ${temperatura(ctx)} °C\n")
                    val viejo = Diagnostico.proceso(Engine.PORT).pid
                    Experimento.fijar(ctx, exp)
                    Autoprueba.esperarMotor(viejo)           // reinicia y espera el calentamiento de siempre
                    val args = Diagnostico.proceso(Engine.PORT)
                    check(Engine.experimentoActivo == exp) { "$exp: el motor no aplicó las opciones" }
                    check(args.args.contains("--no-repack") == (exp == "sin repack")) { "$exp: --no-repack no coincide" }
                    check(args.args.contains("--poll 0 --poll-batch 0") == (exp == "poll 0")) { "$exp: poll no coincide" }
                    check(args.valor("-t") == "4" && args.valor("-tb") == "6") { "$exp: hilos ${args.valor("-t")}/${args.valor("-tb")}, no 4/6" }
                    Turno.reservar(Engine.PORT) {
                        Medidor.comoOrigen("descarte-$sesion") { Chat.banco(listOf("system" to SISTEMA, "user" to "hola"), 16) }
                        for ((nombre, pregunta) in Medidor.PREGUNTAS) {
                            Assistant.estado("Comparativo ${ronda + 1}/2 · $exp · $nombre")
                            Medidor.comoOrigen("cmp-$sesion-${ronda + 1}-$nombre") {
                                Chat.banco(listOf("system" to SISTEMA, "user" to pregunta), TOKENS)
                            }
                        }
                    }
                }
                val (filas, texto) = leer(ctx, sesion)
                csv = texto
                informe.append(Veredicto.decidir(filas, EXPERIMENTOS, 2, Medidor.PREGUNTAS.size))
            } catch (e: Exception) {
                informe.append("SIN GANADOR: la prueba se cortó (${e.message}).")
            } finally {
                Experimento.fijar(ctx, antes)
                Assistant.recargarModelo()
                corriendo = false
            }
            File(ctx.filesDir, "comparativo.txt").writeText("$informe\n\n$csv")
            Assistant.avisar(informe.toString())
            compartir(ctx)
        }.start()
    }

    /** Solo las filas válidas de esta sesión (sin calentamientos ni descartes). */
    private fun leer(ctx: Context, sesion: Long): Pair<List<Veredicto.Fila>, String> {
        val lineas = File(ctx.filesDir, "mediciones_v5.csv").readLines()
        val coma = Regex(""",(?=(?:[^"]*"[^"]*")*[^"]*$)""")
        val col = lineas.first().split(',').withIndex().associate { it.value to it.index }
        val validas = lineas.drop(1).map { it to it.split(coma) }.filter { (_, f) ->
            fun v(c: String) = f[col.getValue(c)]
            f.size == col.size && v("origen").startsWith("cmp-$sesion-") && v("completa") == "1" &&
                v("tok_salida") == TOKENS.toString() && v("tok_cache") == "0" && v("peticiones_a_la_vez") == "1" &&
                v("real_t") == "4" && v("real_tb") == "6" && v("reduccion_critica") == "0"
        }
        val filas = validas.map { (_, f) ->
            fun v(c: String) = f[col.getValue(c)]
            val partes = v("origen").split('-')
            Veredicto.Fila(v("experimento"), partes[2].toInt(), partes[3], v("tok_leidos").toInt(), v("tok_salida").toInt(),
                v("total_peticion_ms").toLong(), v("ttft_peticion_ms").toLong(), v("tok_s").toDoubleOrNull() ?: 0.0)
        }
        return filas to (listOf(lineas.first()) + validas.map { it.first }).joinToString("\n")
    }

    private fun compartir(ctx: Context) {
        val texto = File(ctx.filesDir, "comparativo.txt").readText()
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto)
        runCatching { ctx.startActivity(Intent.createChooser(i, "Comparativo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
