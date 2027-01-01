package com.octavo.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL

/**
 * Ciclo de vida del motor (llama-server) para cuidar la RAM y la batería.
 * El motor se puede apagar (y con él el servicio en primer plano) y se vuelve a encender cuando hace falta.
 * Por defecto NO se apaga nunca (el arranque en frío tarda ~30 s): el modelo ocupa memoria de archivo que
 * Android recupera sola cuando hace falta. Se puede cambiar con el comando "apaga el motor tras N minutos".
 * Si Android avisa que falta memoria de verdad, JarvisService llama a liberarPorMemoria().
 *
 * "Usar" el motor = retener() ... soltar(). Lo retienen: la pantalla visible,
 * una respuesta en curso y el modo manos libres.
 */
object EngineManager {

    private val main = Handler(Looper.getMainLooper())
    private val lockUso = Any()        // contador de usos (nunca se bloquea mucho)
    private val lockArranque = Any()   // arrancar el motor (puede tardar; va aparte del contador)
    private var appCtx: Context? = null
    private var usos = 0

    private val apagar = Runnable {
        val c = appCtx
        val enUso = synchronized(lockUso) { usos > 0 }
        // Revalidar la preferencia evita que un apagado antiguo sobreviva a «mantener activo».
        val minutos = c?.let { Ajustes.minutosInactivo(it) } ?: 0
        if (!enUso && minutos > 0) {
            Engine.stop()
            c?.let { JarvisService.detener(it) }
            Assistant.estado("Motor en reposo. Se enciende solo cuando le hables.")
        }
    }

    private var limpio = false

    @Synchronized
    private fun limpiarUnaVez() {
        if (limpio) return
        Engine.matarHuerfanos()
        limpio = true
    }

    fun iniciar(ctx: Context) {
        appCtx = ctx.applicationContext
        Engine.alMorir = { recuperar() }
        Thread { limpiarUnaVez() }.start()   // restos de una ejecución anterior (RAM y puerto ocupados)
    }

    private val limite = LimiteRecuperacion()
    @Volatile private var liberado = false

    /** El motor se cayó: se levanta ya si estás usando Jarvis y el teléfono puede; si no, lo hará tu próxima pregunta. */
    private fun recuperar() {
        val c = appCtx ?: return
        Thread.sleep(2_000)                 // deja que Android termine de devolver la memoria
        val ram = Recursos.muestrear(c)
        if (!Assistant.listo || !(Assistant.visible || HandsFree.activo)) return
        if (ram.bajaMemoria || Termico.nivel(c) >= Termico.CRITICO) return
        if (!limite.permitir(android.os.SystemClock.elapsedRealtime())) return
        if (asegurar(c)) Assistant.prepararCache()
    }

    fun estadoMotor() = EstadoMotor.de(Engine.vivo(), Engine.cargado, Engine.arranqueUsado == Engine.arranques,
        Assistant.ocupado, liberado)

    /** Alguien necesita el motor: cancela el apagado programado. */
    fun retener() {
        synchronized(lockUso) { usos++ }
        main.removeCallbacks(apagar)
    }

    /** Ya no lo necesita: si nadie más lo usa, se apagará tras unos minutos. */
    fun soltar() {
        val libre = synchronized(lockUso) {
            if (usos > 0) usos--
            usos == 0
        }
        val min = appCtx?.let { Ajustes.minutosInactivo(it) } ?: 0
        main.removeCallbacks(apagar)
        if (libre && min > 0) main.postDelayed(apagar, min * 60_000L)
    }

    @Volatile private var vigilando = false

    /** Tras liberar por falta de memoria, el vigilante no recarga el modelo hasta esta hora. */
    @Volatile private var pausaVigilanteHasta = 0L
    private const val PAUSA_MEMORIA_MS = 5 * 60_000L

    /**
     * Lo llama el servicio cada minuto: si el motor murió (por ejemplo, Android lo cerró) y debe estar siempre listo,
     * lo levanta en segundo plano para que la próxima pregunta no espere.
     */
    private var ocultoDesde = 0L              // solo lo toca el vigilante (hilo principal)

