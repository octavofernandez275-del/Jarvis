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

    fun borrar(ctx: Context) { carpeta(ctx).listFiles()?.forEach { it.delete() } }

    /** Devuelve qué pasó («recuperada» o «guardada»), o null si no se pudo usar. */
    fun preparar(ctx: Context, sistema: String): String? = runCatching {
        val instalada = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime   // otro llama.cpp = otro formato
        if (Engine.experimentoActivo == "basico") return@runCatching null   // sin opciones opcionales no hay dónde guardar: no es un fallo
        val guardia = GuardiaFallos(fallos(ctx), instalada)
        if (!guardia.empezar()) return@runCatching null
        val paradas = Engine.paradas
        val resultado = runCatching { Turno.reservar(Engine.PORT) {       // que no se cuele una conversación antes de guardar
            val base = sistema.substringBefore("Hoy es ")
            val plantilla = pedir("/apply-template", JSONObject().put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", base + MARCA))
                .put(JSONObject().put("role", "user").put("content", "x")))).getString("prompt")
            val prefijo = plantilla.substringBefore(MARCA)
            check(prefijo.length < plantilla.length)
            val modelo = Engine.modelFile(ctx)
            val clave = MessageDigest.getInstance("SHA-256").digest(
                listOf(modelo.name, modelo.length(), modelo.lastModified(), Engine.contexto, Ajustes.flash(ctx),
                    Experimento.actual(ctx), instalada, prefijo).joinToString("|").toByteArray())
                .take(8).joinToString("") { "%02x".format(it) }
            val archivo = File(carpeta(ctx), "base-$clave.bin")
            val nombre = JSONObject().put("filename", archivo.name)
            if (archivo.isFile) {
                val ok = runCatching { pedir("/slots/0?action=restore", nombre).getInt("n_restored") > 0 }.getOrDefault(false)
                if (ok) return@reservar "recuperada"
                archivo.delete()
            }
            borrar(ctx)                                     // solo se conserva la del estado actual
            pedir("/completion", JSONObject().put("prompt", prefijo).put("n_predict", 0)
                .put("cache_prompt", true).put("id_slot", 0))
            check(pedir("/slots/0?action=save", nombre).getInt("n_saved") > 0)
            "guardada"
        }
        }.onFailure { if (Engine.paradas != paradas) guardia.anular() }.getOrThrow()
        guardia.exito()
        resultado
    }.getOrNull()

    private fun pedir(ruta: String, cuerpo: JSONObject): JSONObject {
        val c = URL("http://127.0.0.1:${Engine.PORT}$ruta").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 5_000
            c.readTimeout = 180_000
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(cuerpo.toString().toByteArray(Charsets.UTF_8)) }
            check(c.responseCode == 200)
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }
}
