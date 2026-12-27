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
    private const val CABECERA = "hora_ms,version,origen,modelo,experimento,puerto,pedido_t,pedido_tb,real_t,real_tb,reduccion_critica,pid,args,ttft_peticion_ms,total_peticion_ms,tok_leidos,tok_cache,prefill_ms,tok_salida,gen_ms,tok_s,freq_mhz,peticiones_a_la_vez,carga_ms,completa,id_peticion,inicio_ms,fin_ms,espera_turno_ms,ram_motor_mb,ram_pico_mb,bateria_c,nivel_termico,bateria_pct,ahorro_android\n"
    @Volatile private var corriendo = false

    internal val PREGUNTAS = listOf(
        "sencilla" to "¿Por qué el cielo es azul? Responde en dos frases.",
        "razonamiento" to "Ana es más alta que Beto y Beto es más alto que Caro. ¿Quién es el más bajo? Explica.",
        "matematica" to "Una caja tiene 12 huevos. ¿Cuántos huevos hay en 7 cajas y media? Muestra la cuenta.",
        "instrucciones" to "Escribe tres frutas, una por línea, en orden alfabético y sin nada más.",
        "kotlin" to "Escribe una función en Kotlin que diga si un texto es un palíndromo.",
        "larga" to "Explica en unas 200 palabras cómo ahorrar batería en un teléfono."
    )

    private fun archivo(ctx: Context) = File(ctx.filesDir, "mediciones_v5.csv")

    /** RSS actual y máximo del llama-server indicado, en MB (0 si no se puede leer). */
    private fun ramMotor(pid: String): Pair<Long, Long> = try {
        val estado = File("/proc/$pid/status").readLines()
        fun mb(k: String) = estado.firstOrNull { it.startsWith(k) }?.filter(Char::isDigit)?.toLongOrNull()?.div(1024) ?: 0L
        mb("VmRSS") to mb("VmHWM")
    } catch (_: Exception) { 0L to 0L }

    @Volatile private var app: Context? = null
    private val origen = ThreadLocal<String>()

    fun preparar(ctx: Context) { app = ctx.applicationContext }

    fun <T> comoOrigen(nombre: String, accion: () -> T): T {
        origen.set(nombre)
        try { return accion() } finally { origen.remove() }
    }

    fun empezar(puerto: Int, turno: Turno.Datos) = Medida(puerto, origen.get() ?: llamador(), turno)

    /** Quién pidió algo que no es del benchmark (Assistant, Agente, Orquestador…). */
    private fun llamador(): String = Throwable().stackTrace
        .map { it.className.removePrefix("com.octavo.jarvis.").substringBefore('$').substringBefore('.') }
        .firstOrNull { it !in setOf("Medidor", "Chat", "Turno") && !it.startsWith("java") && !it.startsWith("kotlin") } ?: "?"

    /** Una petición: TTFT y total se cuentan desde que se envía al motor. */
    class Medida(private val puerto: Int, private val nombre: String, private val turno: Turno.Datos) {
        private val inicioReloj = System.currentTimeMillis()
        private var cerrada = false
        private val inicio = SystemClock.elapsedRealtime()
        private val experimento = if (MotorMnn.cargado && puerto == Engine.PORT) "motor-mnn" else Engine.experimentoActivo
        private val pedido = Engine.arranque
        private var ttft = -1L
        private var freq = ""
        private var n = 0; private var cache = 0; private var salida = 0
        private var prefillMs = 0.0; private var genMs = 0.0
        var completa = false

        fun primero() {
            if (ttft < 0) { ttft = SystemClock.elapsedRealtime() - inicio; freq = frecuencias() }
        }
        fun tiempos(entrada: Int, deCache: Int, pMs: Double, tokens: Int, gMs: Double) {
            n = entrada; cache = deCache; prefillMs = pMs; salida = tokens; genMs = gMs
        }
        fun terminar() {
            val total = SystemClock.elapsedRealtime() - inicio
            if (cerrada) return
            cerrada = true
            val ctx = app ?: return
            escribir(ctx, puerto) { motor ->
                val tps = if (salida >= 2 && genMs >= 1.0) String.format(Locale.US, "%.2f", salida * 1000.0 / genMs) else ""
                listOf(nombre, Engine.modeloActual(ctx).id, experimento, puerto, pedido.pedidoG, pedido.pedidoL,
                    motor.valor("-t"), motor.valor("-tb"), if (pedido.critico) 1 else 0, motor.pid, "\"" + motor.args.replace("\"", "'") + "\"",
                    ttft, total, n, cache, prefillMs.toLong(), salida, genMs.toLong(), tps, freq, turno.activas,
                    Engine.ultimaCargaMs, if (completa) 1 else 0, turno.id, inicioReloj, inicioReloj + total, turno.esperaMs)
            }
        }
    }

    /** MHz por núcleo (0..n); «?» si Android no lo deja leer. */
    private fun frecuencias(): String = (0 until Runtime.getRuntime().availableProcessors()).joinToString("/") { i ->
        runCatching { (File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq").readText().trim().toLong() / 1000).toString() }.getOrDefault("?")
    }

    @Synchronized
    private fun escribir(ctx: Context, puerto: Int, propias: (Diagnostico.Proceso) -> List<Any>) {
        try {
            val f = archivo(ctx)
            if (!f.exists() || f.length() > 500_000) f.writeText(CABECERA)
            val motor = Diagnostico.proceso(puerto)
            val bateria = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val temp = (bateria?.getIntExtra("temperature", 0) ?: 0) / 10.0
            val pct = (bateria?.getIntExtra("level", -1) ?: -1) * 100 / (bateria?.getIntExtra("scale", 100) ?: 100)
            val ahorro = (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode
            val (rss, pico) = ramMotor(motor.pid)
            val version = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            f.appendText((listOf(System.currentTimeMillis(), version) + propias(motor) +
                listOf(rss, pico, temp, Termico.nivel(ctx), pct, if (ahorro) 1 else 0)).joinToString(",") + "\n")
        } catch (_: Exception) {
        }
    }

    /** Mismas preguntas, sin historial ni memoria. Pasada 1: texto nuevo para el motor; pasada 2: repetido (caché). */
    fun banco(ctx: Context, despues: () -> Unit = {}) {
        if (corriendo) return
        corriendo = true
        Thread {
            val mensaje = try {
                SystemClock.sleep(3000)
                Turno.reservar(Engine.PORT) {          // nadie se cuela entre una pregunta y la siguiente
                for ((nombre, pregunta) in PREGUNTAS) {
                    val sistema = "[${System.nanoTime()}] Eres un asistente. Responde en español."
                    for (pasada in 1..2) {
                        Assistant.estado("Benchmark: $nombre, pasada $pasada")
                        comoOrigen("$nombre-p$pasada") {
                            Chat.corto(listOf("system" to sistema, "user" to pregunta), if (nombre == "larga") 256 else 96)
                        }
                    }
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
            despues()
        }.start()
    }

    /** Compara 4/6 y 6/6 en orden A-B-B-A (compensa el calentamiento) y repone tu ajuste. */
    fun bancoHilos(ctx: Context) {
        if (corriendo) return
        if (MotorMnn.activo(ctx)) { Assistant.avisar("Esa prueba es del motor llama. Di «motor llama» primero."); return }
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
                        comoOrigen("hilos$gen-$lec-$nombre") {
                            Chat.corto(listOf("system" to "[${System.nanoTime()}] Eres un asistente. Responde en español.", "user" to pregunta), 96)
                        }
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
