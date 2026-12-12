package com.octavo.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.util.Calendar
import kotlin.random.Random

/**
 * El lado «persona» de Jarvis: criterio propio, iniciativa y debate.
 *  - PERSONA: cómo conversa (opina, discrepa con razones, retoma lo hablado).
 *  - Debate: «debatamos sobre…» / «llévame la contraria» -> defiende la postura contraria hasta que se termine.
 *  - Iniciativa: con la app abierta y sin hablarle un rato, te cuenta avances de las tareas, retoma un tema anterior,
 *    te recuerda pendientes o propone un tema (según lo que sabe de ti). Con cupo diario, horario de silencio y sin
 *    molestar si el teléfono está caliente o con poca batería. «desactiva la iniciativa» lo apaga.
 * Todo con reglas y datos reales (tareas, memoria): no gasta el modelo mientras estás sin hacer nada.
 */
object Companero {
    private const val PREFS = "jarvis"
    private const val K_ACTIVO = "companero"
    private const val K_ULTIMO = "comp_ultimo"
    private const val K_DIA = "comp_dia"
    private const val K_CUENTA = "comp_cuenta"
    private const val K_VISTOS = "comp_vistos"

    private const val OCIO_AVANCES_MS = 60_000L           // un minuto sin hablarle basta para contarte un avance
    private const val OCIO_TEMA_MS = 8 * 60_000L          // para proponer un tema hace falta más ocio
    private const val ENTRE_AVANCES_MS = 3 * 60_000L
    private const val ENTRE_TEMAS_MS = 20 * 60_000L
    private const val MAX_TEMAS_POR_DIA = 6

    /** Va en el prompt del sistema (estable: no rompe la caché del modelo). */
    const val PERSONA = "Conversas como una persona, no como un manual: opinas, matizas y bromeas con medida. " +
        "Si algo del usuario te parece débil, arriesgado o falso, se lo dices con respeto y con una razón concreta; " +
        "ante un plan o idea suya señalas primero un riesgo real y luego lo apoyas. " +
        "No cedes por cortesía, pero reconoces cuándo tiene razón. Retomas lo hablado y a veces propones un tema."

    // ---------- Ajuste ----------

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun activo(ctx: Context): Boolean = prefs(ctx).getBoolean(K_ACTIVO, true)
    fun fijarActivo(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean(K_ACTIVO, on).apply() }

    // ---------- Debate y criterio ----------

    @Volatile private var debate: String? = null

    fun debatiendo(): Boolean = debate != null
    fun iniciarDebate(tema: String) { debate = tema.trim() }
    fun terminarDebate() { debate = null }

    /** Se añade al prompt solo mientras dura el debate. */
    fun sufijoSistema(): String = debate?.let {
        " DEBATE en curso" + (if (it.isNotBlank()) " sobre «$it»" else "") +
            ": defiende con 1 o 2 argumentos concretos la postura contraria a la del usuario, sin ofender; " +
            "no cedas sin una razón sólida y, si tiene razón, dilo. Termina con una pregunta que lo haga pensar."
    }.orEmpty()

    private val rxCriterio = Regex(
        """\b(voy a|quiero|estoy pensando|pienso|mi idea|mi plan|creo que|opino que|me parece que|que te parece|que opinas|""" +
            """tu opinion|tienes razon|no estoy de acuerdo|estas de acuerdo|deberia|me conviene|vale la pena)\b"""
    )

    /** ¿Pide opinión o crítica? Eso lo atiende el modelo central (mejor para argumentar) y no el de charla. */
    fun pideCriterio(texto: String): Boolean = debatiendo() || rxCriterio.containsMatchIn(Parsers.fold(texto))

    // ---------- Temas ----------

    private class Tema(val id: String, val claves: List<String>, val texto: String)

