package com.octavo.jarvis

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Motor local: corre llama-server (empaquetado en la APK) y habla con él por HTTP en 127.0.0.1. */
object Engine {
    const val PORT = 8001
    const val MODEL_URL =
        "https://huggingface.co/Repasar-Labs/qwen3.5-2b-gguf/resolve/main/Qwen3.5-2B-Q4_K_M.gguf"
    private const val MODEL_NAME = "modelo.gguf"

    private var proc: Process? = null
    private val tail = ArrayDeque<String>()

    fun modelFile(ctx: Context) = File(ctx.getExternalFilesDir("models") ?: ctx.filesDir, MODEL_NAME)

    fun lastLog(): String = synchronized(tail) { tail.joinToString("\n") }

    /** Descarga con reanudación y hasta 4 intentos. Devuelve true si el modelo queda listo. */
    fun download(ctx: Context, onProgress: (Int) -> Unit): Boolean {
        val f = modelFile(ctx)
        if (f.exists() && f.length() > 100_000_000) return true
        f.parentFile?.mkdirs()
        repeat(4) { intento ->
            try {
                if (descargarUnaVez(f, onProgress)) return true
            } catch (e: java.io.IOException) {
                // Se reintenta retomando desde el .part
            }
            Thread.sleep(1500L * (intento + 1))
        }
        return false
    }

    private fun descargarUnaVez(f: File, onProgress: (Int) -> Unit): Boolean {
        val part = File(f.path + ".part")
        val have = if (part.exists()) part.length() else 0L
        val c = URL(MODEL_URL).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = true
            c.connectTimeout = 15000
            c.readTimeout = 30000
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            c.connect()
            val code = c.responseCode
            if (code == 416 && have > 100_000_000) return part.renameTo(f)   // ya estaba completo
            if (code != 200 && code != 206) return false
            val resumed = code == 206
            val base = if (resumed) have else 0L
            val total = base + c.contentLengthLong
            var done = base
            var lastPct = -1
            FileOutputStream(part, resumed).use { out ->
                c.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                    }
                }
            }
            // Si se cortó antes de tiempo, no darlo por bueno
            if (total > 0 && done < total) return false
            return part.renameTo(f)
        } finally {
            c.disconnect()
        }
    }

    fun start(ctx: Context) {
        if (proc?.isAlive == true) return
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libllama_server.so")
        val cpus = Runtime.getRuntime().availableProcessors()
        val hilos = Ajustes.hilos(ctx).coerceIn(1, cpus)
        val hilosLectura = Ajustes.hilosLectura(ctx)
        val args = mutableListOf(
            bin.path, "-m", modelFile(ctx).path,
            "--host", "127.0.0.1", "--port", PORT.toString(),
            "-c", "4096", "-t", hilos.toString(), "-np", "1",
            "--jinja"                                   // necesario para activar/desactivar el razonamiento por petición
        )
        if (hilosLectura > 0) args += listOf("-tb", hilosLectura.coerceIn(1, cpus).toString())
        // Si se pide usar solo los núcleos rápidos (por ejemplo "hilos 2"), se fijan a ellos
        val rapidos = Cpu.rapidos()
        if (rapidos != null && hilos <= rapidos.cantidad) args += listOf("-C", rapidos.mascara, "--cpu-strict", "1")
        val pb = ProcessBuilder(args)
        pb.redirectErrorStream(true)
        val p = pb.start()
        proc = p
        Thread {
            p.inputStream.bufferedReader().forEachLine { line ->
                synchronized(tail) { tail.addLast(line); while (tail.size > 12) tail.removeFirst() }
            }
        }.start()
    }

    fun waitReady(timeoutMs: Long = 180_000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (proc?.isAlive != true) return false
            try {
                val c = URL("http://127.0.0.1:$PORT/health").openConnection() as HttpURLConnection
                c.connectTimeout = 1000; c.readTimeout = 1000
                if (c.responseCode == 200) return true
            } catch (_: Exception) {}
            Thread.sleep(1000)
        }
        return false
    }

    fun stop() { proc?.destroy(); proc = null }

    /** Chat en streaming. Responde al instante, y razona solo si la última pregunta lo pide (cálculo, lógica, "por qué"...). */
    fun chat(messages: List<Pair<String, String>>, onToken: (String) -> Unit) {
        val ultimo = messages.lastOrNull { it.first == "user" }?.second.orEmpty()
        val modo = if (Razonar.necesita(ultimo)) Chat.Modo.RAZONAR else Chat.Modo.RAPIDO
        Chat.stream(messages, modo, {}, onToken)
    }

    /** Siempre en modo rápido (planificadores y tareas internas que no necesitan razonar). */
    fun chatRapido(messages: List<Pair<String, String>>, onToken: (String) -> Unit) {
        Chat.stream(messages, Chat.Modo.RAPIDO, {}, onToken)
    }
}
