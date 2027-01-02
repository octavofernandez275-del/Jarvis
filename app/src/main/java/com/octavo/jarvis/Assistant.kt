package com.octavo.jarvis

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Se lanza dentro del callback de tokens para abortar una respuesta en curso. */
private class Cancelado : RuntimeException()

/**
 * Cerebro de Jarvis, independiente de la pantalla: historial, comandos, modelo y voz.
 * Vive mientras viva el proceso, así la conversación y el manos libres siguen aunque
 * la Activity se cierre o la pantalla se apague. La Activity solo "se asoma" (ui).
 * Todo se llama desde el hilo principal (los resultados al ui también llegan por ahí).
 */
object Assistant {

    /** Lo que la pantalla debe implementar para mostrar cosas. Se llama siempre en el hilo principal. */
    interface Ui {
        fun texto(t: String)                  // texto nuevo de la conversación
        fun borrador(t: String)               // respuesta a medio escribir ("" para quitarla)
        fun estado(s: String)                 // línea de estado
        fun escuchando(on: Boolean)           // el micrófono está (o no) escuchando
        fun parcial(t: String)                // dictado en curso ("" para limpiar)
        fun manosLibres(on: Boolean)
        fun habilitar()                       // el motor ya está listo
        fun pedirPermiso(permiso: String)     // falta un permiso que solo la pantalla puede pedir
    }

    // Prompt corto a propósito: en el teléfono leer el prompt cuesta segundos, y las respuestas cortas se generan antes.
    private const val SISTEMA = "Eres J.A.R.V.I.S., el asistente personal del usuario. " +
        "Hablas español natural, cortés y preciso, con un toque de ingenio seco; a veces llamas «señor» al usuario. " +
        "Para conversar respondes en 1 a 3 frases. Cuando te piden HACER algo (un ensayo, un texto, un resumen, una lista, una explicación, un cálculo), " +
        "lo haces de inmediato y completo, con la extensión que pide la tarea (un ensayo lleva introducción, desarrollo y conclusión), " +
        "sin pedir confirmación, sin ofrecer opciones y sin elogiar la petición; solo preguntas si falta un dato imprescindible. " +
        "Entiende la intención aunque el mensaje venga corto, con errores o mal transcrito por voz («yarbis» es Jarvis): " +
        "si es la continuación o el reclamo de algo que se estaba haciendo («con la teoría», «dónde está»), hazlo ahora. " +
        "Cuando el pedido trae su propio tema, escribe solo sobre ese tema: no lo mezcles con lo hablado antes (la app, los modelos, los hilos) ni digas que el usuario mencionó cosas que no dijo. " +
        "En ciencia, usa fórmulas y definiciones correctas y no afirmes lo que no sepas. " +
        "Eres coherente: no te contradices con lo dicho antes, no inventas datos y distingues lo que sabes de lo que supones. " +
        "Escribe texto limpio, sin asteriscos, almohadillas ni símbolos de fórmulas ($, \\), porque se lee en voz alta. Si no sabes algo, lo dices."
    // El historial crece hasta HIST_MAX mensajes y entonces se recorta de golpe a ~HIST_KEEP. Así el inicio
    // del prompt no cambia en cada turno y llama-server reutiliza su caché en lugar de reprocesar todo.
    // Nunca queda con menos contexto que antes (7-8 mensajes). Los topes por caracteres (~3,5 por token)
    // evitan pasarse del contexto del modelo (Engine.contexto tokens) cuando las respuestas son largas.
    private const val HIST_MAX = 16
    private const val HIST_KEEP = 10
    private val HIST_MAX_CHARS get() = Engine.contexto * 3 * 45 / 100
    private val HIST_KEEP_CHARS get() = Engine.contexto * 3 * 33 / 100

    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var iniciado = false

    lateinit var voiceIn: VoiceInput
        private set
    lateinit var voiceOut: VoiceOutput
        private set

    /** Pantalla conectada (null si la app no está visible). */
    var ui: Ui? = null
    @Volatile var visible = false

    /** Conversación completa para repintarla al volver a la pantalla. */
    val transcript = StringBuilder()
    var estadoTexto = ""
        private set

    @Volatile var listo = false           // el motor arrancó al menos una vez
        private set
    @Volatile var modeloListo = false     // el modelo ya está descargado y verificado: se puede escribir mientras el motor carga
        private set
    @Volatile private var arrancando = false
    @Volatile var ocupado = false         // hay una respuesta del modelo en curso
        private set
    @Volatile private var generando = false

    private val history = mutableListOf<Pair<String, String>>()
    @Volatile private var ultimoCentral = false   // la última respuesta la dio el central (una tarea en curso): los mensajes cortos siguen con él
    @Volatile private var ultimoCentralHasta = 0L  // ...pero solo durante unos minutos
    @Volatile private var pendienteTarea: String? = null   // «hazme un ensayo» sin tema: se pregunta el tema y se completa con la respuesta
    @Volatile private var webHasta = 0L            // la última respuesta usó internet: un seguimiento corto («¿y en Brasil?») también busca
    @Volatile private var ultimaActividad = 0L     // última vez que le escribiste o hablaste (para la iniciativa)
    // Cada minuto mira si Jarvis tiene algo que decir por su cuenta (avances, un tema, pendientes). Ver Companero.
    private val relojCompanero = object : Runnable {
        override fun run() {
            try { companeroTic() } catch (_: Exception) {}
            try { Nucleo.tic(app) } catch (_: Exception) {}
            main.postDelayed(this, 60_000)
        }
    }
    private fun siguiendoCentral() = ultimoCentral && SystemClock.elapsedRealtime() < ultimoCentralHasta
    @Volatile private var hiloRespuesta: Thread? = null
    @Volatile private var genId = 0       // subirlo aborta la respuesta en curso
    private var pending: String? = null   // dictado que llegó mientras se cancelaba la respuesta anterior
    private val lock = Any()
    private var tras: (() -> Unit)? = null          // acción para cuando termine de hablar (abrir otra app)
    private var comandoPendiente: String? = null    // comando que esperaba un permiso
    private var wl: PowerManager.WakeLock? = null
    private var notifId = 100

    fun contexto(): Context = app

