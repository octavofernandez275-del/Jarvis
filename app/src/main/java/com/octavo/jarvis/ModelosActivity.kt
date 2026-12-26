package com.octavo.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/** Administrador de modelos: importar, elegir y borrar los .gguf que hay en el teléfono. */
class ModelosActivity : Activity() {
    private val PEDIR = 41
    private lateinit var lista: LinearLayout
    private lateinit var estado: TextView
    private lateinit var importar: Button
    private var vuelta = 0

    private fun dp(n: Int) = Tema.dp(this, n)

    private fun texto(t: String, tam: Float, color: Int = ReactorView.TEXTO) = TextView(this).apply {
        text = t; textSize = tam; setTextColor(color)
    }

    private fun boton(t: String, acento: Int, accion: () -> Unit) = Button(this).apply {
        text = t; Tema.boton(this, acento); setOnClickListener { accion() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        estado = texto("", 13f, Tema.AMBAR)
        importar = boton("📥 Importar .gguf", ReactorView.AZUL) { elegir() }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Tema.fondo()
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(boton("← Volver", ReactorView.AZUL) { finish() }, LinearLayout.LayoutParams(-2, -2))
            addView(texto("MODELOS", 20f, ReactorView.AZUL))
            addView(importar, LinearLayout.LayoutParams(-1, -2))
            addView(estado)
            addView(ScrollView(this@ModelosActivity).apply { addView(lista) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
    }

    override fun onResume() { super.onResume(); refrescar() }

    private fun carpeta() = getExternalFilesDir("models") ?: filesDir

    private fun clave(f: File): String {
        Engine.CATALOGO.firstOrNull { it.archivo == f.name }?.let { return it.id }
        val base = f.name.removeSuffix(".gguf")
        return if (base.startsWith("imp-")) base else "archivo:$base"
    }

    /** Lee las cabeceras en otro hilo y luego pinta las tarjetas. */
    private fun refrescar() {
        val turno = ++vuelta
        importar.text = if (Importador.enCurso) "Cancelar importación" else "📥 Importar .gguf"
        val dir = carpeta()
        Thread {
            val filas = dir.listFiles().orEmpty().filter { it.name.endsWith(".gguf") }.sortedBy { it.name }.map { f ->
                f to runCatching { Detector.analizar(f) }
            }
            runOnUiThread { if (turno == vuelta && !isDestroyed) pintar(filas) }
        }.start()
    }

    private fun pintar(filas: List<Pair<File, Result<Detector.Ficha>>>) {
        lista.removeAllViews()
        if (filas.isEmpty()) lista.addView(texto("Todavía no hay modelos. Importa un archivo .gguf.", 14f))
        val elegido = Engine.modelFile(this).name
        for ((f, r) in filas) {
            val enUso = f.name == elegido
            val ficha = r.getOrNull()
            val valido = ficha?.ejecutable == true && Engine.archivoValido(f)
            val situacion = when {
                !valido -> "Dañado o incompatible"
                enUso && Assistant.listo -> "Cargado"
                enUso -> "Seleccionado"
                else -> "Disponible"
            }
            val nombre = Engine.CATALOGO.firstOrNull { it.archivo == f.name }?.nombre ?: f.name.removeSuffix(".gguf")
            // «carga comprobada» queda guardado cuando este archivo llegó a responder como motor listo
            val marcas = getSharedPreferences("cargas", MODE_PRIVATE)
            val marca = "${f.name}:${f.length()}"
            if (enUso && Assistant.listo) marcas.edit().putBoolean(marca, true).apply()
            val ram = android.app.ActivityManager.MemoryInfo().also { (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it) }.totalMem / 1_000_000
            val detalle = ficha?.texto(ram, marcas.getBoolean(marca, false)) ?: "No pude leerlo: ${r.exceptionOrNull()?.message}"
            lista.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Tema.caja(this@ModelosActivity, Tema.SUPERFICIE, Tema.transparente(ReactorView.AZUL, 110), 1, 18)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addView(texto(nombre, 15.5f, Color.WHITE))
                addView(texto(detalle, 12f))
                addView(texto(situacion, 12f, if (!valido) ReactorView.ROJO else if (enUso) Tema.VERDE else ReactorView.TEXTO))
                addView(LinearLayout(this@ModelosActivity).apply {
                    if (valido && !enUso) addView(boton("Usar", Tema.VERDE) { usar(f) })
                    if (!enUso) addView(boton("Eliminar", ReactorView.ROJO) { confirmar(f, nombre) })
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    }

    private fun libre(): Boolean {
        if (!Assistant.ocupado) return true
        Assistant.toast("Jarvis está respondiendo. Espera a que termine.")
        return false
    }

    private fun usar(f: File) {
        if (!libre()) return
        Ajustes.fijarModelo(this, clave(f))
        Motores.detenerTodos()          // libera la RAM de los especialistas antes de cargar
        Assistant.recargarModelo()
        estado.text = "Cargando… si no pasa a «Cargado», vuelve a la pantalla principal para ver el motivo."
        refrescar()
        lista.postDelayed({ if (!isDestroyed) refrescar() }, 15_000)
    }

    private fun confirmar(f: File, nombre: String) {
        AlertDialog.Builder(this).setMessage("¿Eliminar $nombre del teléfono?")
            .setPositiveButton("Eliminar") { _, _ ->
                if (libre()) {
                    Motores.detenerTodos()
                    if (f.delete()) { File(f.path + ".ok").delete(); File(f.path + ".sha256").delete() }
                    else estado.text = "No pude borrarlo."
                    refrescar()
                }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun elegir() {
        if (Importador.enCurso) { Importador.cancelar(); return }
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            startActivityForResult(i, PEDIR)
        } catch (_: android.content.ActivityNotFoundException) {
            estado.text = "No encontré un selector de archivos."
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != PEDIR || resultCode != RESULT_OK || uri == null) return
        Importador.importar(this, uri, { t -> runOnUiThread { estado.text = t; importar.text = "Cancelar importación" } }) { m ->
            runOnUiThread { estado.text = m; Assistant.avisar(m); if (!isDestroyed) refrescar() }
        }
    }
}
