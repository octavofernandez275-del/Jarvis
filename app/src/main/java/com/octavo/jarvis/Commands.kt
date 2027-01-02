package com.octavo.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import java.util.Calendar

/**
 * Respuesta de un comando local.
 * - texto: lo que Jarvis muestra y dice.
 * - permiso: si no es null, falta ese permiso; hay que pedirlo y repetir el comando.
 * - despues: acción que abre otra app; se ejecuta DESPUÉS de hablar (al salir de la app se corta la voz).
 */
class Reply(val texto: String, val permiso: String? = null, val despues: (() -> Unit)? = null)

/**
 * Comandos del celular y memoria. Se resuelven con reglas simples (sin IA):
 * es instantáneo, no gasta batería y no falla como un modelo de 2B.
 * Si el texto no es un comando, run() devuelve null y la pregunta va al modelo.
 * Usa solo Context (no Activity): el bloque 4 podrá llamarlo desde un servicio.
 */
object Commands {
    private var esperandoBorrado = false
    private var linternaOn = false
    private var camaraId: String? = null

    // ---------- Reglas (se aplican al texto sin tildes y en minúsculas) ----------

    private val rxPrefijo = Regex("""^(?:(?:oye|ok|hey|hola|che|buenas)[,\s]+)?(?:jarvis|yarbis|yarvis|jarbis|jarvi|llarvis|yervis|jarves|charvis|yarvi)[,:\s]*|^por favor[,\s]*|^(?:me\s+)?(?:puedes|podrias|podes)\s+""")
    private val rxSufijo = Regex("""[,\s]+por favor$""")
    private val rxSi = Regex("""^(?:si|sii|claro|confirmo|dale|borralo|adelante)\b""")
    private val rxNo = Regex("""^(?:no|cancela|cancelar|mejor no|deja)\b""")

    private val rxAyuda = Regex(
        """^(?:(?:muy bien|bueno|bien|ok|dale|a ver|entonces)[,\s]+)*(?:(?:explicame|dime|decime|cuentame|contame|y)\s+)?""" +
            """(?:que|en que) (?:puedes|sabes|podes) (?:hacer|ayudarme)(?: ahora| aqui| en este modo| en este momento| con este modelo)?$|""" +
            """^(?:ayuda|comandos|que comandos (?:tienes|hay))$"""
    )
    private val rxQuienEres = Regex("""^(?:(?:y |bueno |a ver )?(?:quien|que) eres|como te llamas|presentate)$""")
    private val rxMultiEstado = Regex("""^(?:(?:estado|como esta|esta activo|esta activado) )?(?:del |de |el )?(?:modo )?(?:multimodelo|multi modelo)(?: activo| activado| esta activo)?$""")

    private val rxNueva = Regex("""^(?:nueva conversacion|empecemos de nuevo|empezar de nuevo|reinicia la conversacion|olvida la conversacion|borra la conversacion|olvidemos la conversacion)$""")

    // Rendimiento del motor (para probar qué configuración es más rápida)
    private val rxHilos = Regex("""^(?:usa |pon |ajusta )?(?:los )?hilos(?: de cpu)?(?: a| en)? (\d{1,2})$|^(?:usa |pon )?(\d{1,2}) hilos(?: de cpu)?$""")
    private val rxHilosLectura = Regex("""^(?:usa |pon |ajusta )?hilos de lectura(?: a| en)? (\d{1,2}|igual)$""")
    private val rxMemoriaAuto = Regex("""^(?:(activa|enciende|prende) (?:el )?aprendizaje(?: automatico| solo)?|(desactiva|apaga) (?:el )?aprendizaje(?: automatico| solo)?|(aprende|no aprendas) (?:cosas )?solo)$""")
    private val rxRespaldo = Regex("""^(?:respalda|respaldar|exporta|exportar|guarda una copia de|haz (?:un )?respaldo de) (?:la |mi |tu )?memoria$""")
    private val rxRestaura = Regex("""^(?:restaura|restaurar|importa|importar|recupera) (?:la |mi |tu )?memoria(?: desde el portapapeles)?$""")
    private val rxModeloCambiar = Regex("""^(?:usa|pon|cambia a|cambia al|activa|quiero)(?: el)? modelo (pequeno|ligero|mediano|grande|actual|imp-[a-z0-9-]+)$""")
    private val rxModeloInfo = Regex("""^(?:que|cual) modelo (?:usas|tienes|estas usando)$|^(?:lista|dime|muestra)(?: los| mis)? modelos$|^que modelos (?:hay|tienes|puedo usar)$""")
    private val rxBoxeo = Regex("""^(?:abre|abrir|inicia|iniciar|pon|juega|jugar|quiero jugar|vamos a jugar)(?: al| el| a| un)?(?: juego de)? (?:boxeo|box|jarvis boxeo|jarvis boxing)$|^(?:boxeo|jarvis boxeo)$""")
    private val rxContexto = Regex("""^(?:usa |pon |ajusta )?(?:el )?contexto(?: a| en| de)? (\d{4,6}|automatico|auto)$|^(?:cuanto|que) contexto (?:usas|tienes)$""")
    private val rxLote = Regex("""^(?:usa |pon |ajusta )?lote(?: de lectura)?(?: a| en)? (\d{3,4}|auto)$""")
    private val rxFlash = Regex("""^(?:usa |pon |ajusta )?flash(?: attention)?(?: a| en)? (on|off|auto|si|no|activado|desactivado)$""")
    private val rxHilosPregunta = Regex(
        """^(?:(?:y |dime |decime |a ver )?(?:cuantos|que) hilos (?:usas|estas usando|tienes|tenes)""" +
            """(?: ahora| actualmente| ahora mismo| en este momento| en este modo)?|hilos actuales|cuantos hilos)$"""
    )

    private val rxVozCambiar = Regex("""^(?:cambia|cambiar|cambiame)(?: de)?(?: la)? voz$""")
    private val rxVozNumero = Regex("""^(?:usa |pon )?(?:la )?voz (?:numero )?(\d{1,2})$""")
    private val rxVozLista = Regex("""^(?:lista|dime|muestra)(?: las| mis)? voces$|^que voces (?:tienes|hay)$""")
    private val rxVozRapida = Regex("""^(?:habla|hablas|lee) mas rapido$""")
    private val rxVozLenta = Regex("""^(?:habla|hablas|lee) mas lento$""")
    private val rxVozGrave = Regex("""^voz mas grave$""")
    private val rxVozAguda = Regex("""^voz mas aguda$""")
    private val rxVozJarvis = Regex("""^voz (?:de |estilo |tipo )?(?:jarvis|mayordomo|robot|asistente)$|^(?:habla|suena|ponte) como jarvis$""")
    private val rxVozNormal = Regex("""^voz normal$""")
    private val rxVozAjustes = Regex("""^(?:abre |abrir )?ajustes de (?:la )?voz$""")
    private val rxAnimacionNo = Regex("""^(?:apaga|desactiva|quita) (?:la )?animacion(?: del reactor)?$""")
    private val rxAnimacionSi = Regex("""^(?:enciende|prende|activa|pon) (?:la )?animacion(?: del reactor)?$""")
    private val rxTareaAgregar = Regex("""^(?:agrega|agregar|anade|anadir|crea|crear|apunta|anota)(?: una| otra)? tarea(?: de| para| que|:)? ?(.+)$""")
    private val rxTareaLista = Regex("""^(?:que tareas tengo|mis tareas|lista(?: de)?(?: mis)? tareas|tareas pendientes|que tengo pendiente)$""")
    private val rxTareaAbrir = Regex("""^(?:abre|abrir|muestrame|mostrar|ve a)(?: las| mis)? tareas$""")
    private val rxTareaHacer = Regex("""^(?:haz|hace|ejecuta|ejecutar|realiza|hazme)(?: la)? tarea (?:numero )?(\d{1,2})$""")
    private val rxTareaSugerir = Regex("""^(?:sugiere|sugiereme|sugerime)(?: me)?(?: algunas)? tareas(?: utiles)?$""")
    private val rxPiloto = Regex("""^(activa|enciende|prende|desactiva|apaga) (?:el )?piloto automatico$""")
    private val rxDebate = Regex("""^(?:debatamos|debate|discutamos|discute|debatimos) (?:conmigo )?(?:sobre|de|acerca de) (.+)$""")
    private val rxContraria = Regex("""^(?:llevame la contraria|llevame la contra|ponte critico|se critico|modo debate|modo critico|discute conmigo|debate conmigo)$""")
    private val rxFinDebate = Regex("""^(?:terminemos el debate|termina el debate|fin del debate|basta de debate|deja de llevarme la contraria|sin debate)$""")
    private val rxCompanero = Regex("""^(activa|enciende|prende|desactiva|apaga) (?:el |la )?(?:modo )?(?:compa(?:ñ|n)ero|iniciativa|conversacion espontanea|proactividad)$""")
    private val rxTraza = Regex("""^(?:por que (?:respondiste|dijiste|contestaste) (?:eso|asi)|como llegaste a (?:eso|esa respuesta)|como decidiste|muestrame tu razonamiento|que pensaste|explica tu respuesta|traza)$""")
    private val rxTema = Regex("""^(?:propon(?:me)? (?:un )?tema|de que hablamos|dime algo interesante|sorprendeme|cuentame algo interesante|inicia una conversacion)$""")
    private val rxAvances = Regex("""^(?:como vamos|avances|que avanzaste|que has hecho|en que vas|dime los avances|informe de avances|muestrame los avances|que tal vas)$""")
    private val rxMulti = Regex("""^(activa|enciende|prende|desactiva|apaga) (?:el )?(?:modo )?(?:multimodelo|multi modelo|varios modelos|modelos multiples)$""")
    private val rxBusquedaChat = Regex("""^(activa|enciende|prende|desactiva|apaga) (?:la )?busqueda (?:en|por|de) (?:internet|la web|linea|red)$""")
    private val rxCuriosidad = Regex("""^(activa|enciende|prende|desactiva|apaga) (?:la )?curiosidad$""")
    private val rxVozFinal = Regex("""^(?:voz al final|(?:habla|lee|di|dictalo) (?:todo )?(?:al terminar|al final|despues de escribir|despues de responder))$""")
    private val rxVozVivo = Regex("""^(?:voz en vivo|(?:habla|lee|di|dictalo) (?:mientras (?:escribes|respondes|generas)|en vivo))$""")

