package com.octavo.jarvis

import android.content.Context
import android.speech.SpeechRecognizer
import java.io.File

/**
 * Jarvis examinando a Jarvis: confianza e incertidumbre de lo que contesta, cambios de tema que evitan mezclar contexto,
 * bucles de generación, inventario real de capacidades y limitaciones, y autodiagnóstico con reparación.
 */
object Metacognicion {
    // ---------- Confianza ----------

    class Juicio(val confianza: Int, val alertas: List<String>) {
        val etiqueta: String get() = when { confianza >= 75 -> "alta"; confianza >= 50 -> "media"; else -> "baja" }
    }

    private val rxDuda = Regex("""\b(quiza|quizas|tal vez|no estoy seguro|no estoy segura|no se si|creo que|supongo|probablemente|podria ser|aproximadamente|si no me equivoco)\b""")

    /**
     * Estima la confianza de una respuesta con señales observables (no con una «sensación»): si hay fuentes, si es un dato
     * factual sin respaldo, cuánto duda el propio texto, qué anotó la puerta de control y si choca con lo que ya se sabía.
     */
    fun evaluar(respuesta: String, hayEvidencia: Boolean, factual: Boolean, confianzaProceso: String, choques: List<String>): Juicio {
        if (respuesta.isBlank()) return Juicio(0, listOf("respuesta vacía"))
        val alertas = ArrayList<String>()
        var c = 60
        if (hayEvidencia) c += 20
        if (factual && !hayEvidencia) { c -= 15; alertas.add("dato factual sin fuentes externas") }
        val dudas = rxDuda.findAll(Parsers.fold(respuesta)).count()
        if (dudas > 0) { c -= minOf(15, 5 * dudas); alertas.add("el texto expresa duda ($dudas vez/veces)") }
        val cp = Parsers.fold(confianzaProceso)
        when {
            cp.startsWith("baja") -> { c -= 20; alertas.add("la puerta de control marcó confianza baja") }
            cp.startsWith("media") -> c -= 8
            cp.startsWith("alta") -> c += 5
        }
        if (respuesta.trim().length < 15 && factual) { c -= 10; alertas.add("respuesta muy corta para un dato") }
        if (choques.isNotEmpty()) { c -= 10; alertas.add("choca con algo que ya sabía: " + choques.first()) }
        return Juicio(c.coerceIn(0, 100), alertas)
    }

    // ---------- Contexto y bucles ----------

    /**
     * Un mensaje largo sin ninguna palabra en común con el mensaje anterior del usuario es otro tema: se corta el historial
     * para que el modelo no mezcle asuntos (y la primera respuesta sale antes, con menos texto que leer).
     */
    fun cambioDeTema(texto: String, anteriorUsuario: String?): Boolean {
        if (anteriorUsuario == null) return false
        val nuevo = Texto.palabras(texto)
        if (texto.trim().split(Regex("\\s+")).size < 6 || nuevo.size < 3) return false     // seguimientos cortos no cuentan
        if (Web.esContinuacion(texto) || Web.esSeguimiento(texto)) return false
        val viejo = Texto.palabras(anteriorUsuario)
        if (viejo.size < 3) return false
        return Texto.solapamiento(nuevo, viejo) == 0
    }

    /** ¿Lo generado hasta ahora ya entró en bucle? Un fragmento final de 40 caracteres variados repetido 5 veces en 800. */
    fun hayBucle(s: CharSequence): Boolean {
        val n = s.length
        if (n < 300) return false
        val cola = s.subSequence(n - 40, n).toString()
        if (cola.toSet().size < 8) return false
        val ventana = s.subSequence(maxOf(0, n - 800), n).toString()
        var veces = 0
        var i = ventana.indexOf(cola)
        while (i >= 0) {
            veces++
            i = ventana.indexOf(cola, i + cola.length)
        }
        return veces >= 5
    }

    /** Conserva una sola copia del tramo repetido y corta en el último final de frase. */
    fun recortarBucle(s: String): String {
        if (s.length < 80) return s
        val cola = s.substring(s.length - 40)
        val primero = s.indexOf(cola)
        if (primero < 0) return s
        var t = s.substring(0, primero + cola.length)
        val corte = maxOf(t.lastIndexOf('.'), t.lastIndexOf('!'), t.lastIndexOf('?'), t.lastIndexOf('\n'))
        if (corte > t.length / 2) t = t.substring(0, corte + 1)
        return t.trim()
    }

    // ---------- Capacidades y limitaciones ----------

    class Capacidad(val nombre: String, val estado: String, val detalle: String)   // estado: ok, parcial, no

