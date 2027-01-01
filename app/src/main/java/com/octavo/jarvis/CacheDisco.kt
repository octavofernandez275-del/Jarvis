package com.octavo.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Activa por defecto («desactiva la caché en disco» la quita): guarda en disco la caché de la instrucción base ya leída y la recupera
 * en el siguiente arranque. Solo se guarda lo anterior a la fecha: sin conversación y válido entre días.
 * Si algo falla devuelve null y el arranque sigue como siempre; tras dos fallos seguidos se salta hasta
 * la próxima APK (o hasta volver a activarla), por si el propio guardado tumbara el motor.
 */
object CacheDisco {
    private const val MARCA = "[[MARCA]]"
    fun carpeta(ctx: Context) = File(ctx.filesDir, "slots")

    private fun fallos(ctx: Context) = File(ctx.filesDir, "cache-disco-fallos")

    fun reintentar(ctx: Context) { fallos(ctx).delete() }

    fun borrar(ctx: Context) {
        textoConversacion(ctx).delete()
        carpeta(ctx).listFiles()?.forEach { it.delete() } }

    /** Devuelve qué pasó («recuperada» o «guardada»), o null si no se pudo usar. */
    private const val CONVERSACION = "conversacion.bin"
    private fun textoConversacion(ctx: Context) = File(ctx.filesDir, "cache-disco-conversacion")

    @Volatile private var conexion: HttpURLConnection? = null
    @Volatile private var guardando = false
    @Volatile private var cancelado = false

    /** El chat pide el motor: corta el guardado en curso. */
    fun cancelar() {
        if (!guardando) return
        cancelado = true
        conexion?.disconnect()
    }

    fun olvidarConversacion(ctx: Context) {
        File(carpeta(ctx), CONVERSACION).delete()
        textoConversacion(ctx).delete()
    }

    /** El texto exacto, ya con la plantilla del modelo, de estos mensajes. */
    private fun textoDe(mensajes: List<Pair<String, String>>): String {
        val lista = JSONArray()
        (mensajes + ("user" to MARCA)).forEach { lista.put(JSONObject().put("role", it.first).put("content", it.second)) }
        return pedir("/apply-template", JSONObject().put("messages", lista)).getString("prompt").substringBeforeLast(MARCA)
    }

    private fun partesClave(ctx: Context, sistema: String, instalada: Long): List<String> {
        val prefijo = textoDe(listOf("system" to sistema.substringBefore("Hoy es "))).substringBefore("Hoy es ")
        val modelo = Engine.modelFile(ctx)
        return listOf(modelo.name, modelo.length(), modelo.lastModified(), Engine.contexto, Ajustes.flash(ctx),
            Experimento.actual(ctx), instalada, huella(prefijo)).map { it.toString() }
    }

