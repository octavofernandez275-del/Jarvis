package com.octavo.jarvis

import android.content.Context
import android.os.SystemClock

/**
 * «optimizar velocidad»: mide 2, 4 y 6 hilos en este teléfono y deja puesto el reparto más rápido.
 * «optimizar todo»: además prueba, de uno en uno, otros ajustes del motor y deja el mejor si gana con claridad.
 */
object Optimizador {
    @Volatile var activa = false
        private set

    private const val NUCLEOS = "núcleos fijos"
    private val CANDIDATOS = listOf("normal", "poll 0", "poll 100", "sin repack", "lote 128", "sin flash", NUCLEOS)

    class Resultado(val ok: Boolean, val texto: String)

    fun correr(ctx: Context, todo: Boolean = false) {
        if (activa) return
        activa = true
        Thread {
            val r = ejecutar(ctx, todo)
            Assistant.recargarModelo()
            Assistant.avisar(r.texto)
        }.start()
    }

    private fun punto(ctx: Context) = ctx.getSharedPreferences("punto_optimizacion", Context.MODE_PRIVATE)

    /** Anota los ajustes actuales antes de una prueba larga. Devuelve false si ya había un punto anotado. */
    fun guardarPunto(ctx: Context): Boolean {
        if (punto(ctx).contains("experimento")) return false
        val (g, l) = Ajustes.leerHilos(ctx)
        punto(ctx).edit().putInt("g", g ?: 0).putInt("l", l ?: -1).putString("experimento", Experimento.actual(ctx))
            .putBoolean("fijos", Ajustes.nucleosFijos(ctx)).commit()
        return true
    }

    fun borrarPunto(ctx: Context) { punto(ctx).edit().clear().commit() }

    /** Si Android cerró la app a mitad de una prueba, repone los ajustes que había antes. */
    fun reponer(ctx: Context) {
        val p = punto(ctx)
        val experimento = p.getString("experimento", null) ?: return
        Ajustes.ponerHilos(ctx, p.getInt("g", 0).takeIf { it > 0 } to p.getInt("l", -1).takeIf { it >= 0 })
        Experimento.fijar(ctx, experimento)
        Ajustes.fijarNucleosFijos(ctx, p.getBoolean("fijos", false))
        borrarPunto(ctx)
    }