    fun vigilar(ctx: Context) {
        // Android 14+ ya no avisa en los niveles críticos de onTrimMemory: se mide aquí, cada minuto
        val ram = Recursos.muestrear(ctx)
        val aLaVista = Assistant.visible
        val ahora = android.os.SystemClock.elapsedRealtime()
        if (aLaVista || HandsFree.activo) ocultoDesde = 0L else if (ocultoDesde == 0L) ocultoDesde = ahora
        if (ocultoDesde != 0L && !Assistant.ocupado && !Autoprueba.activa && !Optimizador.activa && ahora >= pausaVigilanteHasta) {
            val siempreListo = ctx.getSharedPreferences("jarvis", Context.MODE_PRIVATE).contains("idle_min") && Ajustes.minutosInactivo(ctx) == 0
            if (PoliticaFondo.liberar(ram.ramTotalMb, ram.ramLibreMb, ram.bajaMemoria, ahora - ocultoDesde, siempreListo)) {
                liberarPorMemoria()
                return
            }
        }
        if (!PoliticaFondo.puedeCargar(ram.ramTotalMb, ram.bajaMemoria, aLaVista, HandsFree.activo)) return
        if (Ajustes.minutosInactivo(ctx) != 0) return   // el usuario eligió apagarlo por inactividad
        if (!Assistant.listo || Assistant.ocupado || vigilando) return
        if (android.os.SystemClock.elapsedRealtime() < pausaVigilanteHasta) return
        if (Termico.nivel(ctx) >= Termico.CRITICO) return   // con el teléfono muy caliente no se levanta el motor en segundo plano
        vigilando = true
        Thread {
            try {
                if (asegurar(ctx) && Termico.permiteFondo(ctx)) Assistant.prepararCache()
            } finally {
                vigilando = false
            }
        }.start()
    }

    /** Aplica un ajuste que necesita reiniciar el servidor: lo reinicia YA en segundo plano, así la próxima pregunta no espera. */
    fun reiniciarYa(ctx: Context) {
        apagarYa()
        Thread {
            if (asegurar(ctx) { Assistant.estado("Reiniciando el motor con tu ajuste…") }) {
                Assistant.estado("Jarvis listo")
                Assistant.prepararCache()
            }
        }.start()
    }

    /** Android avisa que falta memoria de verdad: si nadie usa el motor, se libera para que no cierren la app entera. */
    fun liberarPorMemoria() {
        main.post {
            val enUso = synchronized(lockUso) { usos > 0 }
            if (!enUso) {
                pausaVigilanteHasta = android.os.SystemClock.elapsedRealtime() + PAUSA_MEMORIA_MS
                Motores.detenerTodos()
                Engine.stop()
                liberado = true
                // OJO: NO se detiene el servicio. Sin servicio en primer plano el proceso pierde su prioridad y Android lo cierra
                // entero (conversación incluida). El motor se vuelve a levantar solo en la siguiente pregunta (asegurar).
                Assistant.estado("Poca memoria: liberé el motor. Se enciende solo cuando le hables.")
                Bus.publicar("motor.liberado", "poca memoria")
            }
        }
    }

    /** Apaga el motor ya (botón Detener de la notificación). */
    fun apagarYa() {
        main.removeCallbacks(apagar)
        Motores.detenerTodos()
        Engine.stop()
    }

    /** ¿El servidor ya responde? */
    private fun saludable(): Boolean {
        val c = try {
            URL("http://127.0.0.1:${Engine.PORT}/health").openConnection() as HttpURLConnection
        } catch (_: Exception) { return false }
        return try {
            c.connectTimeout = 800
            c.readTimeout = 800
            c.responseCode == 200
        } catch (_: Exception) {
            false
        } finally {
            c.disconnect()
        }
    }

    /**
     * Deja el motor listo (lo arranca si estaba apagado o murió). BLOQUEA: llamar desde un hilo.
     * Si el puerto aún estaba ocupado por el proceso anterior, reintenta una vez.
     */
    fun asegurar(ctx: Context, estado: (String) -> Unit = {}): Boolean {
        return synchronized(lockArranque) {
            val c = ctx.applicationContext
            appCtx = c
            limpiarUnaVez()      // nunca dar por bueno un motor huérfano que se va a cerrar
            if (saludable()) return@synchronized true
            var listo = false
            for (intento in 1..2) {
                estado(if (intento == 1) "Despertando el motor…" else "Reintentando el motor…")
                if (intento == 2) {
                    Engine.stop()
                    Thread.sleep(500)
                    Engine.marcarSiArgumentoRechazado()   // si falló por una opción opcional, el reintento va en modo básico
                }
                liberado = false
                Engine.start(c)
                if (Engine.waitReady()) { listo = true; break }
            }
            listo
        }
    }
}