    private fun instalada(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime

    /** Al salir de la app: deja en disco la conversación ya leída. false = no se guardó. */
    fun guardarConversacion(ctx: Context, mensajes: List<Pair<String, String>>): Boolean = runCatching {
        if (Engine.experimentoActivo == "basico") return@runCatching false
        if (!AlmacenCore.hayEspacio(ctx.filesDir.usableSpace, AlmacenCore.MINIMO_CONVERSACION)) return@runCatching false
        cancelado = false
        guardando = true
        Turno.reservar(Engine.PORT) {
            val texto = textoDe(mensajes)
            val clave = huella(partesClave(ctx, mensajes.first().second, instalada(ctx)).joinToString("|"))
            val registro = textoConversacion(ctx)
            val nuevo = clave + "\n" + texto
            val archivo = File(carpeta(ctx), CONVERSACION)
            if (archivo.isFile && runCatching { registro.readText() }.getOrNull() == nuevo) return@reservar true
            check(!cancelado)
            pedir("/completion", JSONObject().put("prompt", texto).put("n_predict", 0)
                .put("cache_prompt", true).put("id_slot", 0))
            check(!cancelado)
            registro.delete()                              // si se corta a medias, no queda un par que no coincide
            check(pedir("/slots/0?action=save", JSONObject().put("filename", CONVERSACION)).getInt("n_saved") > 0)
            registro.writeText(nuevo)
            true
        }
    }.getOrDefault(false).also { guardando = false }

    fun preparar(ctx: Context, sistema: String, conversacion: List<Pair<String, String>> = emptyList()): String? = runCatching {
        val instalada = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime   // otro llama.cpp = otro formato
        if (Engine.experimentoActivo == "basico") return@runCatching null   // sin opciones opcionales no hay dónde guardar: no es un fallo
        val guardia = GuardiaFallos(fallos(ctx), instalada)
        if (!guardia.empezar()) return@runCatching null
        val paradas = Engine.paradas
        val resultado = runCatching { Turno.reservar(Engine.PORT) {       // que no se cuele una conversación antes de guardar
            val prefijo = textoDe(listOf("system" to sistema.substringBefore("Hoy es "))).substringBefore("Hoy es ")
            val partes = partesClave(ctx, sistema, instalada)
            val clave = huella(partes.joinToString("|"))
            // La conversación solo sirve si lo guardado es el comienzo exacto de lo que se va a pedir
            val guardado = runCatching { textoConversacion(ctx).readText() }.getOrNull()
            if (conversacion.isNotEmpty() && guardado != null && guardado.substringBefore("\n") == clave &&
                textoDe(conversacion).startsWith(guardado.substringAfter("\n"))) {
                val ok = runCatching { pedir("/slots/0?action=restore", JSONObject().put("filename", CONVERSACION))
                    .getInt("n_restored") > 0 }.getOrDefault(false)
                if (ok) return@reservar "recuperada con la conversación"
                olvidarConversacion(ctx)
            }
            val archivo = File(carpeta(ctx), "base-$clave.bin")
            val nombre = JSONObject().put("filename", archivo.name)
            if (archivo.isFile) {
                val ok = runCatching { pedir("/slots/0?action=restore", nombre).getInt("n_restored") > 0 }.getOrDefault(false)
                if (ok) { archivo.setLastModified(System.currentTimeMillis()); return@reservar "recuperada" }
                archivo.delete()
            }
            // Sin espacio no se escribe, y no cuenta como fallo de la caché
            if (!AlmacenCore.hayEspacio(ctx.filesDir.usableSpace, AlmacenCore.MINIMO_BASE)) return@reservar "no guardada: poco espacio"
            val registro = File(ctx.filesDir, "cache-disco-clave")
            val motivo = MotivoCache.explicar(runCatching { registro.readText().split("\n") }.getOrDefault(emptyList()), partes)
            // Se conservan las dos más recientes (p. ej. al alternar entre dos modelos)
            carpeta(ctx).listFiles()?.filter { it.name != CONVERSACION }?.sortedByDescending { it.lastModified() }?.drop(1)?.forEach { it.delete() }
            pedir("/completion", JSONObject().put("prompt", prefijo).put("n_predict", 0)
                .put("cache_prompt", true).put("id_slot", 0))
            check(pedir("/slots/0?action=save", nombre).getInt("n_saved") > 0)
            registro.writeText(partes.joinToString("\n"))
            "guardada ($motivo)"
        }
        }.onFailure { if (Engine.paradas != paradas) guardia.anular() }.getOrThrow()
        guardia.exito()
        resultado
    }.getOrNull()

    private fun huella(texto: String) = MessageDigest.getInstance("SHA-256").digest(texto.toByteArray())
        .take(8).joinToString("") { "%02x".format(it) }

    private fun pedir(ruta: String, cuerpo: JSONObject): JSONObject {
        val c = URL("http://127.0.0.1:${Engine.PORT}$ruta").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 5_000
            c.readTimeout = 180_000
            conexion = c
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(cuerpo.toString().toByteArray(Charsets.UTF_8)) }
            check(c.responseCode == 200)
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }
}