    /** BLOQUEA hasta terminar: llamar desde un hilo. */
    fun ejecutar(ctx: Context, todo: Boolean, prefijo: String = ""): Resultado {
        activa = true
        val puntoPropio = guardarPunto(ctx)
            val hilosAntes = Ajustes.leerHilos(ctx)
            val experimentoAntes = Experimento.actual(ctx)
            val fijosAntes = Ajustes.nucleosFijos(ctx)
            var aplicado = false
            var experimentoFinal = experimentoAntes
            var fijosFinal = fijosAntes
            val mensaje = try {
                Experimento.fijar(ctx, "normal")
                val medidas = mutableListOf<Velocidad.Medida>()
                val orden = listOf(2, 4, 6, 6, 4, 2)                  // ida y vuelta: compensa el calentamiento
                for ((i, n) in orden.withIndex()) {
                    Assistant.prueba = prefijo + "Optimizando ${i + 1}/${orden.size} ($n hilos)"
                    Assistant.estado("enfriando 45 s")
                    SystemClock.sleep(45_000)
                    Ajustes.ponerHilos(ctx, n to n)
                    val m = medirEnFrio(ctx, n)
                    medidas.add(m)
                }
                val r = Velocidad.elegir(medidas)
                val porDefecto = r.generar == Ensayo.GENERAR && r.leer == Ensayo.LEER
                Ajustes.ponerHilos(ctx, if (porDefecto) null to null else r.generar to r.leer)
                var extra = ""
                if (todo) {
                    val costes = mutableMapOf<String, MutableList<Double>>()
                    val rondas = CANDIDATOS + CANDIDATOS.reversed()
                    for ((i, nombre) in rondas.withIndex()) {
                        Assistant.prueba = prefijo + "Ajustes ${i + 1}/${rondas.size} ($nombre)"
                        Assistant.estado("enfriando 45 s")
                        SystemClock.sleep(45_000)
                        val experimento = if (nombre == NUCLEOS) "normal" else nombre
                        Experimento.fijar(ctx, experimento)
                        Ajustes.fijarNucleosFijos(ctx, if (nombre == NUCLEOS) true else false)
                        val m = medirEnFrio(ctx, r.generar)
                        check(Engine.experimentoActivo == experimento) { "el motor rechazó «$nombre»" }
                        costes.getOrPut(nombre) { mutableListOf() }.add(Velocidad.coste(m))
                    }
                    val ganador = Velocidad.ganador(costes.mapValues { it.value.average() }, "normal")
                    experimentoFinal = if (ganador == NUCLEOS) "normal" else ganador
                    fijosFinal = ganador == NUCLEOS
                    extra = "\nAjuste elegido: $ganador.\n" + costes.entries.joinToString("\n") { (n, l) ->
                        "%s: %.0f s por respuesta típica (estimado)".format(n, l.average() / 1000)
                    }
                }
                val antes = Config(hilosAntes, experimentoAntes, fijosAntes)
                val nueva = Config(Ajustes.leerHilos(ctx), experimentoFinal, fijosFinal)
                if (nueva != antes) {
                    // Regla: solo se queda si sigue siendo mejor tras varias peticiones seguidas, con el teléfono ya caliente
                    val costesAntes = mutableListOf<Double>()
                    val costesNueva = mutableListOf<Double>()
                    var criticoAntes = false
                    var criticoNueva = false
                    for ((i, c) in listOf(antes, nueva, nueva, antes).withIndex()) {
                        Assistant.prueba = prefijo + "Ajustes sostenidos ${i + 1}/4"
                        val (coste, critico) = sostenida(ctx, c)
                        if (c == antes) { costesAntes.add(coste); criticoAntes = criticoAntes || critico }
                        else { costesNueva.add(coste); criticoNueva = criticoNueva || critico }
                    }
                    val a = costesAntes.average()
                    val b = costesNueva.average()
                    val acepta = Velocidad.confirmaSostenido(a, b, criticoAntes, criticoNueva)
                    extra += "\nPrueba sostenida: antes %.1f s, nuevo %.1f s. ".format(a / 1000, b / 1000) +
                        if (acepta) "Se queda el ajuste nuevo." else "NO se sostiene: vuelven tus ajustes de antes."
                    if (!acepta) {
                        Ajustes.ponerHilos(ctx, hilosAntes)
                        experimentoFinal = experimentoAntes
                        fijosFinal = fijosAntes
                    }
                }
                aplicado = true
                "Optimización terminada: ${r.generar} hilos para generar y ${r.leer} para leer.\n" + Velocidad.tabla(medidas) + extra
            } catch (e: Exception) {
                "La optimización se cortó: ${e.message}. Dejé tus hilos como estaban."
            } finally {
                if (!aplicado) Ajustes.ponerHilos(ctx, hilosAntes)
                Experimento.fijar(ctx, if (aplicado) experimentoFinal else experimentoAntes)
                Ajustes.fijarNucleosFijos(ctx, if (aplicado) fijosFinal else fijosAntes)
                Assistant.prueba = ""
                if (puntoPropio) borrarPunto(ctx)
                activa = false
            }
        return Resultado(aplicado, mensaje)
    }

    private const val ESPERA_MAXIMA_MS = 30 * 60_000L

    /** Pausa hasta que el teléfono se enfríe. Solo corta si tras 30 minutos sigue en estado crítico. */
    fun esperarFrio(ctx: Context) {
        val limite = SystemClock.elapsedRealtime() + ESPERA_MAXIMA_MS
        while (Termico.nivel(ctx) >= Termico.CALIENTE && SystemClock.elapsedRealtime() < limite) {
            Assistant.estado("en pausa para enfriar: ${Termico.descripcion(ctx)}")
            SystemClock.sleep(30_000)
        }
        check(Termico.nivel(ctx) < Termico.CRITICO) { "el teléfono siguió demasiado caliente tras 30 minutos" }
    }

    /** Una medida tomada con los hilos reducidos por calor no sirve: se enfría y se repite (hasta 3 veces). */
    private fun medirEnFrio(ctx: Context, n: Int): Velocidad.Medida {
        repeat(3) {
            esperarFrio(ctx)
            val m = medir(ctx, n)
            if (!Engine.arranque.critico) return m
        }
        error("el teléfono se calienta demasiado en cada medida")
    }

    private data class Config(val hilos: Pair<Int?, Int?>, val experimento: String, val fijos: Boolean)

