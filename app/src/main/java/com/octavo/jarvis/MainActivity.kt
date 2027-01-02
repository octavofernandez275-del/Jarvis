package com.octavo.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*

/**
 * Pantalla de Jarvis: burbujas de conversación (tú en rojo, Jarvis en azul), reactor, estado en píldora,
 * barra de entrada redonda y accesos rápidos. Solo muestra y recoge toques: el cerebro está en Assistant,
 * así la conversación y el manos libres siguen aunque esta pantalla se cierre.
 */
class MainActivity : Activity(), Assistant.Ui {
    private lateinit var medidores: MedidoresView
    private lateinit var onda: GlifoHud
    private lateinit var reloj: TextView
    private lateinit var clima: TextView
    private lateinit var recursos: TextView
    private val tic = android.os.Handler(android.os.Looper.getMainLooper())
    private val actualizarPaneles = object : Runnable {
        override fun run() { refrescarPaneles(); tic.postDelayed(this, 10_000) }
    }
    private lateinit var reactor: ReactorView
    private lateinit var status: TextView
    private lateinit var mensajes: LinearLayout
    private lateinit var vacio: View
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var micBtn: Button
    private lateinit var handsBtn: Button
    private lateinit var batBtn: Button
    private var pidioNotificaciones = false
    private lateinit var barra: ProgressBar
    private lateinit var detalle: TextView
    private lateinit var atajos: LinearLayout
    private var pulsoManos: android.animation.ObjectAnimator? = null
    private var descargaDesde = 0L
    private var descargaPct0 = -1

