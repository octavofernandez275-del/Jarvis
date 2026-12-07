package com.jarvis.chat

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Deja listo el motor local (llama-server dentro de la app): descarga el modelo la primera vez y lo enciende. */
object LocalEngine {
    private val lock = Any()

    fun saludable(): Boolean = try {
        val c = URL("http://127.0.0.1:${Engine.PORT}/health").openConnection() as HttpURLConnection
        c.connectTimeout = 800
        c.readTimeout = 800
        val ok = c.responseCode == 200
        c.disconnect()
        ok
    } catch (_: Exception) {
        false
    }

    /** Devuelve null si el motor quedó listo, o el motivo del fallo. Si ya hay un servidor en el puerto (p. ej. Termux), lo usa. */
    fun asegurar(ctx: Context, estado: (String) -> Unit): String? = synchronized(lock) {
        if (saludable()) return null
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libllama_server.so")
        if (!bin.exists()) return "Esta versión no trae el motor local. Elige otro proveedor en Ajustes."
        val modelo = Engine.modelFile(ctx)
        if (!(modelo.exists() && modelo.length() > 100_000_000)) {
            estado("Descargando el modelo… 0%")
            val ok = Engine.download(ctx) { p -> estado("Descargando el modelo… $p%") }
            if (!ok) return "No se pudo descargar el modelo. Revisa tu conexión e inténtalo de nuevo."
        }
        estado("Encendiendo el motor local…")
        try {
            Engine.start(ctx)
        } catch (e: Exception) {
            return "No pude iniciar el motor: ${e.message}"
        }
        if (!Engine.waitReady()) return "El motor no arrancó.\n" + Engine.lastLog()
        return null
    }
}