    private val rxArranqueSi = Regex("""^(?:arranca|carga|prende)(?: el motor)? al (?:encender|prender)(?: el (?:celular|telefono))?$""")
    private val rxArranqueNo = Regex("""^no (?:arranques|cargues|prendas)(?: el motor)? al (?:encender|prender)(?: el (?:celular|telefono))?$""")
    private val rxMotorSiempre = Regex("""^(?:manten(?: el motor)? (?:encendido|prendido|activo)|manten el motor|no apagues(?: el motor)?|motor siempre encendido)$""")
    private val rxMotorTiempo = Regex("""^(?:apaga|apagar) el motor (?:tras|despues de|a los|en) (\d{1,3}) (?:minutos?|min)$""")

    private val rxPrioridadMaxima = Regex("""^(?:usa |pon )?prioridad (?:maxima|alta)$""")
    private val rxPrioridadBaja = Regex("""^(?:usa |pon )?prioridad baja$""")
    private val rxPrioridadNormal = Regex("""^(?:usa |pon )?prioridad normal$""")
    private val rxNucleosRapidos = Regex("""^(?:usa |pon |fija )?(?:los )?nucleos rapidos$""")
    private val rxNucleosTodos = Regex("""^(?:usa |pon )?(?:todos los nucleos|nucleos libres|sin fijar nucleos)$""")

    // Modos de rendimiento y temperatura
    private val rxModoAhorro = Regex("""^(?:usa |pon |activa )?modo ahorro(?: de energia)?$""")
    private val rxModoEquilibrado = Regex("""^(?:usa |pon |activa )?modo (?:equilibrado|automatico)$""")
    private val rxModoRendimiento = Regex("""^(?:usa |pon |activa )?modo (?:rendimiento|maximo|potencia)$""")
    private val rxTemperatura = Regex("""^(?:estado termico|temperatura del (?:telefono|celular|movil)|como esta (?:el|la) (?:telefono|celular|temperatura del telefono))$""")

    // Memoria
    private val rxRecuerda = Regex("""^(?:recuerda|recorda|acuerdate|anota|memoriza|guarda)(?: en tu memoria)?(?: que)?\s+(.+)$""")
    private val rxListar = Regex("""^(?:que (?:recuerdas|sabes|tienes anotado|tienes en tu memoria)(?: de mi| sobre mi)?|que sabes de mi|dime lo que (?:recuerdas|sabes)(?: de mi)?|muestra(?:me)? tu memoria|lee tu memoria)$""")
    private val rxBorrarTodo = Regex("""^(?:borra|elimina|olvida|vacia|limpia)\s+(?:toda tu memoria|todo lo que (?:sabes|recuerdas)(?: de mi)?|todo|tu memoria|la memoria|todos los datos)$""")
    private val rxOlvida = Regex("""^(?:olvida|olvidate de|borra de tu memoria|elimina de tu memoria|quita de tu memoria)\s+(?:(?:que|lo de|lo que|lo)\s+)?(.+)$""")

    // Hora, fecha, batería
    private val rxHora = Regex("""^(?:(?:dime|decime|me dices|me puedes decir|me podrias decir) )?(?:la hora|que hora(?: es| son| tienes)?(?: ahora)?|cual es la hora)(?: actual)?$""")
    private val rxFecha = Regex("""^(?:(?:dime|decime|me dices) )?(?:que dia es(?: hoy)?|que fecha es(?: hoy)?|la fecha|cual es la fecha(?: de hoy)?|que dia estamos|a cuanto estamos|en que dia estamos)$""")
    private val rxHoraEn = Regex("""^(?:(?:dime|decime|me dices|me puedes decir) )?(?:la hora|que hora(?: es| son)?)(?: ahora| actual)? (?:en|de) (?:la |el |los |las )?(.+)$""")
    private val rxSaludo = Regex("""^(?:(?:oye|ok|hey|ey) )?(?:hola|holi|buenas|buen dia|buenos dias|buenas tardes|buenas noches|hey|ey)(?:[, ]+(?:jarvis|señor|senor))?$""")
    private val rxGracias = Regex("""^(?:(?:muchas|mil) )?gracias(?:[, ]+(?:jarvis|señor|senor))?$""")
    private val rxLlamado = Regex("""^(?:(?:oye|ok|hey) )?jarvis$""")
    private val rxBateria = Regex("""^(?:cuanta |que |cual es la |como esta la |dime la |dime el nivel de |nivel de |estado de la )?(?:bateria|carga)(?: me queda| tengo| tiene el celular| queda| tiene)?(?: de bateria)?$""")

    // Linterna, volumen, música
    private val rxLinterna = Regex("""^(?:(enciende|prende|activa|pon|apaga|desactiva|quita)(?: la)? )?(?:linterna|luz del (?:celular|telefono|movil)|flash)$""")
    private val rxVolSet = Regex("""^(?:(?:pon|pone|ajusta|sube|baja|subi|bajale|subele)(?: el)? )?volumen (?:al|a|en) (\d{1,3}|maximo|minimo|medio|mitad)(?: ?%| por ciento)?$""")
    private val rxVolSube = Regex("""^(?:(?:sube|subir|aumenta|subele|subi)(?: un poco| mucho)?(?: el| al)? (?:volumen|sonido)(?: un poco| mucho)?|mas volumen|mas fuerte|volumen mas alto)$""")
    private val rxVolBaja = Regex("""^(?:(?:baja|bajar|reduce|bajale|disminuye)(?: un poco| mucho)?(?: el| al)? (?:volumen|sonido)(?: un poco| mucho)?|menos volumen|mas bajo|volumen mas bajo)$""")
    private val rxMute = Regex("""^(?:silencia|silenciar|mutea|mutear|quita el sonido|pon en silencio)(?: el| al| la)?(?: celular| telefono| volumen| sonido| musica)?$""")
    private val rxUnmute = Regex("""^(?:(?:activa|pon|restaura|reactiva)(?: el)? (?:sonido|volumen)|quita el silencio|quita el mute|desmutea)$""")
    private val rxPausa = Regex("""^(?:pausa|pausar|deten|detener|para|frena)(?: la| el)? (?:musica|cancion|reproduccion|audio|video)$|^(?:pausa|pausar)$""")
    private val rxPlay = Regex("""^(?:reanuda|reanudar|continua|continuar|reproduce|pon|dale play a)(?: la| el)? (?:musica|cancion|reproduccion)$|^(?:play|reanuda|reanudar)$""")
    private val rxSig = Regex("""^(?:siguiente|proxima)(?: cancion| pista| tema)?$|^(?:pon|pasa a|salta a|cambia a) la (?:siguiente|proxima)(?: cancion| pista| tema)?$|^(?:pasa|salta|cambia) (?:la |de )?(?:cancion|pista|tema)$""")
    private val rxAnt = Regex("""^(?:anterior|cancion anterior)$|^(?:pon|vuelve a|regresa a) la (?:anterior|cancion anterior)$|^(?:vuelve|regresa) a la cancion anterior$""")