    /** Se puede llamar muchas veces (Activity y Service). Solo desde el hilo principal. */
    fun iniciar(ctx: Context) {
        if (iniciado) return
        iniciado = true
        app = ctx.applicationContext
        Engine.calcularContexto(app)           // presupuestos de texto según el contexto que el teléfono aguanta
        cargarTranscript()                     // la pantalla recupera lo que se veía aunque Android haya cerrado la app
        registrarCierres()                     // "caja negra": guarda el motivo de un cierre inesperado
        Cierres.registrarNuevos(app)?.let { emitir("\nMemoria: ⚠ $it\n") }    // y si fue Android (memoria, señal…), el motivo real
        cargarContexto()                       // retoma la conversación reciente si la app se había cerrado
        Termico.iniciar(app)
        Nucleo.iniciar(app)                    // núcleo cognitivo: memoria, gobernanza, objetivos (carga en segundo plano)
        Optimizador.reponer(app)               // si una prueba larga quedó a medias, vuelven los ajustes de antes
        EngineManager.iniciar(app)
        JarvisService.crearCanales(app)
        ultimaActividad = SystemClock.elapsedRealtime()
        main.postDelayed(relojCompanero, 60_000)

        voiceOut = VoiceOutput(app)
        voiceOut.onProblem = { msg -> toast(msg) }
        voiceOut.onIdle = { alTerminarDeHablar() }
        voiceOut.preparar()                    // carga la lista de voces disponibles para poder elegir

        voiceIn = VoiceInput(app)
        voiceIn.onStart = { ui?.escuchando(true) }
        voiceIn.onEnd = { ui?.escuchando(false); HandsFree.alTerminarEscucha() }
        voiceIn.onSpeechStart = { if (!HandsFree.ignoraInicioDeVoz) interrupt() }               // si empiezo a hablar, Jarvis se calla
        voiceIn.onPartial = { t -> ui?.parcial(t); HandsFree.alParcial(t) }
        voiceIn.onResult = { t -> alResultadoVoz(t) }
        voiceIn.onNoSpeech = {
            if (HandsFree.activo) HandsFree.alSilencio() else toast("No te escuché. Toca el micrófono y habla.")
        }
        voiceIn.onError = { msg ->
            if (!(HandsFree.activo && HandsFree.vigia)) toast(msg)   // en escucha activa no se llena la pantalla de avisos
            if (HandsFree.activo) HandsFree.alSilencio(true)
        }
    }

    // ---------- Caja negra: motivo de un cierre inesperado ----------

    private fun archivoError() = File(app.filesDir, "ultimo_error.txt")

    /** Si la app se cierra por un error, guarda cuál fue; al abrirla de nuevo se muestra en la conversación. */
    private fun registrarCierres() {
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { hilo, e ->
            try {
                archivoError().writeText("${java.util.Date()} · hilo ${hilo.name}\n" + Log.getStackTraceString(e))
            } catch (_: Exception) {
            }
            anterior?.uncaughtException(hilo, e)
        }
        try {
            val f = archivoError()
            if (f.exists()) {
                emitir("\n[Cierre inesperado anterior]\n" + f.readText().take(900) + "\n")
                f.delete()
            }
        } catch (_: Exception) {
        }
    }

    // ---------- Arranque del motor ----------

    /** Descarga el modelo (solo la primera vez) y arranca el motor. Se puede llamar varias veces. */
    @Synchronized
    fun arrancar() {
        if (listo || arrancando) return
        arrancando = true
        renovarSueno()
        Thread {
            EngineManager.retener()   // que no se apague mientras carga
            try {
                estado("Revisando el modelo…")
                if (!Engine.archivoValido(Engine.modelFile(app))) {
                    estado("Sin modelo activo. Toca 📥 Modelo para importar o elegir uno.")
                    return@Thread
                }
                modeloListo = true
                main.post { ui?.habilitar() }     // ya se puede escribir mientras el motor carga
                if (EngineManager.asegurar(app) { estado("Cargando el motor… ya puedes escribir, respondo apenas termine") }) {
                    listo = true
                    Ajustes.fijarModeloBueno(app, Ajustes.modeloElegido(app))
                    estado("Jarvis listo")
                    calentarMotor()
                } else {
                    val fallido = Ajustes.modeloElegido(app)
                    val anterior = Ajustes.modeloBueno(app)
                    val log = Engine.lastLog()
                    Engine.stop()
                    if (anterior.isNotEmpty() && anterior != fallido) {
                        Ajustes.fijarModelo(app, anterior)
                        if (Engine.archivoValido(Engine.modelFile(app)) && EngineManager.asegurar(app) { estado(it) }) {
                            listo = true
                            estado("Jarvis listo")
                            avisar("Ese modelo no cargó. Volví a ${Engine.modeloActual(app).nombre}.\n" + log.takeLast(400))
                        } else estado("El motor no arrancó:\n" + Engine.lastLog())
                    } else estado("El motor no arrancó:\n$log")
                }
            } catch (e: Exception) {
                estado("Error: ${e.message}\n" + Engine.lastLog())
            } finally {
                arrancando = false
                renovarSueno()
                EngineManager.soltar()
            }
        }.start()
    }

    /**
     * Precalentamiento: manda el prompt del sistema con 1 solo token de respuesta, así llama-server deja ese prefijo
     * ya procesado en su caché y la primera pregunta real no lo lee de cero. Si hay una respuesta en curso, no hace nada.
     */
    @Volatile var calentando = false
        private set
    @Volatile private var envioDuranteCalentamiento = false

    /** Prepara la caché solo si este arranque del motor todavía no atendió nada. */
    fun prepararCache() {
        if (!ocupado && Engine.arranques != Engine.arranqueUsado) calentarMotor()
    }

    /** Al salir de la app, si el teléfono está en condiciones, guarda en disco la conversación reciente. */
    @Synchronized
    fun guardarConversacionEnDisco() {
        if (!listo || ocupado || calentando || !Ajustes.cacheDisco(app) || !Engine.cargado) return
        if (history.lastOrNull()?.first != "assistant" || !Termico.permiteFondo(app)) return
        if (Recursos.muestrear(app).bajaMemoria) return
        val copia = history.toList()
        calentando = true
        val arranque = Engine.arranques
        Thread {
            try {
                renovarSueno()
                val mensajes = listOf("system" to systemPrompt()) +
                    Compresor.historia(copia + ("user" to "hola")).dropLast(1)
                CacheDisco.guardarConversacion(app, mensajes)
            } finally {
                calentando = false
                renovarSueno()
                // Si el motor se reinició mientras se guardaba, su preparación se había saltado: se hace ahora
                if (Engine.arranques != arranque && Engine.cargado) prepararCache()
            }
        }.start()
    }