    /** Inventario real: cada línea se comprueba en este momento, no es una lista fija. */
    fun capacidades(ctx: Context): List<Capacidad> {
        val r = ArrayList<Capacidad>()
        r.add(if (Assistant.listo) Capacidad("Modelo local", "ok", Engine.modeloActual(ctx).id) else Capacidad("Modelo local", "parcial", "aún no está listo"))
        val roles = Motores.Rol.values().filter { Motores.instalado(ctx, it) }
        r.add(
            when {
                !Motores.activo(ctx) -> Capacidad("Multimodelo", "no", "desactivado")
                roles.isEmpty() -> Capacidad("Multimodelo", "parcial", "activo pero sin especialistas instalados")
                else -> Capacidad("Multimodelo", "ok", roles.joinToString { it.etiqueta })
            }
        )
        r.add(if (Ajustes.busquedaEnChat(ctx)) Capacidad("Búsqueda en internet", "ok", "necesita conexión; sin red contesto de memoria") else Capacidad("Búsqueda en internet", "no", "desactivada en ajustes"))
        val voz = try { SpeechRecognizer.isRecognitionAvailable(ctx) } catch (e: Exception) { false }
        r.add(if (voz) Capacidad("Reconocimiento de voz", "ok", "servicio del sistema") else Capacidad("Reconocimiento de voz", "no", "el teléfono no lo ofrece"))
        val libreMb = try { ctx.filesDir.usableSpace / 1048576L } catch (e: Exception) { -1L }
        r.add(if (libreMb in 0..199) Capacidad("Almacenamiento", "parcial", "solo $libreMb MB libres") else Capacidad("Almacenamiento", "ok", if (libreMb >= 0) "$libreMb MB libres" else "sin dato"))
        r.add(Capacidad("Memoria cognitiva", "ok", "${Recuerdos.grafo.hechos.size} datos, ${Recuerdos.diario.episodios.size} episodios"))
        r.add(if (Ajustes.piloto(ctx)) Capacidad("Piloto automático de tareas", "ok", "activo") else Capacidad("Piloto automático de tareas", "no", "desactivado"))
        r.add(Capacidad("Extensiones", if (Plugins.todos().isEmpty()) "no" else "ok", "${Plugins.todos().count { Plugins.habilitado(ctx, it) }} activas de ${Plugins.todos().size}"))
        return r
    }

    val limitaciones = listOf(
        "No cambio mis pesos ni me «entreno»: lo que mejora son mis reglas, parámetros, memoria y herramientas.",
        "No genero imágenes ni ejecuto código arbitrario; no tengo antivirus ni sandbox de código.",
        "Un modelo pequeño en el teléfono puede equivocarse: por eso verifico cuentas y marco datos sin respaldo.",
        "Sin conexión no puedo verificar datos actuales.",
        "Mis acciones pendientes de aprobación se pierden si la app se reinicia.",
        "La fiabilidad de una fuente se estima por su dominio; no certifica que una página sea verdadera."
    )

    // ---------- Autodiagnóstico ----------

    class Hallazgo(val gravedad: Int, val modulo: String, val texto: String)     // 1 aviso, 2 problema, 3 grave

    /** Revisa módulos y archivos. Con `reparar`, intenta recuperar lo dañado desde el último respaldo válido. */
    fun autodiagnostico(ctx: Context, reparar: Boolean): List<Hallazgo> {
        val h = ArrayList<Hallazgo>()
        var danados = 0
        for (a in Almacen.ARCHIVOS) {
            val t = Almacen.leer(ctx, a) ?: continue
            if (!Almacen.valido(t)) { danados++; h.add(Hallazgo(3, "almacén", "$a está dañado")) }
        }
        if (danados > 0 && reparar) {
            val r = Almacen.restaurar(ctx)
            h.add(if (r != null) Hallazgo(1, "almacén", "restauré los archivos desde el respaldo $r") else Hallazgo(3, "almacén", "no hay un respaldo válido para repararlo"))
        }
        for (f in Telemetria.filas()) {
            if (f.llamadas >= 5 && f.errores * 100 / f.llamadas >= 25) h.add(Hallazgo(2, f.nombre, "falla ${f.errores} de ${f.llamadas} veces; último error: ${f.ultimoError}"))
            if (f.llamadas >= 5 && f.mediaMs > 1500 && !f.nombre.startsWith("tic")) h.add(Hallazgo(1, f.nombre, "es lento: ${f.mediaMs} ms de media"))
        }
        val m = Recursos.muestrear(ctx)
        if (Recursos.saturado(m)) h.add(Hallazgo(2, "recursos", "el teléfono está saturado (RAM libre ${m.ramLibreMb} MB, estado térmico ${m.termico})"))
        if (Recursos.saturaciones() >= 5) h.add(Hallazgo(1, "recursos", "${Recursos.saturaciones()} saturaciones desde el arranque"))
        val libre = try { ctx.filesDir.usableSpace / 1048576L } catch (e: Exception) { 1000L }
        if (libre < 200) h.add(Hallazgo(2, "almacenamiento", "quedan solo $libre MB libres"))
        val contra = Recuerdos.grafo.contradicciones()
        if (contra.isNotEmpty()) h.add(Hallazgo(2, "memoria", "${contra.size} contradicción(es) vigente(s) en el grafo de conocimiento"))
        val obs = Recuerdos.grafo.obsoletos(System.currentTimeMillis()).size
        if (obs > 0) h.add(Hallazgo(1, "conocimiento", "$obs dato(s) posiblemente desactualizado(s)"))
        if (Almacen.respaldos(ctx).isEmpty()) h.add(Hallazgo(1, "almacén", "todavía no hay ningún respaldo de la memoria"))
        val fallosPlugin = Plugins.todos().filter { Plugins.fallos(it) >= 3 }
        for (p in fallosPlugin) h.add(Hallazgo(2, "extensión ${p.nombre}", "falló ${Plugins.fallos(p)} veces seguidas"))
        if (Gobernanza.nivel() == Gobernanza.APAGADA) h.add(Hallazgo(1, "gobernanza", "la autonomía está apagada: no haré nada por mi cuenta"))
        return h.sortedByDescending { it.gravedad }
    }

    fun informe(ctx: Context, reparar: Boolean): String {
        val h = autodiagnostico(ctx, reparar)
        if (h.isEmpty()) return "Autodiagnóstico: no encontré problemas. " + Recursos.descripcion(ctx) + "."
        val marca = mapOf(1 to "aviso", 2 to "problema", 3 to "GRAVE")
        return "Autodiagnóstico, ${h.size} hallazgo(s):\n" + h.joinToString("\n") { "- [${marca[it.gravedad]}] ${it.modulo}: ${it.texto}" }
    }
}