    /** Seis peticiones seguidas sin descanso; cuentan las tres últimas. Devuelve su coste y si llegó a estado crítico. */
    private fun sostenida(ctx: Context, c: Config): Pair<Double, Boolean> {
        Ajustes.ponerHilos(ctx, c.hilos)
        Experimento.fijar(ctx, c.experimento)
        Ajustes.fijarNucleosFijos(ctx, c.fijos)
        Assistant.estado("enfriando 2 minutos")
        SystemClock.sleep(120_000)
        esperarFrio(ctx)
        Autoprueba.esperarMotor(Diagnostico.proceso(Engine.PORT).pid)
        check(Engine.experimentoActivo == c.experimento) { "el motor rechazó «${c.experimento}»" }
        var critico = false
        val costes = (1..6).map { i ->
            Assistant.estado("petición seguida $i de 6")
            val m = pedir(0)
            if (Termico.nivel(ctx) >= Termico.CRITICO) critico = true
            Velocidad.coste(m)
        }
        return costes.takeLast(3).average() to critico
    }

    /** Reinicia el motor con los ajustes actuales y mide una lectura completa y 64 palabras generadas. */
    private fun medir(ctx: Context, n: Int): Velocidad.Medida {
        Autoprueba.esperarMotor(Diagnostico.proceso(Engine.PORT).pid)
        Assistant.estado("midiendo")
        return pedir(n)
    }

    private fun pedir(n: Int): Velocidad.Medida {
        // La marca va al principio para que nada salga de la caché y se mida la lectura completa
        Medidor.comoOrigen("optimizar-$n") {
            Chat.corto(listOf("system" to "[${System.nanoTime()}] $TEXTO", "user" to Medidor.PREGUNTAS.last().second), 64)
        }
        check(Chat.ultimoPromptN > 0 && Chat.ultimoPromptMs > 0 && Chat.ultimoGenN > 0 && Chat.ultimoGenMs > 0) {
            "el motor no devolvió sus tiempos"
        }
        return Velocidad.Medida(n, Chat.ultimoPromptMs / Chat.ultimoPromptN, Chat.ultimoGenMs / Chat.ultimoGenN)
    }

    // Texto fijo y largo para que la velocidad de lectura se mida con suficientes palabras
    private val TEXTO = "Eres un asistente que responde en español con claridad. " +
        "Ten presente que el usuario usa un teléfono, escribe con prisa y quiere respuestas útiles y ordenadas. ".repeat(8)
}

/** La elección, sin Android, para probarla en la JVM. */
object Velocidad {
    class Medida(val hilos: Int, val msPorTokenLeido: Double, val msPorTokenGenerado: Double)
    class Reparto(val generar: Int, val leer: Int)

    private const val MEJORA_MINIMA = 0.95   // solo se cambia 4/6 si otro número es al menos un 5 % más rápido

    private fun mejor(medidas: List<Medida>, base: Int, coste: (Medida) -> Double): Int {
        val medias = medidas.groupBy { it.hilos }.mapValues { (_, l) -> l.map(coste).average() }
        val ganador = medias.minByOrNull { it.value } ?: return base
        val actual = medias[base] ?: return ganador.key
        return if (ganador.value < actual * MEJORA_MINIMA) ganador.key else base
    }

    /** Milisegundos estimados de una respuesta típica: 600 tokens leídos y 150 generados. */
    fun coste(m: Medida) = 600 * m.msPorTokenLeido + 150 * m.msPorTokenGenerado

    fun ganador(costes: Map<String, Double>, base: String): String {
        val mejor = costes.minByOrNull { it.value } ?: return base
        val actual = costes[base] ?: return base
        return if (mejor.value < actual * MEJORA_MINIMA) mejor.key else base
    }

    /** Sostenido: al menos un 5 % más rápido y sin llegar a crítico donde el ajuste anterior no llegaba. */
    fun confirmaSostenido(antes: Double, nuevo: Double, criticoAntes: Boolean, criticoNuevo: Boolean) =
        nuevo < antes * MEJORA_MINIMA && !(criticoNuevo && !criticoAntes)

    fun elegir(medidas: List<Medida>) = Reparto(
        mejor(medidas, Ensayo.GENERAR) { it.msPorTokenGenerado },
        mejor(medidas, Ensayo.LEER) { it.msPorTokenLeido }
    )

    fun tabla(medidas: List<Medida>): String = medidas.groupBy { it.hilos }.toSortedMap().entries.joinToString("\n") { (n, l) ->
        "%d hilos: lee %.1f y genera %.1f tokens por segundo".format(
            n, 1000 / l.map { it.msPorTokenLeido }.average(), 1000 / l.map { it.msPorTokenGenerado }.average())
    }
}