    // Burbuja que se está escribiendo (la respuesta llega en fragmentos)
    private var burbuja: TextView? = null
    private var burbujaCont: View? = null
    private var burbujaTipo = SISTEMA
    private val burbujaTexto = StringBuilder()
    private var inicioLinea = true
    private var pulso: android.animation.ObjectAnimator? = null

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    /** El juego de boxeo abre jarvis://boxeo?r=<resumen>: se guarda en la memoria y se muestra en el chat. */
    private fun recibirEnlace(i: android.content.Intent?) {
        val d = i?.data ?: return
        if (d.scheme != "jarvis" || d.host != "boxeo") return
        val r = d.getQueryParameter("r")?.trim().orEmpty().take(280)
        if (r.isEmpty()) return
        Memory.agregar(this, r)
        nuevaBurbuja(SISTEMA)
        anadir("🥊 Anotado en mi memoria: $r")
        i.data = null
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recibirEnlace(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Assistant.iniciar(this)
        window.statusBarColor = ReactorView.FONDO
        window.navigationBarColor = ReactorView.FONDO
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)   // la cabecera ya trae hora y batería

        reactor = ReactorView(this)
        status = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(ReactorView.AZUL_CLARO)
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = Tema.pildora(this@MainActivity, ReactorView.AZUL)
        }
        // Barra de progreso de la descarga del modelo (solo visible mientras se descarga)
        barra = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(Tema.AMBAR)
            progressBackgroundTintList = ColorStateList.valueOf(Tema.transparente(Tema.AMBAR, 60))
        }
        detalle = TextView(this).apply {
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.argb(200, 159, 232, 255))
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        val estadoFila = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(2), dp(16), dp(6))
            addView(status, LinearLayout.LayoutParams(-2, -2))
            addView(barra, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(6) })
            addView(detalle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }

        // Conversación: lista de burbujas + pantalla de bienvenida con atajos cuando está vacía
        mensajes = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(10))
        }
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(mensajes)
        }
        vacio = ScrollView(this).apply { setBackgroundColor(0xF2030D1C.toInt()); addView(bienvenida()) }
        val centro = FrameLayout(this).apply {
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            addView(vacio, FrameLayout.LayoutParams(-1, -1))
        }

        input = EditText(this).apply {
            hint = HINT
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(185, 159, 232, 255))
            setPadding(dp(8), 0, dp(8), 0)
            background = null
        }
        micBtn = Button(this).apply { text = MIC; isEnabled = false }
        sendBtn = Button(this).apply { text = "➤ Enviar"; isEnabled = false }
        handsBtn = Button(this).apply { text = Tema.textoPestana("🎧", "Manos libres"); isEnabled = false }
        batBtn = Button(this).apply { text = "🔋  Batería" }
        Tema.circulo(micBtn, ReactorView.AZUL)
        Tema.boton(sendBtn, ReactorView.AZUL, 90)
        Tema.pestana(handsBtn, ReactorView.AZUL)
        val detener = Button(this).apply { text = "■ Detener"; setOnClickListener { Assistant.interrupt() } }
        Tema.boton(detener, ReactorView.ROJO, 70)
        val mas = Button(this).apply { text = "+" }
        Tema.circulo(mas, ReactorView.AZUL, tam = 36)
        onda = GlifoHud(this, true).apply { background = marco(); setOnClickListener { onMicClick() } }

        val caja = fila().apply {
            background = marco()
            setPadding(dp(5), 0, dp(8), 0)
            addView(mas, LinearLayout.LayoutParams(dp(34), dp(34)))
            addView(input, LinearLayout.LayoutParams(0, -1, 1f))
        }
        val entrada = fila().apply {
            addView(onda, LinearLayout.LayoutParams(dp(64), -1))
            addView(caja, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
            addView(micBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(handsBtn, LinearLayout.LayoutParams(dp(92), -1).apply { leftMargin = dp(4) })
            addView(sendBtn, LinearLayout.LayoutParams(dp(94), -1).apply { leftMargin = dp(4) })
            addView(detener, LinearLayout.LayoutParams(dp(98), -1).apply { leftMargin = dp(4) })
        }

        // Cabecera izquierda, centro con el reactor y fecha/clima a la derecha
        val marca = fila().apply {
            background = marco()
            setPadding(dp(8), 0, dp(8), 0)
            addView(GlifoHud(this@MainActivity, false), LinearLayout.LayoutParams(dp(30), dp(30)))
            addView(rotulo("JARVIS\nAUTOPILOT 2.0", 12f, ReactorView.AZUL_CLARO), LinearLayout.LayoutParams(0, -2, 1f))
        }
        medidores = MedidoresView(this).apply { background = marco() }
        val izquierda = columna().apply {
            addView(marca, LinearLayout.LayoutParams(-1, dp(40)))
            addView(medidores, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        status.textSize = 10f
        status.maxLines = 1
        detalle.maxLines = 1
        val centroArriba = columna().apply {
            addView(rotulo("\\\\  ASISTENTE PERSONAL AVANZADO  //", 10.5f, ReactorView.AZUL))
            addView(reactor, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        estadoFila.setPadding(dp(4), 0, dp(4), 0)
        status.setPadding(dp(10), dp(1), dp(10), dp(1))
        reloj = rotulo("", 13f, Color.WHITE).apply { background = marco() }
        clima = rotulo("", 12f, Color.WHITE).apply { background = marco(); setOnClickListener { elegirCiudad() } }
        val derecha = columna().apply {
            addView(reloj, LinearLayout.LayoutParams(-1, dp(40)))
            addView(clima, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val arriba = fila().apply {
            addView(izquierda, LinearLayout.LayoutParams(0, -1, 0.30f))
            addView(centroArriba, LinearLayout.LayoutParams(0, -1, 0.40f))
            addView(derecha, LinearLayout.LayoutParams(0, -1, 0.30f))
        }

        // Chat y accesos rápidos
        centro.background = marco()
        centro.setPadding(dp(5), dp(4), dp(5), dp(4))
        mas.setOnClickListener {
            val ver = vacio.visibility != View.VISIBLE
            vacio.visibility = if (ver) View.VISIBLE else View.GONE
            if (ver) vacio.bringToFront()
        }
        val accesos = columna().apply { addView(rotulo("ACCESOS RÁPIDOS »", 10f, ReactorView.AZUL)) }
        fun acceso(b: Button, accion: () -> Unit) {
            b.isAllCaps = false
            b.setTextColor(Color.WHITE)
            b.background = android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(0x5518B6FF))).apply {
                setLayerGravity(0, Gravity.BOTTOM); setLayerHeight(0, dp(1))      // solo una línea separadora
            }
            b.stateListAnimator = null
            b.setPadding(dp(4), 0, 0, 0)
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11f)
            b.gravity = Gravity.CENTER_VERTICAL
            b.minHeight = 0; b.minimumHeight = 0
            b.setOnClickListener { accion() }
            accesos.addView(b, LinearLayout.LayoutParams(-1, dp(22)))
        }
        fun nuevo(t: String) = Button(this).apply { text = t }
        acceso(nuevo("🧠  Modelos")) { startActivity(Intent(this, ModelosActivity::class.java)) }
        acceso(nuevo("📋  Tareas")) { startActivity(Intent(this, TareasActivity::class.java)) }
        acceso(nuevo("🎵  Música")) { abrirApp(Intent.CATEGORY_APP_MUSIC) }
        acceso(nuevo("🖼  Galería")) { abrirApp(Intent.CATEGORY_APP_GALLERY) }
        acceso(nuevo("⚙  Configuración")) { configuracion() }
        acceso(nuevo("🥊  Boxeo")) { val r = Boxeo.abrir(this); r.despues?.invoke() ?: Toast.makeText(this, r.texto, Toast.LENGTH_LONG).show() }
        acceso(batBtn) { ahorroBateria() }
        val lateral = ScrollView(this).apply { background = marco(); setPadding(dp(6), dp(3), dp(6), dp(3)); addView(accesos) }
        val medio = fila().apply {
            addView(columna().apply {
                addView(estadoFila, LinearLayout.LayoutParams(-1, -2))
                addView(centro, LinearLayout.LayoutParams(-1, 0, 1f))
            }, LinearLayout.LayoutParams(0, -1, 0.80f))
            addView(lateral, LinearLayout.LayoutParams(0, -1, 0.20f))
        }

        recursos = rotulo("", 11f, Color.WHITE).apply { setOnClickListener { detalleRecursos() } }
        val apagar = GlifoHud(this, false, true).apply { contentDescription = "Apagar Jarvis"; setOnClickListener { confirmarApagado() } }
        val abajo = fila().apply {
            background = marco()
            addView(recursos, LinearLayout.LayoutParams(0, -2, 1f))
            addView(apagar, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(8) })
        }

        val root = columna().apply {
            background = Tema.fondo()
            setPadding(dp(6), dp(4), dp(6), dp(4))
            addView(arriba, LinearLayout.LayoutParams(-1, 0, 0.55f))
            addView(medio, LinearLayout.LayoutParams(-1, 0, 0.45f))
            addView(entrada, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(3) })
            addView(abajo, LinearLayout.LayoutParams(-1, dp(34)).apply { topMargin = dp(3) })
        }
        setContentView(root)
        recibirEnlace(intent)
        pintarEstado(Assistant.estadoTexto)

        sendBtn.setOnClickListener { send() }
        micBtn.setOnClickListener { onMicClick() }
        handsBtn.setOnClickListener { HandsFree.vigiaPedida = false; onManosLibres() }
        // Pulsación larga = escucha activa ("Oye Jarvis" + poder cortarlo hablando)
        handsBtn.setOnLongClickListener {
            if (HandsFree.activo) HandsFree.cambiarVigia(!HandsFree.vigia)
            else { HandsFree.vigiaPedida = true; onManosLibres() }
            true
        }
        // Se puede escribir desde el primer momento; enviar sigue esperando a que haya modelo
        input.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { if (sendBtn.isEnabled) send(); true } else false }
        input.setOnClickListener {
            input.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun marco() = MarcoHud(resources.displayMetrics.density)
    private fun fila() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun columna() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun rotulo(t: String, tam: Float, color: Int) = TextView(this).apply {
        text = t
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, tam)   // no crece con la letra del sistema
        setTextColor(color)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
    }

    private fun refrescarPaneles() {
        val d = DatosEquipo.leer(this)
        medidores.datos = d
        val es = java.util.Locale("es")
        reloj.text = java.text.SimpleDateFormat("EEE, d MMM  |  HH:mm", es).format(java.util.Date()) + "  |  🔋${d.bateria}%"
        val estado = when (Termico.nivel(this)) {
            Termico.NORMAL -> "✅ Temperatura normal"
            Termico.TIBIO -> "Teléfono tibio"
            Termico.CALIENTE -> "⚠ Caliente"
            else -> "⛔ Muy caliente"
        }
        recursos.text = "▲ RECURSOS   |   Temp. %.1f°C   |   Batería %d%%   |   Uso %d%% (%.0f GB libres)   |   %s"
            .format(d.grados, d.bateria, d.disco, d.libreGb, estado)
        val app = applicationContext
        if (Clima.ciudad(app).isEmpty()) { clima.text = "CLIMA (opcional)\n\nToca para elegir tu ciudad"; return }
        Thread {
            val p = Clima.leer(app)
            tic.post {
                clima.text = if (p == null) "CLIMA\n\nSin conexión o ciudad no encontrada"
                else "CLIMA · ${p.ciudad}\n${p.icono}  ${p.grados}°C  ${p.texto}\n\n" +
                    p.dias.joinToString("   ") { "${it.nombre} ${it.icono}" } + "\n" +
                    p.dias.joinToString("   ") { "${it.max}°/${it.min}°" }
            }
        }.start()
    }

    private fun elegirCiudad() {
        val campo = EditText(this).apply { setText(Clima.ciudad(this@MainActivity).ifEmpty { "Buenos Aires" }) }
        android.app.AlertDialog.Builder(this).setTitle("Ciudad del clima (usa internet)").setView(campo)
            .setPositiveButton("Guardar") { _, _ -> Clima.fijarCiudad(this, campo.text.toString()); refrescarPaneles() }
            .setNegativeButton("Desactivar") { _, _ -> Clima.fijarCiudad(this, ""); refrescarPaneles() }
            .show()
    }

    private fun abrirApp(categoria: String) {
        try {
            startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, categoria).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, "No encontré una app para eso.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun configuracion() {
        android.app.AlertDialog.Builder(this).setTitle("Configuración")
            .setItems(arrayOf("Ajustes de voz", "Permisos y app (Android)")) { _, i ->
                if (i == 0) Assistant.enviarTexto("ajustes de voz")
                else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
            }.show()
    }

    private fun detalleRecursos() {
        val d = DatosEquipo.leer(this)
        android.app.AlertDialog.Builder(this).setTitle("Recursos del dispositivo")
            .setMessage("RAM usada: ${d.ram}%\nDisco usado: ${d.disco}%\n" + Termico.descripcion(this))
            .setPositiveButton("Cerrar", null).show()
    }

    private fun confirmarApagado() {
        android.app.AlertDialog.Builder(this).setMessage("¿Apagar Jarvis? Se detiene el motor y el manos libres.")
            .setPositiveButton("Apagar") { _, _ ->
                HandsFree.desactivar(null)
                Assistant.interrupt()
                EngineManager.apagarYa()
                JarvisService.detener(this)
                finishAndRemoveTask()
            }.setNegativeButton("Cancelar", null).show()
    }

    /** Pantalla de bienvenida: saludo y atajos para empezar. */
    private fun bienvenida(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        col.addView(TextView(this).apply {
            text = "Estoy preparado. ¿En qué puedo ayudarte?"
            textSize = 16f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(ReactorView.AZUL)
            gravity = Gravity.CENTER
        })
        col.addView(TextView(this).apply {
            text = "Escríbeme, háblame o toca un atajo"
            textSize = 13f
            setTextColor(Color.argb(210, 159, 232, 255))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(14))
        })
        atajos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(atajos, LinearLayout.LayoutParams(-1, -2))
        col.addView(TextView(this).apply {
            text = "Tip: mantén pulsado 🎧 para la escucha activa («Oye Jarvis»)"
            textSize = 11.5f
            setTextColor(Color.argb(190, 159, 232, 255))
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        })
        return col
    }

    private fun prefsAtajos() = getSharedPreferences("atajos", MODE_PRIVATE)

    /** Atajos de la bienvenida: el primero depende de la hora y el resto se ordena por los que más usas. */
    private fun llenarAtajos() {
        atajos.removeAllViews()
        fun enviar(t: String) {
            if (Assistant.modeloListo) Assistant.enviarTexto(t) else Toast.makeText(this, "Jarvis está arrancando, un momento…", Toast.LENGTH_SHORT).show()
        }
        fun escribir(t: String) { input.setText(t); input.setSelection(t.length); input.requestFocus() }
        val hora = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        class Atajo(val id: String, val texto: String, val accion: () -> Unit)
        val porHora = when {
            hora in 5..11 -> Atajo("hora_manana", "☀️  Buenos días: resumen de mi día") {
                enviar("Buenos días. Dame un resumen breve del día: la fecha, mis tareas pendientes y las noticias principales de Argentina.") }
            hora in 12..19 -> Atajo("hora_tarde", "⏳  ¿Qué me queda pendiente hoy?") {
                enviar("¿Qué tareas o recordatorios me quedan pendientes para hoy?") }
            else -> Atajo("hora_noche", "🌙  Ayúdame a planificar mañana") { escribir("Ayúdame a planificar mañana: ") }
        }
        val fijos = listOf(
            Atajo("noticias", "📰  Noticias de hoy en Argentina") { enviar("¿Cuáles son las noticias de hoy en Argentina?") },
            Atajo("investiga", "🔎  Investiga un tema…") { escribir("Investiga ") },
            Atajo("presentacion", "📊  Haz una presentación sobre…") { escribir("Haz una presentación sobre ") },
            Atajo("imagen", "🖼  Genera una imagen de…") { escribir("Genera una imagen de ") }
        )
        val p = prefsAtajos()
        val ordenados = fijos.sortedByDescending { p.getInt(it.id, 0) }   // sortedBy es estable: sin uso, queda el orden de siempre
        (listOf(porHora) + ordenados).forEachIndexed { i, a ->
            val b = Button(this).apply { text = a.texto; textSize = 13f }
            Tema.boton(b, if (i == 0) Tema.VERDE else ReactorView.AZUL, if (i == 0) 60 else 35)
            b.setOnClickListener {
                p.edit().putInt(a.id, p.getInt(a.id, 0) + 1).apply()
                a.accion()
            }
            atajos.addView(b, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(3), 0, dp(3)) })
        }
    }

    /** Botón con borde de neón del color de acento (azul o rojo). */
    private fun estilo(b: Button, acento: Int) { Tema.boton(b, acento); Tema.compacto(b, 12f) }

    private fun copiar(t: CharSequence) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Jarvis", t))
        Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show()
    }

    // ---------- Burbujas ----------

    /** Con conversación en pantalla el reactor se achica para dar más lugar al chat. */
    private fun ajustarReactor() {}   // en horizontal el reactor ocupa siempre su panel

    private fun cerrarBurbuja() {
        if (burbuja != null && burbujaTipo == SISTEMA && burbuja?.text.isNullOrBlank()) mensajes.removeView(burbujaCont)
        burbuja = null
        burbujaCont = null
        burbujaTexto.setLength(0)
    }

    private fun nuevaBurbuja(tipo: Int) {
        cerrarBurbuja()
        burbujaTipo = tipo
        val tv = TextView(this).apply {
            textSize = if (tipo == SISTEMA) 11f else 14f
            setTextColor(ReactorView.TEXTO)
            setLinkTextColor(ReactorView.AZUL_CLARO)
            setOnLongClickListener { if (text.isNotBlank()) { copiar(text); true } else false }
        }
        val globo = columna().apply {
            setPadding(dp(12), dp(5), dp(12), dp(6))
            if (tipo != SISTEMA) {
                background = Tema.caja(this@MainActivity, Tema.transparente(ReactorView.AZUL, 22), Tema.transparente(ReactorView.AZUL, 130), 1, 12)
                addView(rotulo(if (tipo == USUARIO) "TÚ" else "JARVIS", 11f, ReactorView.AZUL).apply { gravity = Gravity.START })
            }
            addView(tv)
            if (tipo == JARVIS) addView(fila().apply {
                fun accion(t: String, f: () -> Unit) = addView(rotulo(t, 11f, ReactorView.AZUL_CLARO).apply {
                    setPadding(0, dp(4), dp(14), 0)
                    setOnClickListener { f() }
                })
                accion("📋 Copiar") { if (tv.text.isNotBlank()) copiar(tv.text) }
                accion("🔊 Repetir") { Assistant.repetirEnVoz(tv.text.toString()) }
            })
        }
        val cont = fila().apply {
            if (tipo != SISTEMA) addView(rotulo(if (tipo == USUARIO) "👤" else "J", 15f, Color.WHITE).apply {
                background = Tema.caja(this@MainActivity, Tema.transparente(ReactorView.AZUL, 40), ReactorView.AZUL, 2, 18)
            }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(8) })
            addView(globo, LinearLayout.LayoutParams(0, -2, 1f))
            visibility = if (tipo == SISTEMA) View.GONE else View.VISIBLE
        }
        mensajes.addView(cont, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(5), dp(10), dp(5)) })
        if (tipo != SISTEMA) { Tema.aparecer(cont); vacio.visibility = View.GONE; ajustarReactor() }
        while (mensajes.childCount > 80) mensajes.removeViewAt(0)
        burbuja = tv
        burbujaCont = cont
        if (tipo == JARVIS) tv.text = "…"
    }

    private fun anadir(t: String) {
        if (burbuja == null) nuevaBurbuja(SISTEMA)
        val tv = burbuja ?: return
        burbujaTexto.append(t)
        val limpio = burbujaTexto.toString().trim()
        if (limpio.isEmpty()) {
            if (burbujaTipo == JARVIS) tv.text = "…"
            return
        }
        burbujaCont?.visibility = View.VISIBLE
        if (limpio.contains("http")) {
            val sp = android.text.SpannableString(limpio)
            android.text.util.Linkify.addLinks(sp, android.text.util.Linkify.WEB_URLS)
            tv.text = sp
            tv.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        } else {
            tv.text = limpio
        }
    }

    /** Reparte el texto que llega: cada "Tú:" o "Jarvis:" al inicio de línea abre una burbuja nueva. */
    private fun alimentar(t: String) {
        if (t.isEmpty()) return
        val pre = if (inicioLinea) "\n" else ""
        val s = pre + t
        inicioLinea = s.endsWith("\n")
        var desde = pre.length
        for (m in ETIQUETA.findAll(s)) {
            if (m.range.first > desde) anadir(s.substring(desde, m.range.first))
            nuevaBurbuja(when (m.groupValues[1]) { "Tú" -> USUARIO; "Memoria" -> SISTEMA; else -> JARVIS })
            desde = m.range.last + 1
        }
        if (desde < s.length) anadir(s.substring(desde))
    }

    /** Si estás leyendo mensajes viejos no te arrastra al final; si estás abajo, te acompaña. */
    private fun alFinal(): Boolean {
        val h = scroll.getChildAt(0) ?: return true
        return h.bottom - (scroll.height + scroll.scrollY) < dp(120)
    }

    private fun pintarEstado(s0: String) {
        var s = s0
        var extra = ""
        // "Jarvis listo · primera palabra 1.2 s · 8.5 tok/s · hilos…": la métrica va en una línea chica aparte
        val corte = s.indexOf(" · ")
        if (s.startsWith("Jarvis listo") && corte > 0) { extra = s.substring(corte + 3).replace(" · ", "  ·  "); s = s.substring(0, corte) }
        val descarga = if (s.contains("Descargando", true)) Regex("""(\d{1,3}) ?%""").find(s)?.groupValues?.get(1)?.toIntOrNull() else null
        if (descarga != null) {
            val ahora = android.os.SystemClock.elapsedRealtime()
            if (descargaPct0 < 0 || descarga < descargaPct0) { descargaPct0 = descarga; descargaDesde = ahora }
            val seg = (ahora - descargaDesde) / 1000f
            val ritmo = if (seg > 5f && descarga > descargaPct0) (descarga - descargaPct0) / seg else 0f
            extra = if (ritmo > 0f) {
                val min = ((100 - descarga) / ritmo / 60f)
                "Primera vez: el modelo se baja una sola vez · " + (if (min < 1f) "menos de 1 min" else "~%.0f min".format(min)) + " restantes"
            } else "Primera vez: el modelo se baja una sola vez. Jarvis estará listo al terminar."
            barra.progress = descarga
            barra.visibility = View.VISIBLE
        } else {
            barra.visibility = View.GONE
            descargaPct0 = -1
        }
        detalle.text = extra
        detalle.visibility = if (extra.isEmpty()) View.GONE else View.VISIBLE
        val color = when {
            s.contains("Escuch", true) -> ReactorView.ROJO
            s.contains("Respond", true) || s.contains("Pensando", true) || s.contains("Buscando", true) ||
                s.contains("arranc", true) || s.contains("Reinici", true) || s.contains("Cargando", true) ||
                s.contains("Descargando", true) -> Tema.AMBAR
            s.contains("listo", true) -> Tema.VERDE
            else -> ReactorView.AZUL_CLARO
        }
        val sp = android.text.SpannableStringBuilder("● ").append(s.ifBlank { "…" })
        sp.setSpan(ForegroundColorSpan(color), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        status.text = sp
        status.background = Tema.pildora(this, color)
    }

    // ---------- Ciclo de vida ----------

    /** Conversación que ya está dibujada al salir (null en una pantalla recién creada). */
    private var pintado: String? = null

    override fun onStart() {
        super.onStart()
        Assistant.ui = this
        Assistant.visible = true
        tic.removeCallbacks(actualizarPaneles); tic.post(actualizarPaneles)
        // Reconstruir la conversación cuesta tiempo: solo si cambió mientras la pantalla no estaba a la vista
        if (pintado != Assistant.transcript.toString() || mensajes.childCount == 0) {
            // Repintar lo ocurrido mientras la pantalla no estaba a la vista
            mensajes.removeAllViews()
            burbuja = null; burbujaCont = null; burbujaTexto.setLength(0); inicioLinea = true
            val previo = Assistant.transcript.toString().takeLast(8_000)
            vacio.visibility = if (previo.isBlank()) View.VISIBLE else View.GONE
            llenarAtajos()
            ajustarReactor()
            alimentar(previo)
            scroll.post { irAlFinal() }
        }
        pintarEstado(Assistant.estadoTexto)
        manosLibres(HandsFree.activo)
        pulso?.resume()
        EngineManager.retener()                       // mientras la pantalla está visible, el motor no se apaga
        JarvisService.iniciar(this, HandsFree.activo) // servicio en primer plano (solo se puede arrancar con la app visible)
        if (Assistant.modeloListo) habilitar()
        if (Assistant.listo) Assistant.despertar() else Assistant.arrancar()
    }

    override fun onStop() {
        super.onStop()
        tic.removeCallbacks(actualizarPaneles)
        pulso?.pause()
        pulsoManos?.pause()
        pintado = Assistant.transcript.toString()
        Assistant.guardarTranscript(true)        // al salir queda guardado lo que se veía (por si Android cierra la app)
        Assistant.visible = false
        Assistant.ui = null
        EngineManager.soltar()
        // Sin manos libres no hay micrófono en segundo plano; la respuesta y la voz sí pueden seguir
        if (!HandsFree.activo) Assistant.voiceIn.cancel()
    }

    // ---------- Botones ----------

    private fun send() {
        val t = input.text.toString()
        if (Assistant.enviarTexto(t)) input.setText("")
    }

    private fun tieneMicrofono() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun onMicClick() {
        Assistant.alternarMicrofono(tieneMicrofono()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    private fun onManosLibres() {
        if (HandsFree.activo) { HandsFree.desactivar("Manos libres desactivado."); return }
        if (!tieneMicrofono()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_MANOS_LIBRES)
            return
        }
        pasoNotificaciones()
    }

    /** Android 13+: sin este permiso no se ve la notificación (con sus botones Detener/Interrumpir). */
    private fun pasoNotificaciones() {
        if (Build.VERSION.SDK_INT >= 33 && !pidioNotificaciones &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pidioNotificaciones = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
            return
        }
        HandsFree.activar(this)
    }

    /** Abre la lista de apps con ahorro de batería para que el usuario elija "Sin restricciones". */
    private fun ahorroBateria() {
        Toast.makeText(this, "Busca J.A.R.V.I.S. y elige «Sin restricciones» o «No optimizar».", Toast.LENGTH_LONG).show()
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_MIC -> if (ok) Assistant.voiceIn.start() else Assistant.toast("Sin permiso de micrófono no puedo escucharte.")
            REQ_MIC_MANOS_LIBRES ->
                if (ok) pasoNotificaciones() else Assistant.toast("Sin permiso de micrófono no hay manos libres.")
            REQ_NOTIF -> HandsFree.activar(this)   // con o sin notificación visible, el servicio funciona
            REQ_CONTACTOS -> Assistant.permisoResultado(ok)
        }
    }

    // ---------- Assistant.Ui (siempre en el hilo principal) ----------

    override fun texto(t: String) {
        val abajo = alFinal()
        alimentar(t)
        if (abajo) scroll.post { irAlFinal() }
    }

    private var borradorVista: TextView? = null

    override fun borrador(t: String) {
        if (t.isEmpty()) {
            borradorVista?.let { mensajes.removeView(it) }
            borradorVista = null
            return
        }
        val abajo = alFinal()
        val tv = borradorVista ?: TextView(this).apply {
            textSize = 15.5f
            setTextColor(ReactorView.TEXTO)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = Tema.caja(this@MainActivity, Tema.transparente(ReactorView.AZUL, 26), Tema.transparente(ReactorView.AZUL, 120), 1, 18)
            setOnClickListener { Assistant.interrupt() }
        }.also {
            mensajes.addView(it, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(10), dp(5), dp(10), dp(5)) })
            borradorVista = it
            vacio.visibility = View.GONE
            ajustarReactor()
        }
        tv.text = "$t ▌\n(toca para detener)"
        if (abajo) scroll.post { irAlFinal() }
    }

    override fun estado(s: String) { pintarEstado(s) }

    override fun escuchando(on: Boolean) {
        onda.activo = on
        micBtn.text = if (on) STOP else MIC
        Tema.circulo(micBtn, if (on) ReactorView.ROJO else ReactorView.AZUL, lleno = on)   // rojo y latiendo mientras escucha
        micBtn.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(4) }
        pulso?.cancel()
        micBtn.alpha = 1f
        if (on) pulso = android.animation.ObjectAnimator.ofFloat(micBtn, "alpha", 1f, 0.45f).apply {
            duration = 650; repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE; start()
        }
        input.hint = if (on) "Escuchando…" else HINT
    }

    override fun parcial(t: String) {
        input.setText(t)
        input.setSelection(t.length)
    }

    /** Tres estados: apagado (azul), manos libres (rojo) y escucha activa (verde, latiendo). */
    override fun manosLibres(on: Boolean) {
        val vigia = on && HandsFree.vigia
        handsBtn.text = when {
            vigia -> Tema.textoPestana("👂", "Escucha activa")
            on -> Tema.textoPestana("🎧", "Manos libres ON")
            else -> Tema.textoPestana("🎧", "Manos libres")
        }
        Tema.pestana(handsBtn, if (vigia) Tema.VERDE else if (on) ReactorView.ROJO else ReactorView.AZUL)
        pulsoManos?.cancel()
        handsBtn.alpha = 1f
        if (on) pulsoManos = android.animation.ObjectAnimator.ofFloat(handsBtn, "alpha", 1f, 0.6f).apply {
            duration = if (vigia) 1100 else 800; repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE; start()
        }
    }

    /** Baja hasta el último mensaje sin mover el foco (fullScroll podía quitárselo al campo de texto). */
    private fun irAlFinal() { scroll.scrollTo(0, mensajes.bottom) }

    override fun habilitar() {
        input.isEnabled = true
        sendBtn.isEnabled = true
        micBtn.isEnabled = true
        handsBtn.isEnabled = true
    }

    override fun pedirPermiso(permiso: String) {
        requestPermissions(arrayOf(permiso), REQ_CONTACTOS)
    }

    private companion object {
        const val REQ_MIC = 1
        const val REQ_CONTACTOS = 2
        const val REQ_MIC_MANOS_LIBRES = 3
        const val REQ_NOTIF = 4
        const val SISTEMA = 0
        const val USUARIO = 1
        const val JARVIS = 2
        const val MIC = "🎤"
        const val STOP = "⏹"
        const val HINT = "Escribe a Jarvis…"
        val ETIQUETA = Regex("""\n(Tú|Jarvis|Memoria): ?""")
    }
}