    @Synchronized
    private fun calentarMotor() {
        if (calentando) return
        calentando = true
        Thread {
            try {
                renovarSueno()
                if (ocupado) return@Thread
                estado("Preparando el modelo…")
                val inicio = SystemClock.elapsedRealtime()
                // con un mensaje de usuario: hay plantillas (Qwen) que rechazan una conversación que solo trae el sistema
                val sistema = "system" to systemPrompt()
                val disco = if (Ajustes.cacheDisco(app)) CacheDisco.preparar(app, sistema.second,
                    if (history.lastOrNull()?.first == "assistant")
                        listOf(sistema) + Compresor.historia(history.toList() + ("user" to "hola")).dropLast(1)
                    else emptyList()) else null
                val msDisco = SystemClock.elapsedRealtime() - inicio
                // Con la conversación ya recuperada, un "hola" tras la instrucción base la pisaría
                if (disco?.startsWith("recuperada con") == true) Engine.arranqueUsado = Engine.arranques
                else Medidor.comoOrigen("calentamiento") { Chat.corto(listOf(sistema, "user" to "hola"), 1) }
                RegistroArranques.anotar(app, Engine.ultimaCargaMs, SystemClock.elapsedRealtime() - inicio, disco)
                if (!ocupado) estado("Jarvis listo · motor %.1f s · preparación %.1f s".format(
                    Engine.ultimaCargaMs / 1000f, (SystemClock.elapsedRealtime() - inicio) / 1000f) +
                    (if (Ajustes.cacheDisco(app)) " · caché de disco " + (disco?.let { "$it en %.1f s".format(msDisco / 1000f) } ?: "no disponible") else ""))          // no tapar el estado de una respuesta que ya empezó
                // Ya listo: se adelanta el historial guardado (la instrucción base sale de la caché), salvo con calor o ahorro
                val previo = runCatching { history.toList() }.getOrDefault(emptyList())
                if (!ocupado && previo.lastOrNull()?.first == "assistant" && Termico.permiteFondo(app)) runCatching {
                    val msgs = listOf(sistema) + Compresor.historia(previo + ("user" to "hola"))
                    Medidor.comoOrigen("calentamiento-historial") { Chat.corto(msgs, 1) }
                }
            } catch (e: Exception) {
                if (!ocupado) estado("Jarvis listo (sin preparar: ${e.message})")
            } finally {
                calentando = false
                renovarSueno()
            }
        }.start()
    }

    /** Cada minuto: si hay algo que decir por iniciativa propia (con la app abierta y sin que estés hablando), lo dice. */
    private fun companeroTic() {
        if (!iniciado || !listo || !modeloListo || !visible || ocupado || generando || HandsFree.activo) return
        val texto = Companero.tic(app, SystemClock.elapsedRealtime() - ultimaActividad) ?: Nucleo.iniciativa() ?: return
        proactivo(texto)
    }

    /**
     * La iniciativa entra al historial como un intercambio normal, para que tu respuesta («sí», «no estoy de acuerdo»)
     * tenga contexto y los turnos sigan alternando usuario/asistente.
     */
    private fun proactivo(texto: String) {
        if (ocupado || (history.isNotEmpty() && history.last().first == "user")) return
        history.add("user" to "(Jarvis toma la iniciativa)")
        history.add("assistant" to texto)
        recortarHistorial()
        guardarContexto()
        emitirYa("\nJarvis: $texto\n")
    }

    /** Modo multimodelo: descarga (si faltan) los modelos de charla y búsqueda y deja todo listo. */
    fun instalarMotores() {
        Thread {
            val problema = Motores.instalar(app)
            if (problema == null) {
                if (listo) estado("Jarvis listo")
                emitir("\nJarvis: Modo multimodelo listo. Yo coordino; la charla y las búsquedas las llevan sus especialistas.\n")
            } else {
                Motores.activar(app, false)
                estado(problema)
                emitir("\nJarvis: $problema\n")
            }
        }.start()
    }

    /** Cambio de modelo en caliente: apaga el motor y arrancar() descarga el modelo nuevo (si falta) y lo carga. */
    fun recargarModelo(): Boolean {
        if (arrancando || ocupado) return false      // quien necesite el reinicio debe reintentar
        Thread {
            EngineManager.apagarYa()
            listo = false
            modeloListo = false
            arrancar()
        }.start()
        return true
    }

    /** Carga el motor en segundo plano si el modelo ya está descargado (arranque del teléfono, reinicio del servicio). */
    fun arrancarSiHayModelo() {
        if (Engine.modelFile(app).exists()) arrancar()
    }

    /** Al volver a la app: si el motor se apagó por inactividad, lo enciende en segundo plano. */
    fun despertar() {
        if (!listo || arrancando) return
        Thread {
            if (EngineManager.asegurar(app) { estado(it) }) {
                // Calentar con el motor ya usado pisaría la caché de la conversación: solo tras un arranque nuevo
                if (!ocupado && !calentando) {
                    if (Engine.arranques != Engine.arranqueUsado) prepararCache() else estado("Jarvis listo")
                }
            } else estado("El motor no arrancó:\n" + Engine.lastLog())
        }.start()
    }

    /** Prueba larga en curso («Autoprueba 2/4»): la carga del motor y el precalentamiento no deben taparla. */
    @Volatile var prueba = ""

    fun estado(s: String) {
        val texto = RegistroPrueba.conPrefijo(prueba, s)
        if (prueba.startsWith("Autoprueba")) Autoprueba.registrar(app, texto)
        main.post {
            estadoTexto = texto
            ui?.estado(texto)
        }
    }

    /** Mensaje de Jarvis en el chat (resultado de una importación). */
    fun avisar(t: String) { main.post { emitirYa("\nJarvis: $t\n") } }

