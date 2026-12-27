package com.octavo.jarvis

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import java.io.File

/** Abre el selector de Android (varios archivos) y copia un modelo MNN. Reemplaza el MNN anterior solo si está completo. */
class ImportarMnnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 1)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uris = data?.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data?.data)
        val app = applicationContext
        if (resultCode == RESULT_OK && uris.isNotEmpty()) Thread { Assistant.avisar(copiar(app, uris)) }.start()
        finish()
    }

    private fun copiar(app: android.content.Context, uris: List<Uri>): String {
        val destino = MotorMnn.carpeta(app)
        val temporal = File(destino.path + ".parte")
        return try {
            if (MotorMnn.cargado) return "Di «motor llama» antes de importar otro modelo MNN."
            temporal.deleteRecursively()
            check(temporal.mkdirs()) { "no pude crear la carpeta" }
            for (uri in uris) {
                var nombre = ""
                var tam = 0L
                app.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        nombre = c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) ?: ""
                        val s = c.getColumnIndex(OpenableColumns.SIZE)
                        if (s >= 0 && !c.isNull(s)) tam = c.getLong(s)
                    }
                }
                check(nombre.isNotEmpty() && '/' !in nombre && !nombre.startsWith(".")) { "nombre de archivo no válido" }
                check(temporal.usableSpace > tam + 200_000_000L) { "no hay espacio suficiente" }
                Assistant.estado("Importando $nombre…")
                val entrada = app.contentResolver.openInputStream(uri) ?: error("no pude abrir $nombre")
                entrada.use { e -> File(temporal, nombre).outputStream().use { e.copyTo(it, 1 shl 20) } }
                if (tam > 0) check(File(temporal, nombre).length() == tam) { "la copia de $nombre quedó incompleta" }
            }
            val falta = SesionMnn.faltan(temporal)
            check(falta.isEmpty()) { "faltan ${falta.joinToString()}; selecciona todos los archivos a la vez" }
            destino.deleteRecursively()
            check(temporal.renameTo(destino)) { "no pude guardar el modelo" }
            "Modelo MNN importado. Di «motor mnn»."
        } catch (e: Exception) {
            "No importé el modelo MNN: ${e.message}."
        } finally {
            temporal.deleteRecursively()
        }
    }
}