    // Temporizador y alarma
    private val rxTemp = Regex("""^(?:(?:pon|pone|ponme|programa|crea|configura|activa|inicia|empieza)(?: un| una| el| la)? )?(?:temporizador|timer|cronometro|cuenta regresiva|alarma)(?: de| por| para| en| dentro de)? (.+)$|^(?:avisame|despiertame)(?: en| dentro de) (.+)$""")
    private val rxTempSinDato = Regex("""^(?:(?:pon|pone|ponme|programa|crea|configura|activa|inicia|empieza)(?: un| el)? )?(?:temporizador|timer)$""")
    private val rxAlarma = Regex("""^(?:(?:pon|pone|ponme|programa|crea|configura|activa)(?: una| la| otra)? alarma|despiertame)(.*)$""")

    // Llamar, ajustes, mapas, búsqueda, abrir apps
    private val rxLlamar = Regex("""^(?:llama|llamar|llamale|marca|telefonea)(?: a| al| a la)?\s+(.+)$""")
    private val rxAjustes = Regex("""^(abre|abri|abrir|ve a|ir a|enciende|prende|activa|apaga|desactiva|configura)(?: los| las| el| la)? ?(ajustes|configuracion|configuraciones|wifi|wi fi|bluetooth)$""")
    private val rxRuta = Regex("""^(?:llevame a|como llego a|como llegar a|navega a|navegar a|ruta a|ruta hacia|dame la ruta a|indicame como llegar a)\s+(.+)$""")
    private val rxBuscar = Regex("""^(?:busca|buscar|googlea|investiga)(?: en (?:internet|google|la web))?(?: sobre| acerca de| de)?\s+(.+)$""")
    private val rxAbrir = Regex("""^(?:abre|abri|abrir|abreme|lanza|inicia|ejecuta|ve a|anda a|entra a|entra en)\s+(?:(?:la|el|los|las)\s+)?(?:(?:aplicacion|app)\s+)?(?:de\s+)?(.+)$""")

    private val alias = mapOf(
        "mapas" to "maps", "camara" to "camera", "calculadora" to "calculator", "calendario" to "calendar",
        "reloj" to "clock", "contactos" to "contacts", "telefono" to "phone", "mensajes" to "messages",
        "galeria" to "gallery", "fotos" to "photos", "ajustes" to "settings", "configuracion" to "settings",
        "navegador" to "chrome", "correo" to "gmail", "musica" to "music", "tienda" to "play store"
    )

    // ---------- Punto de entrada ----------

    /** Devuelve la respuesta si el texto era un comando; null si debe contestar el modelo. */
    fun run(ctx: Context, texto: String): Reply? {
        return try {
            interpretar(ctx, texto)
        } catch (e: Exception) {
            Reply("No pude hacerlo: ${e.message}")
        }
    }

    private fun interpretar(ctx: Context, texto: String): Reply? {
        var orig = texto.trim().trim('¿', '¡', ' ', '.', '!', '?', ',')
        var f = Parsers.fold(orig)
        saludoRapido(f)?.let { return it }          // "hola jarvis", "gracias": respuesta al instante, sin gastar el modelo
        // Quitar "Jarvis,", "por favor", "puedes"… (orig y f tienen siempre el mismo largo)
        repeat(3) {
            val m = rxPrefijo.find(f)
            if (m != null && m.value.isNotEmpty()) {
                orig = orig.substring(m.value.length)
                f = f.substring(m.value.length)
            }
        }
        rxSufijo.find(f)?.let {
            orig = orig.substring(0, it.range.first)
            f = f.substring(0, it.range.first)
        }
        orig = orig.trim()
        f = f.trim()
        if (f.isEmpty()) return null
        if (f == "activa texto en vivo" || f == "desactiva texto en vivo") {
            val on = f.startsWith("activa")
            Ajustes.fijarTextoEnVivo(ctx, on)
            return Reply(if (on) "Verás la respuesta mientras la escribo." else "Mostraré la respuesta cuando esté completa.")
        }
        // Durante una prueba larga no se cambia ni se mide nada más
        if ((Autoprueba.activa || Optimizador.activa) && listOf("benchmark", "comparativo", "experimento", "optimizar", "usa ", "pon ",
                "ajusta ", "hilos de", "modo ", "prioridad", "nucleos", "activa la cache", "desactiva la cache", "activa el modo", "desactiva el modo").any { f.startsWith(it) })
            return Reply("Hay una prueba en marcha. Espera a que termine.")
        if (Optimizador.activa && f == "autoprueba") return Reply("Estoy optimizando la velocidad. Espera a que termine.")

        if (f == "benchmark") return Reply("Empiezo la prueba: 6 preguntas, 2 pasadas. Tarda varios minutos; no me escribas hasta que avise.", despues = { Medidor.banco(ctx.applicationContext) })
        Regex("""^experimento (.+)$""").find(f)?.let { m ->
            val nombre = m.groupValues[1]
            if (nombre !in Experimento.OPCIONES) return Reply("Experimentos: " + Experimento.OPCIONES.keys.joinToString(", ") + ".")
            if (Assistant.ocupado || Assistant.calentando) return Reply("Espera a «Jarvis listo» y repítelo.")
            Experimento.fijar(ctx, nombre)
            return Reply("Experimento «$nombre». Reinicio el motor.", despues = { Assistant.recargarModelo() })
        }
        if (f == "comparativo") return Reply("Comparo normal, poll 0 y sin repack. Puede tardar 20 a 60 minutos: deja la pantalla encendida y no me escribas.", despues = { Comparativo.correr(ctx.applicationContext) })
        if (f == "optimizar velocidad") {
            if (Optimizador.activa || Autoprueba.activa || Assistant.ocupado || Assistant.calentando) return Reply("Espera a «Jarvis listo» y repítelo.")
            return Reply("Mido 2, 4 y 6 hilos y dejo el más rápido. Tarda bastante: deja la app abierta, la pantalla encendida y no me escribas.", despues = { Optimizador.correr(ctx.applicationContext) })
        }
        if (f == "optimizar todo") {
            if (Optimizador.activa || Autoprueba.activa || Assistant.ocupado || Assistant.calentando) return Reply("Espera a «Jarvis listo» y repítelo.")
            return Reply("Pruebo hilos y ajustes del motor, y dejo los más rápidos. Puede pasar de 40 minutos: deja la pantalla encendida y no me escribas.", despues = { Optimizador.correr(ctx.applicationContext, true) })
        }
        if (f == "ver autoprueba") return Reply(Autoprueba.verRegistro(ctx))
        if (f == "autoprueba") {
            if (Autoprueba.activa) return Reply("La autoprueba ya está en marcha. Escribe «ver autoprueba».")
            Autoprueba.recibida(ctx.applicationContext)
            return Reply("Hago todas las pruebas y optimizo solo, con un único informe al final. Puede tardar más de una hora: deja la app abierta y no me escribas. Para ver el avance, «ver autoprueba».", despues = { Autoprueba.correr(ctx.applicationContext) })
        }
        if (f == "ver motor") return Reply(Diagnostico.motor(Experimento.actual(ctx)))
        if (f == "benchmark hilos") return Reply("Comparo 4/6 contra 6/6 dos veces cada uno. Tarda unos 15 minutos; deja la app abierta y no me escribas.", despues = { Medidor.bancoHilos(ctx.applicationContext) })
        if (f == "exportar mediciones") return Reply("Abro el menú para compartir las mediciones.", despues = { Medidor.compartir(ctx.applicationContext) })

        Regex("""^(?:borra|elimina)(?: el)? modelo (\S+)$""").find(f)?.let { m ->
            val antes = Ajustes.modeloElegido(ctx)
            val texto = Importador.borrar(ctx, m.groupValues[1])
            return Reply(texto, despues = if (Ajustes.modeloElegido(ctx) != antes) ({ Assistant.recargarModelo() }) else null)
        }

        if (esperandoBorrado) {
            esperandoBorrado = false
            if (rxSi.containsMatchIn(f)) {
                Memory.borrarTodo(ctx)
                return Reply("Listo, borré toda mi memoria.")
            }
            if (rxNo.containsMatchIn(f)) return Reply("Está bien, no borro nada.")
            // Otra cosa: se trata como una orden normal
        }

        return ayuda(f)
            ?: conversacion(f)
            ?: rendimiento(ctx, f)
            ?: vozModo(ctx, f)
            ?: voz(ctx, f)
            ?: animacion(ctx, f)
            ?: motorModo(ctx, f)
            ?: nucleos(ctx, f)
            ?: modos(ctx, f)
            ?: Nucleo.comando(ctx, orig, f)
            ?: tareas(ctx, orig, f)
            ?: memoria(ctx, orig, f)
            ?: Calculo.resolver(f)?.let { Reply(it) }
            ?: Solver.resolver(f)?.let { Reply(it) }
            ?: horaFecha(f)
            ?: bateria(ctx, f)
            ?: linterna(ctx, f)
            ?: volumen(ctx, f)
            ?: musica(ctx, f)
            ?: temporizador(ctx, f)
            ?: alarma(ctx, f)
            ?: llamar(ctx, orig, f)
            ?: ajustes(ctx, f)
            ?: ruta(ctx, orig, f)
            ?: buscar(ctx, orig, f)
            ?: abrirApp(ctx, f)
    }