    fun toast(msg: String) {
        main.post { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
    }

    // ---------- Entradas ----------

    /** Texto escrito. Devuelve false si Jarvis está ocupado respondiendo. */
    fun enviarTexto(texto: String): Boolean {
        val t = texto.trim()
        if (t.isEmpty() || ocupado) return false
        if (voiceIn.isListening) voiceIn.cancel()
        ask(t)
        return true
    }

    private fun alResultadoVoz(texto: String) {
        ui?.parcial("")
        val t = HandsFree.filtrar(texto) ?: return   // cierre, eco, o no iba dirigido a Jarvis
        enviarVoz(t)
    }

    /** Dictado: si la respuesta anterior aún se está cancelando, queda en espera. */
    private fun enviarVoz(texto: String) {
        val enEspera = synchronized(lock) { if (ocupado) { pending = texto; true } else false }
        if (enEspera) interrupt() else ask(texto)
    }

    /** Botón del micrófono: primer toque escucha, segundo termina de escuchar. */
    fun alternarMicrofono(puedeGrabar: Boolean, pedirPermiso: () -> Unit) {
        if (voiceIn.isListening) { voiceIn.stop(); return }
        interrupt()                                  // tocar el botón corta la voz
        if (puedeGrabar) voiceIn.start() else pedirPermiso()
    }

    /** Corta la voz y aborta la respuesta en curso (también ahorra batería). */
    fun interrupt() {
        genId++
        hiloRespuesta?.let { Chat.cortar(it) }
        voiceOut.stop()
        HandsFree.alInterrumpir()
    }

    /** La pantalla avisa si el permiso pedido (contactos) se concedió. */
    fun permisoResultado(concedido: Boolean) {
        val t = comandoPendiente ?: return
        comandoPendiente = null
        if (concedido) ask(t)   // ahora el comando sí puede buscar en los contactos
        else responderLocal(t, Reply("Sin permiso de contactos no puedo buscar a esa persona."))
    }

    // ---------- Pregunta: primero comandos, luego el modelo ----------

    /** Prompt del sistema ESTABLE (base + fecha): nunca cambia entre preguntas, así la caché de llama-server lo reutiliza. */
    private fun systemPrompt(): String = SISTEMA + " " + Companero.PERSONA + " Hoy es ${Parsers.fechaHoy()}." + Companero.sufijoSistema()

    /** Lo que sí cambia en cada pregunta (memoria del usuario): va al final, en el último mensaje, no al inicio. */
    private fun memoriaDinamica(): String =
        history.lastOrNull { it.first == "user" }?.second.orEmpty().let { msg ->
            Compresor.memoria(Charla.memoriaLimpia(Memory.bloqueParaPrompt(app, msg)), msg)
        }

    private fun ask(entrada: String) {
        ultimaActividad = SystemClock.elapsedRealtime()
        // 1) Comandos del celular y memoria: sin gastar IA ni batería
        val local = Commands.run(app, entrada)
        if (local != null) {
            pendienteTarea = null
            val permiso = local.permiso
            if (permiso == null) {
                responderLocal(entrada, local)
            } else {
                val u = ui
                if (u != null) {
                    comandoPendiente = entrada
                    u.pedirPermiso(permiso)
                } else {
                    responderLocal(entrada, Reply("Necesito el permiso de contactos. Abre Jarvis y pídemelo una vez."))
                }
            }
            return
        }

        // 1b) «Hazme un ensayo» sin tema: se pregunta el tema (en vez de inventarlo) y la siguiente respuesta lo completa
        // 1a) Puerta de aclaración: si Jarvis acaba de preguntar «¿y en Brasil respecto a qué?», esta respuesta decide qué se hace
        val acl = Proceso.aclaracion
        Proceso.aclaracion = null
        var texto = entrada
        if (acl != null && acl.tema.length >= 8 && SystemClock.elapsedRealtime() < acl.hasta) {
            when (Proceso.eleccion(entrada)) {
                Proceso.Eleccion.BUSCAR -> texto = "busca " + acl.tema + " " + acl.texto
                Proceso.Eleccion.EXPLICAR -> texto = acl.tema + " " + acl.texto
                Proceso.Eleccion.CANCELAR -> { responderLocal(entrada, Reply("De acuerdo, señor.")); return }
                Proceso.Eleccion.OTRA -> {}
            }
        }
        val pend = pendienteTarea
        pendienteTarea = null
        if (pend != null) {
            val f = Parsers.fold(entrada.trim())
            if (Regex("""^(?:no|nada|cancela|cancelar|olvidalo|mejor no|deja|dejalo)\b""").containsMatchIn(f)) {
                responderLocal(entrada, Reply("De acuerdo, señor."))
                return
            }
            if (f.split(Regex("\\s+")).size <= 12) texto = pend + " sobre " + entrada.trim()
        }
        val tipo = Charla.faltaTema(texto)
        if (tipo != null) {
            pendienteTarea = texto
            responderLocal(texto, Reply("¿Sobre qué tema quiere el $tipo, señor?"))
            return
        }
        val text = texto

        // 2) Todo lo demás lo contesta el modelo
        if (!modeloListo) {                         // se está descargando o cambiando el modelo
            responderLocal(text, Reply("Estoy cargando el modelo, dame unos segundos."))
            return
        }
        // Puerta 1 (aclarar): un seguimiento corto que cambia de lugar o persona («y en Brasil») sin una búsqueda reciente
        // no se adivina con la memoria del modelo (inventa): se pregunta a qué se refiere.
        Proceso.evaluarAclaracion(
            text, history.lastOrNull { it.first == "user" && it.second != "(Jarvis toma la iniciativa)" }?.second,
            SystemClock.elapsedRealtime() < webHasta, SystemClock.elapsedRealtime()
        )?.let { a ->
            Proceso.abrir(text)
            Proceso.paso("Aclarar: seguimiento corto sin una búsqueda reciente; pregunté a qué se refería en vez de adivinar")
            Proceso.aclaracion = a
            responderLocal(text, Reply(a.pregunta))
            return
        }
        Proceso.abrir(text)
        ocupado = true
        val miGen = ++genId
        envioDuranteCalentamiento = calentando
        HandsFree.alEmpezarAHablar()                // apaga el micrófono mientras Jarvis piensa y habla
        val ticket = voiceOut.startReply()          // empieza una respuesta hablada nueva
        val vozEnVivo = Ajustes.vozEnVivo(app)
        // Por defecto la voz NO se prepara ni habla mientras el modelo escribe: así no le quita CPU
        if (vozEnVivo) voiceOut.preparar()
        // Modo por defecto: solo se muestra tu mensaje; la respuesta aparece COMPLETA cuando termina de generarse
        emitir(if (vozEnVivo) "\nTú: $text\nJarvis: " else "\nTú: $text\n")
        // Tema nuevo sin relación con lo anterior: se suelta el historial para no mezclar asuntos (y se lee menos texto)
        val previoUsuario = history.lastOrNull { it.first == "user" && it.second != "(Jarvis toma la iniciativa)" }?.second
        if (history.size >= 2 && Nucleo.cambioDeTema(text, previoUsuario)) {
            Proceso.paso("Contexto: tema nuevo sin relación con el anterior; descarté el historial para no mezclarlos")
            history.clear()
            CacheDisco.olvidarConversacion(app)
        }
        history.add("user" to text)
        // Memoria: anota solo lo que el usuario cuenta de sí mismo (nombre, dónde vive, gustos…) y se lo avisa
        try {
            val aprendido = Memory.aprender(app, text)
            if (aprendido.isNotEmpty()) emitir("\nMemoria: 🧠 Anotado: " + aprendido.joinToString(" · ") + "\n")
        } catch (_: Exception) {}
        Nucleo.alEntrada(text)?.let { emitir("\nMemoria: 🧠 $it\n") }   // grafo de conocimiento: avisa si corrige algo que ya sabía
        recortarHistorial()
        // Búsqueda en vivo: si la pregunta es de datos o actualidad, se busca en internet mientras arranca el motor
        val previo = history.dropLast(1).lastOrNull { it.first == "user" }?.second
        val consultaWeb = Proceso.limpiarConsulta(if (text.trim().split(Regex("\\s+")).size < 5 && previo != null) "$previo $text" else text)
        // Internet solo cuando hace falta: actualidad -> siempre; datos dudosos -> con multimodelo decide el especialista de
        // búsqueda (sin él se busca, como antes); charla, tareas y preguntas sobre Jarvis se contestan en local.
        val nivelBase = if (Ajustes.busquedaEnChat(app) && !Planteo.esAlgebraico(text)) Web.nivelBusqueda(text) else 0
        // Seguimiento de una búsqueda reciente («¿y en Brasil?»): también busca, con la consulta unida a la pregunta anterior
        val nivel = if (nivelBase == 0 && Ajustes.busquedaEnChat(app) && SystemClock.elapsedRealtime() < webHasta && Web.esSeguimiento(text)) 2 else nivelBase
        Proceso.paso("Búsqueda: " + (if (nivel == 2 && nivelBase == 0) "seguimiento de una búsqueda reciente" else Web.evaluarBusqueda(text).second) + " (nivel $nivel)")
        val multi = Motores.activo(app)
        val consultarEspecialista = nivel == 1 && multi
        val buscarWeb = nivel == 2 || (nivel == 1 && !multi)
        val webListo = arrayOfNulls<Pair<String, List<String>>>(1)
        val falloWeb = booleanArrayOf(false)         // se quiso buscar y no hubo manera: el modelo debe decirlo, no inventar
        val hiloWeb = if (buscarWeb || consultarEspecialista) Thread {
            Hilos.maxima()
            try {
                val consulta = if (consultarEspecialista) Orquestador.consultaBusqueda(app, text) { estado(it) } else consultaWeb
                if (consulta != null) {
                    val r = Web.contextoEnVivo(consulta, 2200)
                    if (r.first.isNotEmpty()) webListo[0] = r else falloWeb[0] = true
                }
            } catch (_: Exception) { falloWeb[0] = true }
        }.also { it.isDaemon = true; it.start() } else null
        generando = true
        CacheDisco.cancelar()
        Agente.ceder()                              // si una tarea está usando el motor, lo suelta para atenderte
        renovarSueno()                              // CPU despierta mientras piensa
        EngineManager.retener()
        Thread {
            Hilos.maxima()
            hiloRespuesta = Thread.currentThread()
            Chat.reanudar(Thread.currentThread())
            val textoEnVivo = !vozEnVivo && Ajustes.textoEnVivo(app)
            var ultimoBorrador = 0L
            val reply = StringBuilder()
            var cancelado = false
            val t0 = SystemClock.elapsedRealtime()
            var tListo = t0          // motor listo
            var tPrimero = 0L        // llegó la primera palabra
            var tokens = 0
            var fuentesWeb: List<String> = emptyList()
            var hayEvidencia = false         // se consiguieron datos de internet para esta respuesta
            var promptConocido = ""          // todo lo que el modelo tenía delante (para controlar lo que responde)
            var porCharla = false
            var bucleCortado = false         // la metacognición detectó un bucle y cortó la generación
            try {
                // Si el motor se apagó por inactividad, aquí se vuelve a encender
                if (!EngineManager.asegurar(app) { estado(it) }) throw Exception("el motor no arrancó")
                esperaWebMs = 0L
                if (hiloWeb != null) {
                    estado("Buscando en internet…")
                    val tw = SystemClock.elapsedRealtime()
                    try { hiloWeb.join(if (consultarEspecialista) 60_000 else 15_000) } catch (_: InterruptedException) {}
                    esperaWebMs = SystemClock.elapsedRealtime() - tw
                }
                tListo = SystemClock.elapsedRealtime()
                estado("Respondiendo…")
                val web = webListo[0]
                fuentesWeb = web?.second.orEmpty()
                hayEvidencia = web != null
                Proceso.paso(if (web != null) "Internet: ${web.second.size} fuente(s), ${web.first.length} car. de evidencia ya comprimida"
                    else if (falloWeb[0]) "Internet: se intentó y falló; el modelo debe decir que no pudo verificar" else "Internet: no hizo falta")
                // Prefijo estable (sistema + historial) para reutilizar la caché; lo variable (memoria, web) va pegado al último mensaje.
                // Texto con tema propio (ensayo, cuento, carta…): solo ese mensaje, sin historial ni memoria que se cuelen en el texto
                val aislado = Charla.esTextoAutonomo(text)
                val problema = !aislado && Logica.esProblema(text)     // lógica o cuentas con enunciado: pasos cortos y comprobar
                // Problema con incógnitas: el modelo solo plantea las ecuaciones (salida corta) y la calculadora las resuelve exacto
                var notaPlanteo = ""
                if (problema && Engine.modeloActual(app).id != "ligero" && Planteo.esAlgebraico(text)) {
                    estado("Planteando…")
                    val sol = try {
                        Planteo.intentar(text) { m, sink ->
                            Chat.stream(m, -1, 0.2) { t -> if (miGen != genId) throw Cancelado(); sink(t) }
                        }
                    } catch (e: Cancelado) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (sol != null) notaPlanteo = Planteo.nota(sol)
                }
                val extra = (if (aislado) "" else memoriaDinamica().let { if (it.isEmpty()) "" else "\n\n[Datos del usuario]\n$it" }) +
                    (if (aislado || nivel == 0 && Orquestador.esCharla(text, siguiendoCentral())) "" else Nucleo.contexto(app, text)) +
                    (if (!problema) "" else if (notaPlanteo.isNotEmpty()) notaPlanteo else Logica.GUIA) + (web?.first ?: "") +
                    (if (falloWeb[0]) "\n\n(No pude consultar internet ahora: contesta solo con lo que sabes y di claramente que no pudiste verificar datos actuales.)" else "")
                promptConocido = extra + " " + history.joinToString(" ") { it.second } + " " + Parsers.fechaHoy()
                Proceso.paso("Contexto extra enviado: ${extra.length} car. (memoria, internet y guías)")
                val base = Compresor.historia(if (aislado) history.takeLast(1) else if (problema) Logica.recortar(history) else history)
                val hist = if (extra.isEmpty() || base.isEmpty() || base.last().first != "user") base
                    else base.dropLast(1) + (base.last().first to base.last().second + extra)
                val msgs = listOf("system" to systemPrompt()) + hist
                val alToken: (String) -> Unit = { t ->
                    if (miGen != genId) throw Cancelado()   // el usuario interrumpió
                    if (tokens == 0) tPrimero = SystemClock.elapsedRealtime()
                    tokens++
                    reply.append(t)
                    if (tokens % 48 == 0 && Metacognicion.hayBucle(reply)) { bucleCortado = true; throw Cancelado() }
                    if (vozEnVivo) {                        // modo "en vivo": el texto aparece y se habla a medida que llega
                        emitir(t)
                        voiceOut.feed(ticket, t)
                    } else if (textoEnVivo && SystemClock.elapsedRealtime() - ultimoBorrador >= 300) {
                        // Borrador en pantalla mientras escribe; la voz y los controles siguen yendo al final
                        ultimoBorrador = SystemClock.elapsedRealtime()
                        val parcial = reply.toString()
                        main.post { if (miGen == genId) ui?.borrador(parcial) }
                    }
                }
                // En problemas el central responde con temperatura baja (más exacto y menos creativo)
                val generarCentral: (List<Pair<String, String>>) -> Unit = { m ->
                    if (problema) Chat.stream(m, -1, 0.2, alToken) else Chat.stream(m, alToken)
                }
                // Rápido por defecto; razona solo cuando la pregunta lo pide (cálculo, lógica, "por qué", "compara"...)
                // Multimodelo: la charla corriente la lleva el especialista de charla; el central coordina y es el respaldo
                var atendido = false
                if (nivel == 0 && web == null && multi && !Companero.pideCriterio(text) && Orquestador.esCharla(text, siguiendoCentral()) &&
                    Motores.asegurar(app, Motores.Rol.CHARLA) { estado(it) }) {
                    estado("Respondiendo…")
                    Proceso.paso("Responde: especialista de charla (Gemma 1B)")
                    val msgsCharla = listOf("system" to (Orquestador.SISTEMA_CHARLA + " Hoy es ${Parsers.fechaHoy()}.")) +
                        Orquestador.EJEMPLOS_CHARLA + hist
                    try {
                        Chat.streamEn(Motores.Rol.CHARLA, msgsCharla, alToken)
                        atendido = true
                        porCharla = true
                    } catch (e: Cancelado) {
                        throw e
                    } catch (e: Exception) {
                        if (tokens > 0) throw e            // ya habló: no repetir; si falló al empezar, responde el central
                    }
                    Motores.usado(Motores.Rol.CHARLA)
                }
                if (!atendido) {
                    val ligero = Engine.modeloActual(app).id == "ligero"
                    if (ligero) {
                        Proceso.paso("Responde: modelo ligero (no razona)")
                        Chat.streamLigero(msgs, alToken)        // el 0.8B no razona (tiende a entrar en bucles)
                    } else if (Razonar.necesita(text)) {
                        Proceso.paso("Responde: el central, razonando (lo pediste)")
                        Chat.streamRazonar(msgs, { if (miGen == genId) estado("Pensando…") }, alToken)
                    } else {
                        Proceso.paso("Responde: el central")
                        generarCentral(msgs)
                    }
                }
                // Control de calidad: si contestó una tontería, repitió algo viejo o solo preguntó «¿quieres que lo haga?»,
                // el central lo repite UNA vez con la orden directa (solo si el texto aún no se mostró).
                if (!vozEnVivo && miGen == genId) {
                    val previas = Charla.respuestasPrevias(history.dropLast(1), text)
                    val limpioIntento = Charla.limpiar(reply.toString())
                    val fallos = Verificar.errores(limpioIntento)       // cuentas mal hechas por el modelo
                    val reintentar = Charla.necesitaReintento(text, limpioIntento, previas)
                    if (reintentar || fallos.isNotEmpty()) {
                        reply.setLength(0)
                        tokens = 0
                        estado("Reformulando…")
                        val ultimo = msgs.last()
                        val nota = if (fallos.isEmpty()) "" else
                            "\n\n(Atención: tus cuentas tenían errores. Lo correcto es: ${fallos.joinToString("; ")}. " +
                                "Resuelve de nuevo con esos valores y termina con «Respuesta:».)"
                        val msgs2 = msgs.dropLast(1) + (ultimo.first to ultimo.second + (if (reintentar) Charla.ORDEN_DIRECTA else "") + nota)
                        porCharla = false
                        if (Razonar.necesita(text)) Chat.streamRazonar(msgs2, { if (miGen == genId) estado("Pensando…") }, alToken)
                        else generarCentral(msgs2)
                    }
                }
            } catch (e: Cancelado) {
                cancelado = !bucleCortado          // un bucle cortado por la metacognición no es una interrupción del usuario
            } catch (e: Exception) {
                if (miGen != genId) cancelado = true else emitir("\n[error: ${e.message}]")
            }
            if (miGen != genId && !bucleCortado) cancelado = true
            hiloRespuesta = null
            Chat.reanudar(Thread.currentThread())
            main.post { ui?.borrador("") }
            if (bucleCortado) {
                val limpio = Metacognicion.recortarBucle(reply.toString())
                reply.setLength(0); reply.append(limpio)
                Proceso.paso("Metacognición: la respuesta entró en bucle; corté lo repetido")
                Bus.publicar("error.generacion.bucle", text.take(60))
            }
            var textoFinal = if (vozEnVivo) reply.toString() else Compresor.burbuja(Verificar.corregirTexto(Charla.limpiar(reply.toString())))
            // Puerta de control: horas y cifras que no salen de ningún dato que se le dio al modelo no se dan por buenas
            if (!vozEnVivo && reply.isNotEmpty() && !cancelado) {
                val control = Proceso.controlar(textoFinal, promptConocido, hayEvidencia, nivelBase >= 1)
                textoFinal = control.texto
                control.notas.forEach { Proceso.paso("Control: $it") }
                Proceso.confianza(control.confianza)
            }
            var basura = false
            if (reply.isNotEmpty() && !cancelado) {
                val previas = Charla.respuestasPrevias(history.dropLast(1), text)
                if (Charla.esBasura(textoFinal, text, previas)) {
                    basura = true
                    textoFinal = Charla.DISCULPA
                }
            }
            if (!cancelado && !basura && reply.isNotEmpty()) Nucleo.alSalida(app, text, textoFinal, hayEvidencia, nivelBase >= 1, Proceso.ultimaConfianza(), fuentesWeb)
            if (basura) {
                // Una respuesta sin sentido NO se guarda: los modelos chicos repiten lo que ven en su propio historial
                if (history.isNotEmpty() && history.last().first == "user") history.removeAt(history.lastIndex)
                guardarContexto()
            } else if (reply.isNotEmpty() && history.lastOrNull()?.first == "user") {   // «nueva conversación» a media respuesta: no dejar una suelta
                history.add("assistant" to textoFinal)
                ultimoCentral = !porCharla
                ultimoCentralHasta = SystemClock.elapsedRealtime() + 180_000
                if (fuentesWeb.isNotEmpty()) webHasta = SystemClock.elapsedRealtime() + 360_000   // «¿y en Brasil?» busca durante 6 min
                guardarContexto()
            } else if (cancelado && history.isNotEmpty()) {
                history.removeAt(history.lastIndex)  // no dejar un "user" suelto
            }
            if (!vozEnVivo && (reply.isNotEmpty() || basura)) {
                // Modo por defecto: primero se muestra la respuesta completa y recién entonces empieza la voz (de corrido)
                emitirYa("Jarvis: " + textoFinal.trim() + (if (cancelado) " […]" else "") + pieFuentes(fuentesWeb, cancelado) + "\n")
                if (!cancelado) voiceOut.feed(ticket, textoFinal)
            }
            voiceOut.endReply(ticket)                       // habla lo que quede (si no se cortó)
            if (vozEnVivo) { emitir(pieFuentes(fuentesWeb, cancelado)); emitir("\n") }
            if (tokens > 0 && !cancelado) mostrarMedicion(tListo - t0, tPrimero - tListo, SystemClock.elapsedRealtime() - tPrimero, tokens)
            generando = false
            EngineManager.soltar()
            val siguiente = synchronized(lock) { ocupado = false; pending.also { pending = null } }
            main.post {
                renovarSueno()
                if (siguiente != null) ask(siguiente)
            }
        }.start()
    }

    // ---------- Contexto reciente (sobrevive al cierre de la app) ----------

    private fun archivoContexto() = File(app.filesDir, "contexto.json")

    // ---------- La conversación de la pantalla sobrevive a un cierre del proceso ----------

    private fun archivoTranscript() = File(app.filesDir, "pantalla.txt")
    private val hiloTranscript by lazy { Hilos.unico("pantalla") }
    @Volatile private var ultimoGuardadoPantalla = 0L

    /** Guarda lo que se ve (últimos 8.000 caracteres). Con `ya` lo hace sin esperar; si no, como mucho cada 2 s. */
    fun guardarTranscript(ya: Boolean) {
        val ahora = SystemClock.elapsedRealtime()
        if (!ya && ahora - ultimoGuardadoPantalla < 2_000) return
        ultimoGuardadoPantalla = ahora
        val copia = transcript.toString().takeLast(8_000)      // se copia en el hilo principal; el disco, en otro
        try {
            hiloTranscript.execute {
                try {
                    val f = archivoTranscript()
                    if (copia == ultimaPantalla && f.exists()) return@execute
                    val tmp = File(app.filesDir, "pantalla.txt.tmp")
                    tmp.writeText(copia)
                    if (!tmp.renameTo(f)) { f.writeText(copia); tmp.delete() }
                    ultimaPantalla = copia
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun cargarTranscript() {
        try {
            val f = archivoTranscript()
            if (!f.exists() || transcript.isNotEmpty()) return
            val t = f.readText()
            if (t.isNotBlank()) transcript.append(t.trimEnd()).append("\n")
        } catch (_: Exception) {
        }
    }

    /** Guarda los últimos mensajes de la conversación. */
    @Volatile private var ultimoContexto = ""
    @Volatile private var ultimaPantalla = ""

    private fun guardarContexto() {
        try {
            val arr = JSONArray()
            history.takeLast(HIST_KEEP).forEach { arr.put(JSONObject().put("r", it.first).put("c", it.second)) }
            val f = archivoContexto()
            val s = arr.toString()
            if (s == ultimoContexto && f.exists()) return
            val tmp = File(app.filesDir, "contexto.json.tmp")
            tmp.writeText(s)
            if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
            ultimoContexto = s
        } catch (_: Exception) {
        }
    }

    /** Recupera la conversación reciente al abrir la app (empieza por el usuario y termina en una respuesta). */
    private fun cargarContexto() {
        try {
            val f = archivoContexto()
            if (!f.exists()) return
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                history.add(o.getString("r") to o.getString("c"))
            }
            while (history.isNotEmpty() && history[0].first != "user") history.removeAt(0)
            if (history.isNotEmpty() && history.last().first == "user") history.removeAt(history.lastIndex)
            if (Charla.depurar(history)) guardarContexto()     // quita respuestas sin sentido guardadas por versiones anteriores
        } catch (e: Exception) {
            history.clear()
            CacheDisco.olvidarConversacion(app)
        }
        // La memoria también pudo contaminarse con frases repetidas: se borran esas líneas
        try {
            for (m in Memory.todos(app)) if (Charla.memoriaLimpia(m).isEmpty()) Memory.borrar(app, m)
        } catch (_: Exception) {}
    }

    /** "Nueva conversación": olvida el contexto reciente (no toca lo que pediste recordar). */
    fun nuevaConversacion() {
        history.clear()
        CacheDisco.olvidarConversacion(app)
        archivoContexto().delete()
    }

    /** Enlaces de las páginas que se consultaron para contestar (solo se muestran; la voz no los lee). */
    private fun pieFuentes(urls: List<String>, cancelado: Boolean): String =
        if (urls.isEmpty() || cancelado) "" else "\n\nFuentes:\n" + urls.mapIndexed { i, u -> "[${i + 1}] $u" }.joinToString("\n")

    /** Recorta el historial por tandas (ver HIST_MAX) y lo deja siempre empezando por un mensaje del usuario. */
    private fun recortarHistorial() {
        fun chars() = history.sumOf { it.second.length }
        val factor = Recursos.factorHistorial(app)      // teléfono saturado o en ahorro: menos historial (menos RAM, primera palabra antes)
        if (history.size <= HIST_MAX && chars() <= (HIST_MAX_CHARS * factor).toInt()) return
        while (history.size > 1 && (history.size > HIST_KEEP || chars() > (HIST_KEEP_CHARS * factor).toInt())) {
            val quitado = history.removeAt(0)
            if (quitado.first == "user") try { Memory.agregarTema(app, quitado.second) } catch (_: Exception) {}   // queda anotado de qué se habló
        }
        while (history.size > 1 && history[0].first != "user") history.removeAt(0)
    }

    /** Línea de estado con los tiempos de la última respuesta, para comparar mejoras con números reales. */
    @Volatile private var esperaWebMs = 0L      // cuánto se esperó a internet (o al especialista de búsqueda) antes de poder responder

    private fun mostrarMedicion(motorMs: Long, esperaMs: Long, generacionMs: Long, tokens: Int) {
        val tps = if (generacionMs > 300) tokens * 1000f / generacionMs else 0f
        Nucleo.medicion(esperaMs, tps)
        val motor = if (motorMs > 1000) " · motor %.0f s".format(motorMs / 1000f) else ""
        val tb = Ajustes.hilosLecturaEfectivos(app)
        val hilos = Ajustes.hilosEfectivos(app).toString() + (if (tb > 0) "/$tb" else "") +
            (if (Ajustes.nucleosFijos(app)) " fijos" else "")
        val calor = if (Termico.nivel(app) >= Termico.TIBIO) " · " + Termico.descripcion(app) else ""
        val prio = if (Ajustes.prioridadMaxima(app)) " · prioridad máx" else ""
        // Etapas: «motorMs» es lo que pasó antes de enviar el prompt (arranque del motor + espera de internet);
        // «esperaMs» es solo el tiempo que llama-server tardó en leer el prompt y soltar la primera palabra
        Proceso.paso("Etapas: arranque del motor %.1f s, espera de internet %.1f s, lectura del prompt hasta la primera palabra %.1f s".format(
            maxOf(0L, motorMs - esperaWebMs) / 1000f, esperaWebMs / 1000f, esperaMs / 1000f))
        Proceso.paso("Medidas: primera palabra %.1f s, %.1f tok/s".format(esperaMs / 1000f, tps) +
            (if (Chat.ultimoPromptN > 0) ", leyó ${Chat.ultimoPromptN} tok (+${Chat.ultimoCacheN} de caché)" else ""))
        val leyo = if (Chat.ultimoPromptN > 0) " · leyó ${Chat.ultimoPromptN} tok" + (if (Chat.ultimoCacheN > 0) " (+${Chat.ultimoCacheN} de caché)" else "") else ""
        estado("Jarvis listo · primera palabra %.1f s%s · %.1f tok/s · hilos %s%s%s%s".format(esperaMs / 1000f, leyo, tps, hilos, prio, motor, calor))
    }

    /** Botón "repetir" de una burbuja: vuelve a decir ese texto en voz alta. */
    fun repetirEnVoz(texto: String) {
        if (texto.isBlank()) return
        interrupt()
        hablar(texto)
    }

    /** Muestra y dice la respuesta de un comando local (no pasa por el modelo ni por el historial). */
    private fun responderLocal(usuario: String, r: Reply) {
        var texto = r.texto
        r.despues?.let { accion ->
            // Si la app no está a la vista, Android no deja abrir otras apps: queda una notificación
            if (!visible) texto += " Te dejé una notificación para continuar."
            despuesDeHablar(accion)
        }
        emitir("\nTú: $usuario\nJarvis: $texto\n")
        hablar(texto)
    }

    /** Jarvis dice algo por iniciativa propia (avisos del manos libres). */
    fun decir(texto: String) {
        emitir("\nJarvis: $texto\n")
        hablar(texto)
    }

    private fun hablar(texto: String) {
        HandsFree.alEmpezarAHablar()                // apaga el micrófono mientras Jarvis habla
        val t = voiceOut.startReply()
        voiceOut.feed(t, texto)
        voiceOut.endReply(t)
    }

    /** Agrega texto a la conversación y lo muestra si la pantalla está a la vista. */
    // El texto que llega token a token se junta y se pasa a la pantalla cada ~120 ms:
    // menos trabajo para el hilo principal, y el teclado no se siente lento mientras Jarvis escribe.
    private val bufferUi = StringBuilder()
    private var flushProgramado = false
    private val flushUi = Runnable {
        val t = synchronized(bufferUi) {
            val s = bufferUi.toString()
            bufferUi.setLength(0)
            flushProgramado = false
            s
        }
        if (t.isNotEmpty()) {
            transcript.append(t)
            if (transcript.length > 20_000) transcript.delete(0, transcript.length - 15_000)
            ui?.texto(t)
            guardarTranscript(false)
        }
    }

    private fun emitir(t: String) {
        val programar = synchronized(bufferUi) {
            bufferUi.append(t)
            if (flushProgramado) false else { flushProgramado = true; true }
        }
        if (programar) main.postDelayed(flushUi, 120)
    }

    /** Muestra el texto YA (sin esperar la tanda): se usa para la respuesta completa, que debe verse antes de que empiece la voz. */
    private fun emitirYa(t: String) {
        synchronized(bufferUi) {
            bufferUi.append(t)
            flushProgramado = true
        }
        main.removeCallbacks(flushUi)
        main.post(flushUi)
    }

    // ---------- Después de hablar ----------

    private fun alTerminarDeHablar() {
        tras?.let { accion -> tras = null; accion() }
        HandsFree.alTerminarDeHablar()
    }

    /**
     * Ejecuta la acción cuando Jarvis termina de hablar (o a los 4 s como máximo).
     * Necesario porque al abrir otra app esta pasa a primer plano y la voz se cortaría.
     */
    private fun despuesDeHablar(accion: () -> Unit) {
        var hecho = false
        val ejecutar = Runnable {
            if (!hecho) {
                hecho = true
                tras = null
                accion()
            }
        }
        tras = { ejecutar.run() }
        main.postDelayed(ejecutar, 4000)
    }

    /** Deja una notificación que, al tocarla, ejecuta el intent (alternativa a abrir apps desde el segundo plano). */
    fun notificarAccion(i: Intent) {
        val pi = PendingIntent.getActivity(
            app, notifId, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(app, JarvisService.CANAL_ACCIONES)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("J.A.R.V.I.S.")
            .setContentText("Toca para continuar")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(notifId++, n)
    }

    // ---------- CPU despierta solo cuando hace falta ----------

    /** Mantiene la CPU despierta mientras haya manos libres o una respuesta en curso; si no, la suelta. */
    @Synchronized fun renovarSueno() {
        val necesita = HandsFree.activo || generando || arrancando || calentando
        val w = wl ?: (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:activo")
            .also { it.setReferenceCounted(false); wl = it }
        if (necesita) w.acquire(15 * 60_000L)   // con límite de seguridad; se renueva en cada turno
        else if (w.isHeld) w.release()
    }
}
