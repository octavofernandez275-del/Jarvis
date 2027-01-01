package com.octavo.jarvis

import android.content.Context
import java.io.File

/** JARVIS Storage Core, primera pieza: cuánto ocupa cada cosa y cuándo no conviene escribir más. */
object AlmacenCore {
    private const val MB = 1_048_576L
    const val MINIMO_BASE = 512 * MB
    const val MINIMO_CONVERSACION = 1024 * MB

    fun hayEspacio(libreBytes: Long, minimo: Long) = libreBytes >= minimo

    fun tamano(bytes: Long) = if (bytes >= 1024 * MB) "%.1f GB".format(bytes / (1024.0 * MB)) else "${bytes / MB} MB"

    private fun suma(carpeta: File?) = carpeta?.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    fun informe(ctx: Context): String {
        val modelos = ctx.getExternalFilesDir("models") ?: ctx.filesDir
        val lista = modelos.listFiles()?.filter { it.isFile }?.sortedByDescending { it.length() }.orEmpty()
        return "Modelos: ${tamano(suma(modelos))}" +
            lista.joinToString("") { "\n· ${it.name}: ${tamano(it.length())}" } +
            "\nCaché en disco: ${tamano(suma(CacheDisco.carpeta(ctx)))}" +
            "\nLibre: ${tamano(ctx.filesDir.usableSpace)}"
    }
}