    // ---------- Ayuda ----------

    private fun ayuda(f: String): Reply? {
        if (rxQuienEres.matches(f)) {
            return Reply("Soy J.A.R.V.I.S., su asistente personal. Funciono en su teléfono y busco en internet solo cuando hace falta.")
        }
        if (!rxAyuda.matches(f)) return null
        return Reply(
            "Puedo conversar, redactar textos como ensayos o resúmenes, explicar y calcular. " +
                "Puedo abrir apps, llamar a tus contactos, poner alarmas y temporizadores, " +
                "controlar el volumen, la música y la linterna, decirte la hora, la fecha y la batería, " +
                "buscar en internet, llevarte a un lugar y recordar cosas que me pidas."
        )
    }

    // ---------- Rendimiento ----------

    private const val AVISO_MAX_HILOS = "Elige entre 1 y %d hilos: dejo 2 núcleos libres para que el teléfono no se sature."
    private const val AVISO_REINICIO = "Reinicio el motor ahora; en unos 30 segundos estará listo."

    private fun rendimiento(ctx: Context, f: String): Reply? {
        if (rxHilosPregunta.matches(f)) {
            val tb = Ajustes.hilosLecturaEfectivos(ctx)
            return Reply(
                "Uso ${Ajustes.hilosEfectivos(ctx)} hilos para generar y " +
                    (if (tb > 0) "$tb" else "los mismos") + " para leer el texto."
            )
        }
        rxHilosLectura.find(f)?.let { m ->
            val v = m.groupValues[1]
            val n = if (v == "igual") 0 else v.toInt()
            if (v != "igual" && n !in 1..Ajustes.maxHilos()) return Reply(AVISO_MAX_HILOS.format(Ajustes.maxHilos()))
            Ajustes.fijarHilosLectura(ctx, n)
            EngineManager.reiniciarYa(ctx)
            return Reply(
                (if (n == 0) "Listo: leeré el texto con los mismos hilos." else "Listo: $n hilos para leer el texto.") +
                    " $AVISO_REINICIO"
            )
        }
        rxLote.find(f)?.let { m ->
            val v = m.groupValues[1]
            val n = if (v == "auto") 0 else v.toInt()
            if (n != 0 && n !in 128..4096) return Reply("Elige un lote entre 128 y 4096 (por ejemplo 512, 1024 o 2048), o «lote auto».")
            Ajustes.fijarLote(ctx, n)
            EngineManager.reiniciarYa(ctx)
            return Reply((if (n == 0) "Listo: lote automático." else "Listo: lote de lectura $n.") + " $AVISO_REINICIO")
        }
        if (f == "activa el enfriamiento" || f == "desactiva el enfriamiento") {
            val on = f.startsWith("activa")
            Ajustes.fijarEnfriamiento(ctx, on)
            Engine.reforzarPrioridad()
            return Reply("Listo: enfriamiento ${if (on) "activado" else "desactivado"}.")
        }
        if (f == "estado del enfriamiento") return Reply("Enfriamiento ${when {
            !Ajustes.enfriamiento(ctx) -> "desactivado"
            Ajustes.nucleosFijos(ctx) -> "en pausa: tienes núcleos fijos activados"
            !Enfriamiento.disponible -> "no disponible: Android no dejó mover el motor"
            Enfriamiento.activo -> "actuando: motor en los núcleos eficientes"
            else -> "en espera"
        }}. ${Termico.descripcion(ctx)}.")
        if (f == "informe de rendimiento") return Reply(InformeRendimiento.resumir(
            runCatching { java.io.File(ctx.filesDir, "mediciones_v5.csv").readLines() }.getOrDefault(emptyList())))
        if (f == "activa el modo almacenamiento" || f == "desactiva el modo almacenamiento") {
            if (Assistant.ocupado || Assistant.calentando) return Reply("Espera a «Jarvis listo» y repítelo.")
            val on = f.startsWith("activa")
            Experimento.fijar(ctx, if (on) AlmacenPrimero.EXPERIMENTO else "normal")
            if (on) Ajustes.fijarCacheDisco(ctx, true)
            return Reply("Modo almacenamiento ${if (on) "activado: menos RAM propia, pero leeré más despacio" else "desactivado"}. Reinicio el motor.",
                despues = { Assistant.recargarModelo() })
        }
        if (f == "estado del modo almacenamiento") return Reply(AlmacenPrimero.informe(ctx))
        if (f == "comparar modos") return Reply(InformeRendimiento.compararModos(
            runCatching { java.io.File(ctx.filesDir, "mediciones_v5.csv").readLines() }.getOrDefault(emptyList())))
        if (f == "informe de almacenamiento") return Reply(AlmacenCore.informe(ctx))
        if (f == "informe de arranques") return Reply(RegistroArranques.informe(ctx))
        if (f == "estado del motor") return Reply("Motor: ${EngineManager.estadoMotor().texto}.")
        if (f == "activa la cache en disco" || f == "desactiva la cache en disco") {
            val on = f.startsWith("activa")
            Ajustes.fijarCacheDisco(ctx, on)
            if (on) CacheDisco.reintentar(ctx) else CacheDisco.borrar(ctx)
            EngineManager.reiniciarYa(ctx)
            return Reply("Listo: caché en disco ${if (on) "activada" else "desactivada y borrada"}. $AVISO_REINICIO")
        }
        rxFlash.find(f)?.let { m ->
            val v = when (m.groupValues[1]) { "on", "si", "activado" -> "on"; "off", "no", "desactivado" -> "off"; else -> "auto" }
            Ajustes.fijarFlash(ctx, v)
            EngineManager.reiniciarYa(ctx)
            return Reply("Listo: flash attention en $v. $AVISO_REINICIO")
        }
        val m = rxHilos.find(f) ?: return null
        val n = m.groupValues[1].ifEmpty { m.groupValues[2] }.toInt()
        if (n !in 1..Ajustes.maxHilos()) return Reply(AVISO_MAX_HILOS.format(Ajustes.maxHilos()))
        Ajustes.fijarHilos(ctx, n)
        EngineManager.reiniciarYa(ctx)
        return Reply("Listo: ahora uso $n hilos. $AVISO_REINICIO")
    }

    // ---------- Modos de rendimiento ----------

    /**
     * Tres perfiles listos para usar (todos reinician el motor):
     *  - ahorro: solo los núcleos rápidos escriben la respuesta; el teléfono se mantiene fresco.
     *  - equilibrado (por defecto): reparto automático según el procesador y se reduce solo si hay calor.
     *  - rendimiento: el reparto de antes (todos los núcleos menos 2) para generar y leer.
     */
    private fun modos(ctx: Context, f: String): Reply? {
        if (rxTemperatura.matches(f)) {
            val per = Cpu.perfil()
            return Reply(
                "Ahora mismo: " + Termico.descripcion(ctx) + ". Tengo ${per.total} núcleos (${per.grandes} rápidos); " +
                    "escribo con ${Ajustes.hilosEfectivos(ctx)} hilos."
            )
        }
        if (rxModoAhorro.matches(f)) {
            val per = Cpu.perfil()
            val gen = maxOf(1, if (per.grandes in 1 until per.total) per.grandes else per.generacion / 2)
            Ajustes.fijarHilos(ctx, gen)
            Ajustes.fijarHilosLectura(ctx, maxOf(gen, per.lectura - 2))
            EngineManager.reiniciarYa(ctx)
            return Reply("Modo ahorro: $gen hilos para escribir y ${Ajustes.hilosLecturaEfectivos(ctx)} para leer. $AVISO_REINICIO")
        }
        if (rxModoEquilibrado.matches(f)) {
            Ajustes.hilosAutomaticos(ctx)
            EngineManager.reiniciarYa(ctx)
            return Reply(
                "Modo equilibrado: ${Ajustes.hilosEfectivos(ctx)} hilos para escribir y " +
                    "${Ajustes.hilosLecturaEfectivos(ctx)} para leer, y bajo el ritmo si el teléfono se calienta. $AVISO_REINICIO"
            )
        }
        if (rxModoRendimiento.matches(f)) {
            val n = Ajustes.maxHilos()
            Ajustes.fijarHilos(ctx, n)
            Ajustes.fijarHilosLectura(ctx, n)
            EngineManager.reiniciarYa(ctx)
            return Reply("Modo rendimiento: $n hilos para escribir y leer. Responde lo más rápido que da el teléfono, pero se calienta más. $AVISO_REINICIO")
        }
        return null
    }

    // ---------- Núcleos del procesador ----------

    private fun nucleos(ctx: Context, f: String): Reply? {
        if (rxPrioridadMaxima.matches(f)) {
            Ajustes.fijarPrioridadMaxima(ctx, true)
            EngineManager.reiniciarYa(ctx)
            return Reply("Listo: el modelo y la respuesta trabajan con prioridad máxima (es lo normal en Jarvis). $AVISO_REINICIO")
        }
        if (rxPrioridadBaja.matches(f)) {
            Ajustes.fijarPrioridadMaxima(ctx, false)
            Ajustes.fijarPrioridadBaja(ctx, true)
            EngineManager.reiniciarYa(ctx)
            return Reply("Listo: el modelo trabaja con prioridad baja, así la pantalla y el teclado van fluidos. $AVISO_REINICIO")
        }
        if (rxPrioridadNormal.matches(f)) {
            Ajustes.fijarPrioridadMaxima(ctx, false)
            Ajustes.fijarPrioridadBaja(ctx, false)
            EngineManager.reiniciarYa(ctx)
            return Reply("Listo: el modelo trabaja con prioridad normal. Puede ser más rápido, pero el teclado se puede sentir lento. $AVISO_REINICIO")
        }
        if (rxNucleosRapidos.matches(f)) {
            val c = Cpu.rapidos() ?: return Reply("No pude distinguir los núcleos rápidos de este teléfono.")
            Ajustes.fijarHilos(ctx, minOf(c.cantidad, Ajustes.maxHilos()))
            Ajustes.fijarNucleosFijos(ctx, true)
            EngineManager.reiniciarYa(ctx)
            return Reply("Detecté ${c.cantidad} núcleos rápidos de ${c.total}. Uso solo esos. $AVISO_REINICIO")
        }
        if (rxNucleosTodos.matches(f)) {
            Ajustes.fijarNucleosFijos(ctx, false)
            EngineManager.reiniciarYa(ctx)
            return Reply("Listo: Android reparte los hilos entre todos los núcleos como quiera. $AVISO_REINICIO")
        }
        return null
    }

    // ---------- Cuándo se apaga el motor ----------

    private fun motorModo(ctx: Context, f: String): Reply? {
        if (rxArranqueSi.matches(f)) {
            Ajustes.fijarArrancarAlEncender(ctx, true)
            return Reply("Listo: cargaré el motor solo cuando enciendas el teléfono, para que ya esté listo.")
        }
        if (rxArranqueNo.matches(f)) {
            Ajustes.fijarArrancarAlEncender(ctx, false)
            return Reply("Listo: no cargaré el motor al encender el teléfono.")
        }
        if (rxMotorSiempre.matches(f)) {
            Ajustes.fijarMinutosInactivo(ctx, 0)
            return Reply("Listo: mantendré el motor encendido para responder al instante. Si Android necesita memoria, lo libero solo.")
        }
        val m = rxMotorTiempo.find(f) ?: return null
        val n = m.groupValues[1].toInt()
        if (n !in 1..240) return Reply("Elige entre 1 y 240 minutos.")
        Ajustes.fijarMinutosInactivo(ctx, n)
        return Reply("Listo: apagaré el motor tras $n minutos sin uso. Después, la primera respuesta tarda más.")
    }

    // ---------- La voz: elegir voz, velocidad y tono ----------

    private const val SIN_VOCES = "Todavía no cargué las voces. Espera unos segundos y pregúntame de nuevo."

    private fun voz(ctx: Context, f: String): Reply? {
        val v = Assistant.voiceOut
        if (rxVozLista.matches(f)) {
            val l = v.listaVoces()
            if (l.isEmpty()) return Reply(SIN_VOCES)
            val actual = v.indiceVozActual()
            return Reply(
                "Tengo ${l.size} voces en español:\n" +
                    l.mapIndexed { i, e -> "- ${i + 1}: $e" + if (i == actual) " (la actual)" else "" }.joinToString("\n")
            )
        }
        if (rxVozCambiar.matches(f)) {
            val l = v.listaVoces()
            if (l.isEmpty()) return Reply(SIN_VOCES)
            if (l.size == 1) return Reply("Solo tengo una voz en español instalada. Di ajustes de voz para instalar otras.")
            val i = (v.indiceVozActual() + 1) % l.size
            v.elegirVoz(i)
            return Reply("Listo: ahora hablo con la voz ${i + 1}, ${l[i]}. Si no te gusta, di cambia la voz.")
        }
        rxVozNumero.find(f)?.let { m ->
            val l = v.listaVoces()
            if (l.isEmpty()) return Reply(SIN_VOCES)
            val n = m.groupValues[1].toInt()
            if (n !in 1..l.size) return Reply("Elige un número entre 1 y ${l.size}.")
            v.elegirVoz(n - 1)
            return Reply("Listo: ahora hablo con la voz $n, ${l[n - 1]}.")
        }
        if (rxVozRapida.matches(f)) {
            Ajustes.fijarVelocidadVoz(ctx, (Ajustes.velocidadVoz(ctx) + 0.15f).coerceAtMost(2.0f))
            v.ajustarVoz()
            return Reply("Listo: hablo más rápido.")
        }
        if (rxVozLenta.matches(f)) {
            Ajustes.fijarVelocidadVoz(ctx, (Ajustes.velocidadVoz(ctx) - 0.15f).coerceAtLeast(0.5f))
            v.ajustarVoz()
            return Reply("Listo: hablo más lento.")
        }
        if (rxVozGrave.matches(f)) {
            Ajustes.fijarTonoVoz(ctx, (Ajustes.tonoVoz(ctx) - 0.1f).coerceAtLeast(0.5f))
            v.ajustarVoz()
            return Reply("Listo: mi voz es más grave.")
        }
        if (rxVozAguda.matches(f)) {
            Ajustes.fijarTonoVoz(ctx, (Ajustes.tonoVoz(ctx) + 0.1f).coerceAtMost(1.5f))
            v.ajustarVoz()
            return Reply("Listo: mi voz es más aguda.")
        }
        if (rxVozJarvis.matches(f)) return Reply(v.vozJarvis())
        if (rxVozNormal.matches(f)) {
            Ajustes.fijarVelocidadVoz(ctx, 1.0f)
            Ajustes.fijarTonoVoz(ctx, 1.0f)
            v.ajustarVoz()
            return Reply("Listo: velocidad y tono normales.")
        }
        if (rxVozAjustes.matches(f)) {
            return Reply(
                "Abriendo los ajustes de voz del teléfono, donde puedes instalar otras voces.",
                despues = { lanzar(ctx, Intent("com.android.settings.TTS_SETTINGS")) }
            )
        }
        return null
    }

    // ---------- Tareas: anotar, listar, pedirle a Jarvis que las haga ----------

    private fun tareas(ctx: Context, orig: String, f: String): Reply? {
        rxTareaAgregar.find(f)?.let { m ->
            val titulo = orig.substring(m.groups[1]!!.range.first).trim()
            if (titulo.isEmpty()) return Reply("¿Qué tarea quieres que anote?")
            val t = Tareas.agregar(ctx, titulo)
            val numero = Tareas.abiertas(ctx).indexOfFirst { it.id == t.id } + 1
            return Reply("Anotada: ${titulo.trimEnd('.')}. Si quieres que la haga yo, di haz la tarea $numero.")
        }
        if (rxTareaLista.matches(f)) {
            val l = Tareas.abiertas(ctx)
            if (l.isEmpty()) return Reply("No tienes tareas pendientes.")
            return Reply(
                "Tienes ${l.size} tareas pendientes:\n" +
                    l.take(6).mapIndexed { i, t -> "- ${i + 1}: ${t.titulo.trimEnd('.')}" }.joinToString("\n") +
                    if (l.size > 6) "\n…y ${l.size - 6} más." else ""
            )
        }
        if (rxTareaAbrir.matches(f)) {
            return Reply("Abriendo tus tareas.", despues = { lanzar(ctx, Intent(ctx, TareasActivity::class.java)) })
        }
        rxTareaHacer.find(f)?.let { m ->
            val n = m.groupValues[1].toInt()
            val t = Tareas.abiertas(ctx).getOrNull(n - 1) ?: return Reply("No encuentro la tarea $n.")
            Agente.ejecutar(ctx, t.id)
            return Reply("Me pongo con la tarea $n: ${t.titulo.trimEnd('.')}. Te aviso cuando termine.")
        }
        if (rxTareaSugerir.matches(f)) {
            Agente.sugerirAhora(ctx)
            return Reply("Reviso tus pendientes y te propongo tareas nuevas. Míralas en la pantalla de tareas.")
        }
        rxPiloto.find(f)?.let { m ->
            val on = m.groupValues[1] in setOf("activa", "enciende", "prende")
            Ajustes.fijarPiloto(ctx, on)
            return Reply(
                if (on) "Piloto automático activado: haré solo tus tareas pendientes cuando haya batería y no estés hablando conmigo."
                else "Piloto automático desactivado."
            )
        }
        rxMemoriaAuto.find(f)?.let { m ->
            val on = m.groupValues[1].isNotEmpty() || m.groupValues[3] == "aprende"
            Ajustes.fijarMemoriaAuto(ctx, on)
            return Reply(if (on) "Aprendizaje activado: anotaré solo lo que me cuentes de ti, como tu nombre, dónde vives o tus gustos."
                else "Aprendizaje desactivado: solo anotaré lo que me pidas con «recuerda que…».")
        }
        if (rxBoxeo.matches(f)) return Boxeo.abrir(ctx)
        if (rxModeloInfo.matches(f)) {
            val act = Engine.modeloActual(ctx)
            val ram = "%.1f".format(Engine.ramGb(ctx))
            return Reply("Uso: ${act.nombre}. Tu teléfono tiene $ram GB de RAM.\n" +
                "Toca 📥 Modelo para importar, elegir o borrar modelos.")
        }
        rxModeloCambiar.find(f)?.let { m ->
            var clave = m.groupValues[1]
            if (clave == "actual") return Reply("Uso ${Engine.modeloActual(ctx).nombre}.")
            if (clave.startsWith("imp-") && clave !in Importador.lista(ctx)) return Reply("No tengo un modelo importado llamado $clave. Di «qué modelos tienes».")
            val nuevo = Engine.resolver(clave)
            if (Engine.modeloActual(ctx).let { it.id == nuevo.id }) return Reply("Ya uso ${nuevo.nombre}.")
            if (!Engine.archivoValido(java.io.File(Engine.modelFile(ctx).parentFile, nuevo.archivo)))
                return Reply("Ese modelo no está en el teléfono. Impórtalo con 📥 Modelo.")
            Ajustes.fijarModelo(ctx, clave)
            return Reply("Cambio a ${nuevo.nombre} y lo cargo ahora.",
                despues = { Assistant.recargarModelo() })
        }
        if (rxRespaldo.matches(f)) {
            val txt = Memory.exportar(ctx)
            if (txt.isBlank()) return Reply("Todavía no tengo nada en la memoria para respaldar.")
            val envio = Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Respaldo de la memoria de Jarvis")
                putExtra(Intent.EXTRA_TEXT, txt)
            }, "Guardar respaldo de la memoria").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return Reply("Preparé el respaldo (${txt.lines().size} datos). Elige dónde guardarlo (notas, Drive, mensajes…). Para recuperarlo, copia el texto y dime «restaura la memoria».",
                despues = { ctx.startActivity(envio) })
        }
        if (rxRestaura.matches(f)) {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val txt = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
            if (txt.isBlank()) return Reply("El portapapeles está vacío. Copia primero el respaldo y vuelve a decírmelo.")
            val n = Memory.importar(ctx, txt)
            return Reply("Listo: recuperé $n datos nuevos en mi memoria.")
        }
        rxContexto.find(f)?.let { m ->
            val v = m.groupValues[1]
            if (v.isEmpty()) return Reply("Uso un contexto de ${Engine.contexto} tokens (${if (Ajustes.contextoManual(ctx) >= 2048) "fijado a mano" else "automático según la RAM"}).")
            val n = if (v.startsWith("auto")) 0 else v.toInt().coerceIn(2048, 65536)
            Ajustes.fijarContextoManual(ctx, n)
            return Reply(if (n == 0) "Contexto automático. Se aplica al reiniciar el motor de la IA (cierra y abre la app)."
                else "Contexto fijado en $n tokens. Se aplica al reiniciar el motor de la IA (cierra y abre la app).")
        }
        if (rxMultiEstado.matches(f)) {
            val on = Motores.activo(ctx)
            val ch = Motores.instalado(ctx, Motores.Rol.CHARLA)
            val bu = Motores.instalado(ctx, Motores.Rol.BUSQUEDA)
            return Reply(
                if (!on) "El modo multimodelo está desactivado. Diga «activa multimodelo» para encenderlo."
                else "El modo multimodelo está activado. Modelo de charla: ${if (ch) "instalado" else "falta"}. " +
                    "Modelo de búsqueda: ${if (bu) "instalado" else "falta"}." +
                    (if (ch && bu) "" else " Los que faltan no se descargan.")
            )
        }
        rxDebate.find(f)?.let { m ->
            val tema = m.groupValues[1].trim()
            Companero.iniciarDebate(tema)
            return Reply("Debatamos sobre «$tema». Dígame su postura y yo defiendo la contraria; no voy a darle la razón por cortesía.")
        }
        if (rxContraria.matches(f)) {
            Companero.iniciarDebate("")
            return Reply("Hecho, señor: desde ahora le llevo la contraria con argumentos, hasta que diga «terminemos el debate».")
        }
        if (rxFinDebate.matches(f)) {
            Companero.terminarDebate()
            return Reply("Debate terminado. Y para que conste, discutí con cariño.")
        }
        rxCompanero.find(f)?.let { m ->
            val on = m.groupValues[1] in setOf("activa", "enciende", "prende")
            Companero.fijarActivo(ctx, on)
            return Reply(if (on) "Iniciativa activada: de vez en cuando le propondré temas, le contaré avances y le discutiré lo que no me convenza. Si le molesto, dígame «desactiva la iniciativa»."
                else "Iniciativa desactivada: hablo solo cuando usted me hable.")
        }
        if (rxTraza.matches(f)) return Reply(Proceso.ultima())
        if (rxTema.matches(f)) return Reply(Companero.propuesta(ctx))
        if (rxAvances.matches(f)) return Reply(Companero.avances(ctx))
        rxMulti.find(f)?.let { m ->
            val on = m.groupValues[1] in setOf("activa", "enciende", "prende")
            Motores.activar(ctx, on)
            return if (on) Reply(
                "Modo multimodelo activado. Yo sigo de cerebro y coordino: la charla la lleva un modelo especialista y las búsquedas, otro. " +
                    "Voy a descargar lo que falte, unos 2 GB en total, así que conviene tener Wi-Fi.",
                despues = { Assistant.instalarMotores() })
            else Reply("Modo multimodelo desactivado. Contesto todo yo, con el modelo principal.")
        }
        rxBusquedaChat.find(f)?.let { m ->
            val on = m.groupValues[1] in setOf("activa", "enciende", "prende")
            Ajustes.fijarBusquedaEnChat(ctx, on)
            return Reply(if (on) "Búsqueda en internet activada: consultaré la web antes de contestar preguntas de datos o actualidad."
                else "Búsqueda en internet desactivada: contestaré solo con lo que sé.")
        }
        rxCuriosidad.find(f)?.let { m ->
            val on = m.groupValues[1] in setOf("activa", "enciende", "prende")
            Ajustes.fijarCuriosidad(ctx, on)
            return Reply(
                if (on) "Curiosidad activada: al terminar propondré temas relacionados y, con el piloto, investigaré hasta ${Ajustes.MAX_SEGUIMIENTOS_DIA} por día."
                else "Curiosidad desactivada."
            )
        }
        // "Haz una presentación sobre…", "genera una imagen de…", "descarga…": se crea la tarea y arranca sola
        if (Agente.esEncargo(f)) {
            val t = Tareas.agregar(ctx, orig)
            Agente.ejecutar(ctx, t.id)
            return Reply("Entendido. Me pongo a trabajar en eso por mi cuenta y te aviso cuando termine. Puedes ver el avance en tareas.")
        }
        return null
    }

    // ---------- Animación del reactor ----------

    private fun animacion(ctx: Context, f: String): Reply? {
        if (rxAnimacionNo.matches(f)) {
            Ajustes.fijarAnimacion(ctx, false)
            return Reply("Listo: el reactor queda quieto para ahorrar batería.")
        }
        if (rxAnimacionSi.matches(f)) {
            Ajustes.fijarAnimacion(ctx, true)
            return Reply("Listo: el reactor vuelve a moverse.")
        }
        return null
    }

    // ---------- Cuándo habla ----------

    private fun vozModo(ctx: Context, f: String): Reply? {
        if (rxVozFinal.matches(f)) {
            Ajustes.fijarVozEnVivo(ctx, false)
            return Reply("Listo: mostraré la respuesta completa cuando termine de generarse y recién entonces la leeré en voz alta.")
        }
        if (rxVozVivo.matches(f)) {
            Ajustes.fijarVozEnVivo(ctx, true)
            return Reply("Listo: el texto aparecerá y lo iré leyendo a medida que lo genero.")
        }
        return null
    }

    // ---------- Conversación ----------

    private fun conversacion(f: String): Reply? {
        if (!rxNueva.matches(f)) return null
        Assistant.nuevaConversacion()
        return Reply("Listo, empecemos de cero.")
    }

    // ---------- Memoria ----------

    private fun memoria(ctx: Context, orig: String, f: String): Reply? {
        rxRecuerda.find(f)?.let { m ->
            val hecho = orig.substring(m.groups[1]!!.range.first).trim()
            if (hecho.isEmpty()) return Reply("¿Qué quieres que recuerde?")
            return if (Memory.agregar(ctx, hecho)) Reply("Anotado: ${hecho.trimEnd('.')}.")
            else Reply("Eso ya lo tenía anotado.")
        }
        if (rxListar.matches(f)) {
            val l = Memory.todos(ctx)
            if (l.isEmpty()) return Reply("Todavía no tengo nada anotado.")
            return Reply("Tengo anotado:\n" + l.joinToString("\n") { "- ${it.trimEnd('.')}." })
        }
        if (rxBorrarTodo.matches(f)) {
            if (Memory.todos(ctx).isEmpty()) return Reply("Mi memoria ya está vacía.")
            esperandoBorrado = true
            return Reply("¿Seguro que borro toda mi memoria? Di sí para confirmar.")
        }
        rxOlvida.find(f)?.let { m ->
            val q = orig.substring(m.groups[1]!!.range.first)
            val hallados = Memory.buscar(ctx, q)
            return when {
                hallados.isEmpty() -> Reply("No tengo nada anotado sobre eso.")
                hallados.size == 1 -> {
                    Memory.borrar(ctx, hallados[0])
                    Reply("Listo, olvidé: ${hallados[0].trimEnd('.')}.")
                }
                else -> Reply(
                    "Tengo varias cosas con eso, dime cuál:\n" +
                        hallados.take(5).joinToString("\n") { "- ${it.trimEnd('.')}." }
                )
            }
        }
        return null
    }

    // ---------- Hora, fecha, batería ----------

    private fun saludoRapido(f: String): Reply? {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (rxSaludo.matches(f)) {
            val s = if (h in 5..11) "Buenos días" else if (h in 12..19) "Buenas tardes" else "Buenas noches"
            return Reply("$s, señor. ¿En qué puedo ayudarle?")
        }
        if (rxGracias.matches(f)) return Reply("A sus órdenes, señor.")
        if (rxLlamado.matches(f)) return Reply("Dígame, señor.")
        return null
    }

    // Zonas horarias conocidas: (palabras clave, id de zona, nombre para decir en voz alta)
    private val zonas: List<Triple<List<String>, String, String>> = listOf(
        Triple(listOf("argentina", "buenos aires", "cordoba", "rosario", "mendoza", "corrientes", "tucuman", "salta"), "America/Argentina/Buenos_Aires", "Argentina"),
        Triple(listOf("españa", "espana", "madrid", "barcelona", "valencia", "sevilla"), "Europe/Madrid", "España"),
        Triple(listOf("mexico", "méxico", "cdmx", "guadalajara", "monterrey"), "America/Mexico_City", "México"),
        Triple(listOf("colombia", "bogota", "bogotá", "medellin", "cali"), "America/Bogota", "Colombia"),
        Triple(listOf("chile", "santiago"), "America/Santiago", "Chile"),
        Triple(listOf("peru", "perú", "lima"), "America/Lima", "Perú"),
        Triple(listOf("uruguay", "montevideo"), "America/Montevideo", "Uruguay"),
        Triple(listOf("paraguay", "asuncion", "asunción"), "America/Asuncion", "Paraguay"),
        Triple(listOf("bolivia", "la paz"), "America/La_Paz", "Bolivia"),
        Triple(listOf("ecuador", "quito"), "America/Guayaquil", "Ecuador"),
        Triple(listOf("venezuela", "caracas"), "America/Caracas", "Venezuela"),
        Triple(listOf("brasil", "sao paulo", "são paulo", "rio de janeiro"), "America/Sao_Paulo", "Brasil"),
        Triple(listOf("nueva york", "new york", "miami", "washington", "estados unidos", "eeuu", "usa"), "America/New_York", "Nueva York"),
        Triple(listOf("los angeles", "los ángeles", "california", "san francisco"), "America/Los_Angeles", "Los Ángeles"),
        Triple(listOf("londres", "reino unido", "inglaterra"), "Europe/London", "Londres"),
        Triple(listOf("paris", "parís", "francia"), "Europe/Paris", "París"),
        Triple(listOf("roma", "italia"), "Europe/Rome", "Roma"),
        Triple(listOf("berlin", "berlín", "alemania"), "Europe/Berlin", "Berlín"),
        Triple(listOf("tokio", "japon", "japón"), "Asia/Tokyo", "Tokio"),
        Triple(listOf("china", "pekin", "pekín", "beijing", "shanghai"), "Asia/Shanghai", "China"),
        Triple(listOf("dubai", "dubái", "emiratos"), "Asia/Dubai", "Dubái"),
        Triple(listOf("sidney", "sydney", "australia"), "Australia/Sydney", "Sídney")
    )

    private fun horaEnZona(lugarPlegado: String): Reply {
        val lugar = lugarPlegado.trim()
        val z = zonas.firstOrNull { (claves, _, _) -> claves.any { lugar == it || " $lugar ".contains(" $it ") } }
        if (z == null) {
            return Reply("No conozco la zona horaria de «$lugar». Aquí son las ${Parsers.horaAhora()}.")
        }
        val t = java.time.ZonedDateTime.now(java.time.ZoneId.of(z.second))
        val verbo = if (t.hour == 1) "es la" else "son las"
        return Reply("En ${z.third} $verbo ${Parsers.hhmm(t.hour, t.minute)}.")
    }

    private fun horaFecha(f: String): Reply? {
        rxHoraEn.matchEntire(f)?.let { return horaEnZona(it.groupValues[1]) }
        if (rxHora.matches(f)) {
            val c = Calendar.getInstance()
            val h = c.get(Calendar.HOUR_OF_DAY)
            val verbo = if (h == 1) "Es la" else "Son las"
            return Reply("$verbo ${Parsers.hhmm(h, c.get(Calendar.MINUTE))}.")
        }
        if (rxFecha.matches(f)) return Reply("Hoy es ${Parsers.fechaHoy()}.")
        return null
    }

    private fun bateria(ctx: Context, f: String): Reply? {
        if (!rxBateria.matches(f)) return null
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val estado = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val cargando = estado == BatteryManager.BATTERY_STATUS_CHARGING ||
            estado == BatteryManager.BATTERY_STATUS_FULL
        return Reply("Tienes $pct% de batería" + if (cargando) " y está cargando." else ".")
    }

    // ---------- Linterna ----------

    private fun linterna(ctx: Context, f: String): Reply? {
        val m = rxLinterna.find(f) ?: return null
        val verbo = m.groupValues[1]
        val encender = when (verbo) {
            "" -> !linternaOn                           // sin verbo: alternar
            "apaga", "desactiva", "quita" -> false
            else -> true
        }
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = camaraId
            ?: cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }.also { camaraId = it }
            ?: return Reply("Este teléfono no tiene linterna.")
        cm.setTorchMode(id, encender)   // no requiere permiso de cámara
        linternaOn = encender
        return Reply(if (encender) "Linterna encendida." else "Linterna apagada.")
    }

    // ---------- Volumen ----------

    private fun volumen(ctx: Context, f: String): Reply? {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        rxVolSet.find(f)?.let { m ->
            val v = m.groupValues[1]
            val pct = when (v) {
                "maximo" -> 100
                "minimo" -> 0
                "medio", "mitad" -> 50
                else -> v.toInt().coerceIn(0, 100)
            }
            am.setStreamVolume(AudioManager.STREAM_MUSIC, pct * max / 100, AudioManager.FLAG_SHOW_UI)
            return Reply("Volumen al $pct%.")
        }
        val dir = when {
            rxVolSube.matches(f) -> AudioManager.ADJUST_RAISE
            rxVolBaja.matches(f) -> AudioManager.ADJUST_LOWER
            rxMute.matches(f) -> AudioManager.ADJUST_MUTE
            rxUnmute.matches(f) -> AudioManager.ADJUST_UNMUTE
            else -> return null
        }
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        val pct = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        return Reply(
            when (dir) {
                AudioManager.ADJUST_MUTE -> "Silenciado."
                AudioManager.ADJUST_UNMUTE -> "Sonido activado."
                else -> "Volumen al $pct%."
            }
        )
    }

    // ---------- Control de música (teclas multimedia, sin permisos) ----------

    private fun musica(ctx: Context, f: String): Reply? {
        val tecla = when {
            rxPausa.matches(f) -> KeyEvent.KEYCODE_MEDIA_PAUSE
            rxPlay.matches(f) -> KeyEvent.KEYCODE_MEDIA_PLAY
            rxSig.matches(f) -> KeyEvent.KEYCODE_MEDIA_NEXT
            rxAnt.matches(f) -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return null
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, tecla))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, tecla))
        return Reply("Listo.")
    }

    // ---------- Temporizador y alarma (app Reloj del teléfono) ----------

    private fun temporizador(ctx: Context, f: String): Reply? {
        if (rxTempSinDato.matches(f)) return Reply("¿De cuánto tiempo lo quieres?")
        val m = rxTemp.find(f) ?: return null
        val dato = m.groupValues[1].ifEmpty { m.groupValues[2] }
        val seg = Parsers.duracionSeg(dato) ?: return null   // sin duración: puede ser una alarma por hora
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seg)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return Reply("Temporizador de ${Parsers.duracionTexto(seg)}.", despues = { lanzar(ctx, i) })
    }

    private fun alarma(ctx: Context, f: String): Reply? {
        val m = rxAlarma.find(f) ?: return null
        val hm = Parsers.hora(m.groupValues[1]) ?: return Reply("¿A qué hora la pongo?")
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hm.first)
            .putExtra(AlarmClock.EXTRA_MINUTES, hm.second)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return Reply("Alarma a las ${Parsers.hhmm(hm.first, hm.second)}.", despues = { lanzar(ctx, i) })
    }

    // ---------- Llamar (abre el marcador; el usuario toca llamar) ----------

    private fun llamar(ctx: Context, orig: String, f: String): Reply? {
        val m = rxLlamar.find(f) ?: return null
        val destino = orig.substring(m.groups[1]!!.range.first).trim()
        val soloNumero = destino.all { it.isDigit() || it in " +-()" } && destino.count { it.isDigit() } >= 3
        if (soloNumero) {
            return marcador(ctx, destino.filter { it.isDigit() || it == '+' }, destino)
        }
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return Reply("", permiso = Manifest.permission.READ_CONTACTS)
        }
        val q = Parsers.fold(destino).trim()
        if (q.isEmpty()) return null
        var mejor: Pair<String, String>? = null
        var mejorPuntaje = 0
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val nombre = c.getString(0) ?: continue
                val n = Parsers.fold(nombre)
                val p = when {
                    n == q -> 3
                    n.startsWith(q) -> 2
                    n.contains(q) -> 1
                    else -> 0
                }
                if (p > mejorPuntaje) {
                    mejorPuntaje = p
                    mejor = nombre to (c.getString(1) ?: "")
                }
            }
        }
        val (nombre, numero) = mejor ?: return Reply("No encontré a $destino en tus contactos.")
        if (numero.isBlank()) return Reply("$nombre no tiene número guardado.")
        return marcador(ctx, numero, nombre)
    }

    private fun marcador(ctx: Context, numero: String, nombre: String): Reply {
        val i = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(numero)))
        return Reply("Abriendo el marcador para llamar a $nombre.", despues = { lanzar(ctx, i) })
    }

    // ---------- Ajustes, mapas, búsqueda ----------

    private fun ajustes(ctx: Context, f: String): Reply? {
        val m = rxAjustes.find(f) ?: return null
        val verbo = m.groupValues[1]
        val que = m.groupValues[2]
        val (accion, nombre) = when {
            que.contains("wi") -> Settings.ACTION_WIFI_SETTINGS to "el wifi"
            que == "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS to "el bluetooth"
            else -> Settings.ACTION_SETTINGS to "los ajustes"
        }
        val abre = verbo in setOf("abre", "abri", "abrir", "ve a", "ir a")
        val texto = if (abre) "Abriendo $nombre."
        else "Android no me deja cambiar $nombre desde una app. Te abro los ajustes."
        return Reply(texto, despues = { lanzar(ctx, Intent(accion)) })
    }

    private fun ruta(ctx: Context, orig: String, f: String): Reply? {
        val m = rxRuta.find(f) ?: return null
        val lugar = orig.substring(m.groups[1]!!.range.first).trim()
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(lugar)))
        return Reply("Abriendo el mapa para ir a $lugar.", despues = { lanzar(ctx, i) })
    }

    private fun buscar(ctx: Context, orig: String, f: String): Reply? {
        val m = rxBuscar.find(f) ?: return null
        val q = orig.substring(m.groups[1]!!.range.first).trim()
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))
        return Reply("Buscando $q.", despues = { lanzar(ctx, i) })
    }

    // ---------- Abrir apps ----------

    private class App(val etiqueta: String, val plegada: String, val paquete: String)

    private fun abrirApp(ctx: Context, f: String): Reply? {
        val m = rxAbrir.find(f) ?: return null
        val q = m.groupValues[1].trim()
        if (q.length < 2) return null
        val pm = ctx.packageManager
        val lanzables = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).map {
            val et = it.loadLabel(pm).toString()
            App(et, Parsers.fold(et), it.activityInfo.packageName)
        }
        var mejor: App? = null
        var mejorPuntaje = 0
        for (buscado in listOfNotNull(q, alias[q])) {
            for (a in lanzables) {
                val p = when {
                    a.plegada == buscado -> 4
                    a.plegada.startsWith(buscado) -> 3
                    buscado.length >= 3 && a.plegada.contains(buscado) -> 2
                    a.plegada.length >= 4 && buscado.contains(a.plegada) -> 1
                    else -> 0
                }
                // A igual puntaje se prefiere el nombre más corto ("WhatsApp" antes que "WhatsApp Business")
                val mejorActual = mejor
                if (p > mejorPuntaje || (p == mejorPuntaje && p > 0 && mejorActual != null &&
                        a.plegada.length < mejorActual.plegada.length)
                ) {
                    mejorPuntaje = p
                    mejor = a
                }
            }
        }
        val app = mejor ?: return Reply("No encontré una app llamada $q.")
        val i = pm.getLaunchIntentForPackage(app.paquete)
            ?: return Reply("No pude abrir ${app.etiqueta}.")
        return Reply("Abriendo ${app.etiqueta}.", despues = { lanzar(ctx, i) })
    }

    // ---------- Lanzar otra app ----------

    private fun lanzar(ctx: Context, i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!Assistant.visible) {
            // Android 10+ no deja abrir apps desde el segundo plano: se deja una notificación para tocar
            Assistant.notificarAccion(i)
            return
        }
        try {
            ctx.startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(ctx, "No encontré una app para eso.", Toast.LENGTH_LONG).show()
        }
    }
}
