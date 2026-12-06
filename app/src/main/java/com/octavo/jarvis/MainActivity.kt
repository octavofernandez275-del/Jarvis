package com.octavo.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Pantalla principal. Solo "se asoma" al Assistant (que vive con el proceso):
 * muestra el reactor, la conversación y los botones de micrófono y manos libres.
 */
class MainActivity : Activity(), Assistant.Ui {
    private lateinit var reactor: ReactorView
    private lateinit var status: TextView
    private lateinit var chatText: TextView
    private lateinit var parcialView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var micBtn: Button
    private lateinit var manosBtn: Button

    private var retenido = false
    private var activarManosTrasPermiso = false

    companion object {
        private const val REQ_AUDIO = 4102
        private const val REQ_CONTACTOS = 4103
        private const val REQ_NOTIF = 4104
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Assistant.iniciar(this)

        val dp = resources.displayMetrics.density
        val pad = (12 * dp).toInt()

        reactor = ReactorView(this)
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(ReactorView.AZUL_CLARO)
            gravity = Gravity.CENTER
            setPadding(pad, 0, pad, pad / 2)
        }
        val autopilotBtn = Button(this).apply {
            text = "◉  JARVIS AUTOPILOT"
            setOnClickListener { startActivity(Intent(this@MainActivity, AutopilotActivity::class.java)) }
        }
        chatText = TextView(this).apply {
            textSize = 16f
            setTextColor(ReactorView.TEXTO)
            setPadding(pad, pad, pad, pad)
            setTextIsSelectable(true)
        }
        scroll = ScrollView(this).apply { addView(chatText) }
        parcialView = TextView(this).apply {
            textSize = 14f
            setTextColor(ReactorView.AZUL)
            setPadding(pad, 0, pad, 0)
        }
        input = EditText(this).apply {
            hint = "Escribe o dicta a Jarvis…"
            setTextColor(ReactorView.TEXTO)
            setHintTextColor(0x99E6F6FF.toInt())
            isEnabled = false
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 4
        }
        micBtn = Button(this).apply { text = "🎙"; contentDescription = "Hablar con Jarvis"; isEnabled = false }
        sendBtn = Button(this).apply { text = "Enviar"; isEnabled = false }
        manosBtn = Button(this).apply { text = "Manos libres: NO"; isEnabled = false }

        val fila = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, 0, pad, 0)
            addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(micBtn)
            addView(sendBtn)
        }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ReactorView.FONDO)
            addView(reactor, LinearLayout.LayoutParams(-1, (130 * dp).toInt()))
            addView(status, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(autopilotBtn, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(parcialView, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(fila, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(manosBtn, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        setContentView(raiz)

        sendBtn.setOnClickListener { enviar() }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) { enviar(); true } else false
        }
        micBtn.setOnClickListener {
            Assistant.alternarMicrofono(tienePermiso(Manifest.permission.RECORD_AUDIO)) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
            }
        }
        manosBtn.setOnClickListener { alternarManosLibres() }
    }

    override fun onResume() {
        super.onResume()
        Assistant.ui = this
        Assistant.visible = true
        if (!retenido) { retenido = true; EngineManager.retener() }

        chatText.text = Assistant.transcript.toString()
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        status.text = Assistant.estadoTexto
        manosLibres(HandsFree.activo)

        if (Build.VERSION.SDK_INT >= 33 && !tienePermiso(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        JarvisService.iniciar(this, HandsFree.activo)   // mantiene vivo el motor si sales de la app

        if (Assistant.listo) {
            habilitar()
            Assistant.despertar()
        } else {
            Assistant.arrancar()
        }
    }

    override fun onPause() {
        Assistant.visible = false
        if (Assistant.ui === this) Assistant.ui = null
        if (retenido) { retenido = false; EngineManager.soltar() }
        super.onPause()
    }

    // ---------- Acciones ----------

    private fun enviar() {
        if (Assistant.ocupado) { Assistant.interrupt(); return }   // mientras responde, el botón detiene
        val texto = input.text.toString().trim()
        if (texto.isEmpty()) return
        if (Assistant.enviarTexto(texto)) input.setText("")
    }

    private fun alternarManosLibres() {
        if (HandsFree.activo) {
            HandsFree.desactivar("Manos libres desactivado.")
            return
        }
        if (tienePermiso(Manifest.permission.RECORD_AUDIO)) {
            HandsFree.activar(this)
        } else {
            activarManosTrasPermiso = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
        }
    }

    private fun tienePermiso(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        val ok = results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED
        when (code) {
            REQ_AUDIO -> {
                if (!ok) {
                    activarManosTrasPermiso = false
                    Toast.makeText(this, "Sin permiso de micrófono puedes seguir escribiendo.", Toast.LENGTH_LONG).show()
                } else if (activarManosTrasPermiso) {
                    activarManosTrasPermiso = false
                    HandsFree.activar(this)
                } else {
                    Assistant.alternarMicrofono(true) {}
                }
            }
            REQ_CONTACTOS -> Assistant.permisoResultado(ok)
        }
    }

    // ---------- Assistant.Ui (siempre en el hilo principal) ----------

    override fun texto(t: String) {
        chatText.append(t)
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    override fun estado(s: String) { status.text = s }

    override fun escuchando(on: Boolean) { micBtn.text = if (on) "■" else "🎙" }

    override fun parcial(t: String) { parcialView.text = t }

    override fun manosLibres(on: Boolean) {
        manosBtn.text = if (on) "Manos libres: SÍ  (toca para apagar)" else "Manos libres: NO"
    }

    override fun habilitar() {
        input.isEnabled = true
        sendBtn.isEnabled = true
        micBtn.isEnabled = true
        manosBtn.isEnabled = true
    }

    override fun pedirPermiso(permiso: String) {
        requestPermissions(arrayOf(permiso), REQ_CONTACTOS)
    }
}
