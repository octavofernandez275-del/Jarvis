package com.octavo.jarvis

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** Importa modelos .gguf elegidos en el teléfono a la carpeta de modelos de Jarvis. No cambia el modelo en uso. */
object Importador {
    private const val MINIMO = 100_000_000L          // igual que Engine: por debajo no se acepta como modelo
    private const val RESERVA = 200_000_000L

    @Volatile var enCurso = false
        private set
    @Volatile private var cancelado = false

    private class Cancelado : Exception()

    private fun carpeta(ctx: Context) = ctx.getExternalFilesDir("models") ?: ctx.filesDir

    fun lista(ctx: Context): List<String> = carpeta(ctx).listFiles().orEmpty()
        .filter { it.name.startsWith("imp-") && it.name.endsWith(".gguf") && Engine.archivoValido(it) }
        .map { it.name.removeSuffix(".gguf") }.sorted()

    fun cancelar() { cancelado = true }

    /** Devuelve el mensaje para el usuario. Solo borra modelos importados; los de Jarvis están protegidos. */
    fun borrar(ctx: Context, id: String): String {
        if (!id.startsWith("imp-")) return "Ese modelo está protegido: solo se pueden borrar los importados."
        if (id !in lista(ctx)) return "No tengo un modelo importado llamado $id."
        if (Assistant.ocupado) return "Estoy respondiendo. Pídelo de nuevo cuando termine."
        val enUso = Ajustes.modeloElegido(ctx) == id
        if (enUso) Ajustes.fijarModelo(ctx, "pequeno")
        val f = File(carpeta(ctx), "$id.gguf")
        if (!f.delete()) return "No pude borrar $id."
        File(f.path + ".ok").delete()
        File(f.path + ".sha256").delete()
        return "Borré $id." + if (enUso) " Vuelvo al modelo pequeño." else ""
    }

    /** Copia en un hilo aparte. [estado] muestra el progreso y [fin] el resultado. */
    @Synchronized
    fun importar(ctx: Context, uri: Uri, estado: (String) -> Unit, fin: (String) -> Unit) {
        if (enCurso) { fin("Ya hay una importación en curso."); return }
        enCurso = true
        cancelado = false
        val app = ctx.applicationContext
        Thread {
            val mensaje = try {
                copiar(app, uri, estado)
            } catch (_: Cancelado) {
                "Importación cancelada. No quedó nada a medias."
            } catch (e: IllegalArgumentException) {
                "No importé el archivo: ${e.message}."
            } catch (e: Exception) {
                "La importación se interrumpió (${e.message}). Vuelve a intentarlo."
            } finally {
                enCurso = false
            }
            fin(mensaje)
        }.start()
    }

    private fun copiar(ctx: Context, uri: Uri, estado: (String) -> Unit): String {
        var nombre = ""
        var tam = -1L
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val s = c.getColumnIndex(OpenableColumns.SIZE)
                if (n >= 0) nombre = c.getString(n) ?: ""
                if (s >= 0 && !c.isNull(s)) tam = c.getLong(s)
            }
        }
        // se mira el contenido, no la extensión; lo que el motor no puede abrir no se copia
        val cabecera = ByteArray(16)
        val leidos = ctx.contentResolver.openInputStream(uri)?.use { java.io.DataInputStream(it).read(cabecera) } ?: -1
        val formato = Detector.formato(cabecera.copyOf(maxOf(leidos, 0)), nombre)
        require(formato == Detector.Formato.GGUF) { "es ${formato.nombre}: ${Detector.motivo(formato)}" }
        require(tam < 0 || tam >= MINIMO) { "es demasiado pequeño para ser un modelo" }
        val dir = carpeta(ctx)
        dir.mkdirs()
        // restos de importaciones que Android cortó (solo puede haber una en curso: esta)
        dir.listFiles().orEmpty().filter { it.name.startsWith("imp-") && it.name.endsWith(".part") }.forEach { it.delete() }
        require(dir.usableSpace > maxOf(tam, 0L) + RESERVA) { "no hay espacio suficiente en el teléfono" }

        val base = Gguf.identificador(nombre)
        var id = base
        var n = 2
        while (File(dir, "$id.gguf").exists()) id = "$base-${n++}"
        val destino = File(dir, "$id.gguf")
        val parte = File(dir, "$id.gguf.part")
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var hecho = 0L
            var ultimo = -1L
            val entrada = ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("no pude abrir el archivo")
            entrada.use { e ->
                FileOutputStream(parte).use { salida ->
                    val bloque = ByteArray(1 shl 20)
                    while (true) {
                        if (cancelado) throw Cancelado()
                        val leido = e.read(bloque)
                        if (leido < 0) break
                        salida.write(bloque, 0, leido)
                        sha.update(bloque, 0, leido)
                        hecho += leido
                        // si no se conoce el tamaño se avisa cada 50 MB
                        val paso = if (tam > 0) hecho * 100 / tam else hecho / 50_000_000
                        if (paso != ultimo) {
                            ultimo = paso
                            require(dir.usableSpace > RESERVA) { "no hay espacio suficiente en el teléfono" }
                            estado(if (tam > 0) "Importando $nombre… $paso %" else "Importando $nombre… ${hecho / 1_000_000} MB")
                        }
                    }
                    salida.fd.sync()
                }
            }
            require(hecho >= MINIMO) { "es demasiado pequeño para ser un modelo" }
            require(tam < 0 || (hecho == tam && parte.length() == tam)) { "la copia quedó incompleta" }

            estado("Verificando $nombre…")
            val esperado = hex(sha.digest())
            require(huella(parte) == esperado) { "la copia no coincide con el original" }
            val info = Gguf.inspeccionar(parte)
            val ficha = Detector.analizar(parte, nombre)
            require(ficha.ejecutable) { ficha.problema }
            val repetido = lista(ctx).firstOrNull { File(dir, "$it.gguf.sha256").takeIf { s -> s.exists() }?.readText() == esperado }
            require(repetido == null) { "ya lo tienes importado como $repetido" }
            if (cancelado) throw Cancelado()
            if (!parte.renameTo(destino)) throw java.io.IOException("no pude guardar el modelo")
            File(destino.path + ".ok").writeText(destino.length().toString())
            File(destino.path + ".sha256").writeText(esperado)
            return "Importé $id (${info.arquitectura}). Para usarlo, toca «Usar»."
        } finally {
            parte.delete()
        }
    }

    private fun huella(f: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { e ->
            val bloque = ByteArray(1 shl 20)
            while (true) {
                if (cancelado) throw Cancelado()
                val n = e.read(bloque)
                if (n < 0) break
                sha.update(bloque, 0, n)
            }
        }
        return hex(sha.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