    private val temas = listOf(
        Tema("sueno", listOf("dormir", "sueno", "proyecto"), "Una duda que me ronda: ¿vale más dormir bien o aprovechar esas horas para avanzar con un proyecto? Yo apuesto por dormir, pero convénzame de lo contrario."),
        Tema("plan", listOf("proyecto", "plan", "trabajo"), "Hipótesis: planificar un proyecto con demasiado detalle de antemano suele empeorarlo, porque el plan queda viejo en dos semanas. ¿Le ha pasado con alguno suyo?"),
        Tema("local", listOf("jarvis", "telefono", "tecnologia"), "¿Una IA que corre entera en un celular, como yo, es de verdad útil o solo un juguete caro? Sea crítico, que de eso aprendo."),
        Tema("nube", listOf("privacidad", "nube", "datos"), "¿Cuánto vale para usted la privacidad? Yo funciono sin mandar su charla a ningún servidor, a costa de ser más lento. ¿Le compensa?"),
        Tema("aprender", listOf("aprender", "estudiar", "curso"), "¿Se aprende más leyendo mucho o practicando poco pero a diario? Mi voto es para la práctica diaria; ¿usted qué ha comprobado?"),
        Tema("multitarea", listOf("productiv", "trabajo", "foco"), "Creo que la multitarea es un mito: hacer tres cosas a la vez es hacerlas peor las tres. ¿Está de acuerdo o hay trabajos donde sí funciona?"),
        Tema("perfecto", listOf("proyecto", "trabajo", "calidad"), "¿Es mejor terminar rápido algo imperfecto o pulirlo hasta que esté bien? Depende, claro, pero me gustaría saber dónde pone usted la línea."),
        Tema("espacio", listOf("espacio", "astronom", "fisica", "ciencia", "universo"), "Algo para pensar: si hubiera vida inteligente fuera de la Tierra, ¿cree que es más probable que nos encontremos o que ni siquiera lleguemos a saberlo?"),
        Tema("tiempo", listOf("fisica", "ciencia", "tiempo"), "Curiosidad: el tiempo es una de esas cosas que todos creemos entender hasta que nos piden definirlo. ¿Usted cómo lo definiría en una frase?"),
        Tema("ia", listOf("ia", "inteligencia", "tecnologia", "robot"), "Pregunta incómoda: ¿en qué trabajos cree que una IA como yo hará mejor la tarea que una persona dentro de cinco años, y en cuáles jamás?"),
        Tema("musica", listOf("musica", "cancion", "banda"), "¿Qué escucha cuando necesita concentrarse: música con letra, sin letra o silencio? Yo sospecho que la letra distrae más de lo que admitimos."),
        Tema("habitos", listOf("habito", "rutina", "disciplina"), "¿Disciplina o motivación? Yo creo que la motivación es la excusa más cara: lo que sostiene un hábito es el sistema, no las ganas. ¿Me equivoco?"),
        Tema("futbol", listOf("futbol", "deporte", "boca", "river", "seleccion"), "Tema de bar: ¿importa más el talento individual o el funcionamiento del equipo para ganar? Defienda su postura y yo le llevo la contraria."),
        Tema("dinero", listOf("dinero", "ahorro", "inversion", "dolar"), "Pregunta seria: ¿prefiere asegurar algo chico hoy o arriesgar por algo grande mañana? Cuénteme cómo decide cuando hay plata en juego."),
        Tema("lectura", listOf("libro", "leer", "lectura"), "¿Qué libro le cambió de verdad la forma de pensar? Si me dice uno, le cuento qué opino de la idea central."),
        Tema("viaje", listOf("viaje", "viajar", "lugar"), "Si pudiera vivir un año en cualquier lugar del mundo sin preocuparse por el dinero, ¿adónde iría y por qué? Aviso que voy a discutirle la elección.")
    )

    private fun vistos(ctx: Context): List<String> =
        prefs(ctx).getString(K_VISTOS, "").orEmpty().split(',').filter { it.isNotBlank() }

    private fun marcarVisto(ctx: Context, id: String) {
        val nuevos = (vistos(ctx) + id).takeLast(8)
        prefs(ctx).edit().putString(K_VISTOS, nuevos.joinToString(",")).apply()
    }

    /** Un tema del banco, el que más encaje con lo que se sabe del usuario y no se haya usado hace poco. */
    private fun temaDelBanco(ctx: Context): String {
        val gustos = try { Parsers.fold(Memory.todos(ctx).joinToString(" ")) } catch (_: Exception) { "" }
        val recientes = vistos(ctx)
        val candidatos = temas.filter { it.id !in recientes }.ifEmpty { temas }
        val mejor = candidatos.maxOf { t -> t.claves.count { it in gustos } }
        val elegido = candidatos.filter { t -> t.claves.count { it in gustos } == mejor }.random()
        marcarVisto(ctx, elegido.id)
        return elegido.texto
    }

    /** Un tema ahora mismo (comando «propón un tema»), sin esperar al ocio ni al cupo. */
    fun propuesta(ctx: Context): String = temaDelBanco(ctx)

    // ---------- Avances de las tareas ----------

    private val visto = HashMap<Long, Int>()
    @Volatile private var inicializado = false

    private fun resultadoCorto(t: Tarea): String =
        if (t.resultado.isBlank()) "" else t.resultado.replace('\n', ' ').trim().take(140) + ". "

    /** Compara con la última vez: si una tarea terminó, falló o espera tu visto bueno, lo cuenta. */
    private fun eventosDeTareas(ctx: Context): String? {
        val todas = Tareas.todas(ctx)
        if (!inicializado) {
            for (t in todas) visto[t.id] = t.estado
            inicializado = true
            return null
        }
        for (t in todas) {
            val antes = visto[t.id]
            visto[t.id] = t.estado
            if (antes == null || antes == t.estado) continue
            when (t.estado) {
                Tareas.HECHA -> return "Terminé «${t.titulo}». ${resultadoCorto(t)}¿Quiere revisarlo ahora o sigo con lo siguiente?"
                Tareas.FALLO -> return "No pude con «${t.titulo}»: ${t.bitacora.lastOrNull()?.take(120) ?: "sin detalle"}. ¿La reintento de otra manera o la dejamos?"
                Tareas.ESPERA_OK -> return "Para seguir con «${t.titulo}» me falta su visto bueno; la encuentra en Tareas."
            }
        }
        return null
    }

