package com.octavo.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.util.Locale

/** JARVIS ULTRA CORE, módulo de medición: una fila CSV por respuesta y un banco de pruebas fijo. */
object Medidor {
    private const val CABECERA = "hora_ms,origen,version,modelo,hilos,hilos_lectura,ttft_ms,total_ms,tok_leidos,tok_cache,prefill_ms,tok_salida,gen_ms,tok_s,ram_motor_mb,ram_pico_mb,bateria_c,reproceso_total_en_log,carga_ms,fuera_del_motor_ms,durante_calentamiento,experimento\n"
    @Volatile private var corriendo = false

    private val PREGUNTAS = listOf(
        "sencilla" to "¿Por qué el cielo es azul? Responde en dos frases.",
        "razonamiento" to "Ana es más alta que Beto y Beto es más alto que Caro. ¿Quién es el más bajo? Explica.",
        "matematica" to "Una caja tiene 12 huevos. ¿Cuántos huevos hay en 7 cajas y media? Muestra la cuenta.",
        "instrucciones" to "Escribe tres frutas, una por línea, en orden alfabético y sin nada más.",
        "kotlin" to "Escribe una función en Kotlin que diga si un texto es un palíndromo.",
        "larga" to "Explica en unas 200 palabras cómo ahorrar batería en un teléfono."
    )

    private fun archivo(ctx: Context) = File(ctx.filesDir, "mediciones_v3.csv")

    /** RSS actual y máximo de llama-server, en MB (0 si no se puede leer). */
    private fun ramMotor(): Pair<Long, Long> = try {
        val estado = File("/proc").listFiles().orEmpty().firstOrNull {
            it.name.all(Char::isDigit) && runCatching { File(it, "cmdline").readText().contains("libllama_server") }.getOrDefault(false)
        }?.let { File(it, "status").readLines() }.orEmpty()
        fun mb(k: String) = estado.firstOrNull { it.startsWith(k) }?.filter(Char::isDigit)?.toLongOrNull()?.div(1024) ?: 0L
        mb("VmRSS") to mb("VmHWM")
    } catch (_: Exception) { 0L to 0L }

    @Synchronized
    fun anotar(ctx: Context, origen: String, ttftMs: Long, totalMs: Long, esperaCalentamiento: Boolean = false) {
        try {
            val f = archivo(ctx)
            if (!f.exists() || f.length() > 500_000) f.writeText(CABECERA)
            val temp = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra("temperature", 0) ?: 0
            val (rss, pico) = ramMotor()
            val version = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            // con 1 token (o gen_ms casi cero) no hay velocidad que medir: la celda queda vacía
            val tps = if (Chat.ultimoGenN >= 2 && Chat.ultimoGenMs >= 1.0) String.format(Locale.US, "%.2f", Chat.ultimoGenN * 1000.0 / Chat.ultimoGenMs) else ""
            // total menos lo que el motor dice haber usado: cola, red local y entrega a la app
            val fuera = (totalMs - Chat.ultimoPromptMs - Chat.ultimoGenMs).toLong().coerceAtLeast(0)
            val reproceso = if (Engine.lastLog().contains("forcing full prompt re-processing")) 1 else 0
            f.appendText(listOf(System.currentTimeMillis(), origen, version, Engine.modeloActual(ctx).id,
                Ajustes.hilosEfectivos(ctx), Ajustes.hilosLecturaEfectivos(ctx), ttftMs, totalMs,
                Chat.ultimoPromptN, Chat.ultimoCacheN, Chat.ultimoPromptMs.toLong(), Chat.ultimoGenN, Chat.ultimoGenMs.toLong(),
                tps, rss, pico, temp / 10.0, reproceso, Engine.ultimaCargaMs, fuera, if (esperaCalentamiento) 1 else 0, Engine.experimentoActivo).joinToString(",") + "\n")
        } catch (_: Exception) {
        }
    }

    /** Mismas preguntas, sin historial ni memoria. Pasada 1: texto nuevo para el motor; pasada 2: repetido (caché). */
    fun banco(ctx: Context) {
        if (corriendo) return
        corriendo = true
        Thread {
            val mensaje = try {
                SystemClock.sleep(3000)
                for ((nombre, pregunta) in PREGUNTAS) {
                    val sistema = "[${System.nanoTime()}] Eres un asistente. Responde en español."
                    for (pasada in 1..2) {
                        Assistant.estado("Benchmark: $nombre, pasada $pasada")
                        val inicio = SystemClock.elapsedRealtime()
                        var primero = 0L
                        Chat.corto(listOf("system" to sistema, "user" to pregunta), if (nombre == "larga") 256 else 96) {
                            if (primero == 0L) primero = SystemClock.elapsedRealtime() - inicio
                        }
                        anotar(ctx, "$nombre-p$pasada", primero, SystemClock.elapsedRealtime() - inicio)
                    }
                }
                "Benchmark terminado. Di «exportar mediciones»."
            } catch (e: Exception) {
                "El benchmark se cortó: ${e.message}"
            } finally {
                corriendo = false
            }
            Assistant.estado("Jarvis listo")
            Assistant.avisar(mensaje)
        }.start()
    }

    /** Compara 4/6 y 6/6 en orden A-B-B-A (compensa el calentamiento) y repone tu ajuste. */
    fun bancoHilos(ctx: Context) {
        if (corriendo) return
        corriendo = true
        Thread {
            val antes = Ajustes.leerHilos(ctx)
            val mensaje = try {
                SystemClock.sleep(3000)
                for ((gen, lec) in listOf(4 to 6, 6 to 6, 6 to 6, 4 to 6)) {
                    Ajustes.ponerHilos(ctx, gen to lec)
                    SystemClock.sleep(60_000)          // enfriar entre repartos
                    Assistant.recargarModelo()
                    SystemClock.sleep(3000)
                    val limite = SystemClock.elapsedRealtime() + 240_000
                    while (!Assistant.listo || Assistant.calentando) {
                        check(SystemClock.elapsedRealtime() < limite) { "el motor no arrancó" }
                        SystemClock.sleep(1000)
                    }
                    check(!Assistant.ocupado) { "Jarvis estaba respondiendo; repite la prueba" }
                    for ((nombre, pregunta) in listOf(PREGUNTAS[0], PREGUNTAS[1], PREGUNTAS[4])) {
                        Assistant.estado("Hilos $gen/$lec: $nombre")
                        val inicio = SystemClock.elapsedRealtime()
                        var primero = 0L
                        Chat.corto(listOf("system" to "[${System.nanoTime()}] Eres un asistente. Responde en español.", "user" to pregunta), 96) {
                            if (primero == 0L) primero = SystemClock.elapsedRealtime() - inicio
                        }
                        anotar(ctx, "hilos$gen-$lec-$nombre", primero, SystemClock.elapsedRealtime() - inicio)
                    }
                }
                "Prueba de hilos terminada. Di «exportar mediciones»."
            } catch (e: Exception) {
                "La prueba de hilos se cortó: ${e.message}"
            } finally {
                Ajustes.ponerHilos(ctx, antes)
                corriendo = false
            }
            Assistant.avisar(mensaje)
            Assistant.recargarModelo()
        }.start()
    }

    fun compartir(ctx: Context) {
        val f = archivo(ctx)
        if (!f.exists()) { Assistant.toast("Todavía no hay mediciones."); return }
        val datos = "# ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n" + f.readText().takeLast(60_000)
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, datos)
        try {
            ctx.startActivity(Intent.createChooser(i, "Mediciones").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Assistant.toast("No pude abrir el menú para compartir.")
        }
    }
}
