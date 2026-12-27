package com.octavo.jarvis

import android.content.Context
import java.io.File

/** Motor experimental MNN, dentro del proceso de la app. «motor llama» vuelve al anterior. */
object MotorMnn {
    @Volatile private var sesion: SesionMnn? = null
    @Volatile private var cierre: Thread? = null
    @Volatile var ultimoError = ""
        private set

    val cargado get() = sesion != null

    private fun p(ctx: Context) = ctx.getSharedPreferences("motor_mnn", Context.MODE_PRIVATE)
    fun carpeta(ctx: Context) = File(ctx.getExternalFilesDir("models") ?: ctx.filesDir, "mnn")

    fun activo(ctx: Context): Boolean = p(ctx).getBoolean("activo", false)
    fun activar(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("activo", v).putBoolean("cargando", false).commit() }

    /** false = no se pudo y ya se volvió a llama. */
    @Synchronized
    fun cargar(ctx: Context, estado: (String) -> Unit): Boolean {
        if (sesion != null) return true
        cierre?.join()
        // si la app se cerró sola mientras cargaba (memoria o fallo nativo), no se repite en bucle
        if (p(ctx).getBoolean("cargando", false)) {
            activar(ctx, false)
            ultimoError = "la app se cerró mientras cargaba el modelo MNN"
            return false
        }
        return try {
            estado("Cargando el modelo MNN…")
            p(ctx).edit().putBoolean("cargando", true).commit()
            System.loadLibrary("jarvismnn")
            sesion = SesionMnn.abrir(carpeta(ctx), Ensayo.GENERAR)
            p(ctx).edit().putBoolean("cargando", false).commit()
            true
        } catch (e: Throwable) {                 // incluye UnsatisfiedLinkError y OutOfMemoryError
            ultimoError = e.message ?: e.javaClass.simpleName
            activar(ctx, false)
            estado("MNN no arrancó ($ultimoError). Vuelvo a llama.")
            false
        }
    }

    fun generar(mensajes: List<Pair<String, String>>, tope: Int, seguir: (String) -> Boolean): SesionMnn.Resultado =
        checkNotNull(sesion) { "el motor MNN no está cargado" }.generar(mensajes, tope, seguir)

    /** No bloquea: si hay una respuesta en curso, se libera cuando termine. */
    @Synchronized
    fun liberar() {
        val s = sesion ?: return
        sesion = null
        cierre = Thread { s.cerrar() }.also { it.start() }
    }
}