    /** Informe de cómo van las tareas, con una opinión (comando «cómo vamos»). */
    fun avances(ctx: Context): String {
        val todas = Tareas.todas(ctx)
        if (todas.isEmpty()) return "Todavía no hay tareas. Dígame algo como «hazme una presentación sobre…» y la tomo; así sí tendré avances que mostrarle."
        val hechas = todas.count { it.estado == Tareas.HECHA }
        val curso = todas.firstOrNull { it.estado == Tareas.EN_CURSO }
        val pend = todas.filter { it.estado == Tareas.PENDIENTE }
        val fallos = todas.count { it.estado == Tareas.FALLO }
        val sb = StringBuilder("Van $hechas hechas")
        if (curso != null) {
            sb.append(", en curso «${curso.titulo}»")
            curso.bitacora.lastOrNull()?.let { sb.append(" (${it.take(80)})") }
        }
        sb.append(", ${pend.size} pendientes")
        if (fallos > 0) sb.append(" y $fallos con fallo")
        sb.append(". ")
        val vieja = pend.filter { !it.sugerida }.minByOrNull { it.creada }
        if (vieja != null) sb.append("Mi crítica: «${vieja.titulo}» lleva más tiempo parada y yo la haría primero.")
        return sb.toString().trim()
    }

    // ---------- Iniciativa ----------

    private fun enSilencio(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h >= 23 || h < 7
    }

    private fun bateriaOk(ctx: Context): Boolean {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return true
        val estado = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val cargando = estado == BatteryManager.BATTERY_STATUS_CHARGING || estado == BatteryManager.BATTERY_STATUS_FULL
        val nivel = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
        return cargando || nivel >= 25
    }

    private fun registrar(ctx: Context, ahora: Long, esTema: Boolean) {
        val sp = prefs(ctx)
        val dia = ahora / 86_400_000L
        val cuenta = if (sp.getLong(K_DIA, -1L) == dia) sp.getInt(K_CUENTA, 0) else 0
        sp.edit().putLong(K_ULTIMO, ahora).putLong(K_DIA, dia).putInt(K_CUENTA, if (esTema) cuenta + 1 else cuenta).apply()
    }

    private fun temasHoy(ctx: Context, ahora: Long): Int {
        val sp = prefs(ctx)
        return if (sp.getLong(K_DIA, -1L) == ahora / 86_400_000L) sp.getInt(K_CUENTA, 0) else 0
    }

    /**
     * Lo llama la app cada minuto con el tiempo que lleva sin que le hables. Devuelve lo que Jarvis quiere decir por
     * iniciativa propia, o null si no toca. Prioridad: avances de tareas > retomar un tema > pendientes > tema nuevo.
     */
    fun tic(ctx: Context, ocioMs: Long): String? {
        if (!activo(ctx)) return null
        val ahora = System.currentTimeMillis()
        val ultimo = prefs(ctx).getLong(K_ULTIMO, 0L)
        val avance = eventosDeTareas(ctx)            // siempre se revisa (así no se pierde la foto de las tareas)
        if (enSilencio() || Termico.nivel(ctx) >= Termico.TIBIO || !bateriaOk(ctx)) return null
        if (avance != null && ocioMs >= OCIO_AVANCES_MS && ahora - ultimo >= ENTRE_AVANCES_MS) {
            registrar(ctx, ahora, false)
            return avance
        }
        if (ocioMs < OCIO_TEMA_MS || ahora - ultimo < ENTRE_TEMAS_MS || temasHoy(ctx, ahora) >= MAX_TEMAS_POR_DIA) return null
        registrar(ctx, ahora, true)
        val abiertas = try { Tareas.abiertas(ctx).filter { !it.sugerida } } catch (_: Exception) { emptyList() }
        val previo = try { Memory.temasPrevios(ctx).lastOrNull() } catch (_: Exception) { null }
        val r = Random.nextInt(100)
        return when {
            r < 25 && abiertas.isNotEmpty() ->
                "Tiene ${abiertas.size} tarea(s) abierta(s); la más vieja es «${abiertas.minByOrNull { it.creada }!!.titulo}». No me gusta acumular pendientes: ¿la hacemos o la descartamos?"
            r < 55 && !previo.isNullOrBlank() ->
                "Antes hablábamos de «${previo.take(80)}». Me quedé dándole vueltas: ¿llegó a una conclusión o sigue en duda?"
            else -> temaDelBanco(ctx)
        }
    }
}
