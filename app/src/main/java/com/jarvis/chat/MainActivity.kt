package com.jarvis.chat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import android.provider.CalendarContract
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Editable
import android.text.TextWatcher
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BG = Color.parseColor("#02060B")
private val PANEL = Color.parseColor("#071626")
private val TEXT = Color.parseColor("#D9F2FF")
private val MUTE = Color.parseColor("#7FCBFA")
private val USER = Color.parseColor("#078DEB")
private val USER_TEXT = Color.parseColor("#FFFFFF")
private val ERR = Color.parseColor("#FF7D91")

private val PRESETS = listOf(
    Triple("Gemini (con plan gratuito)", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
    Triple("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    Triple("Anthropic (Claude)", "https://api.anthropic.com/v1", "claude-sonnet-5-5"),
    Triple("Jarvis local (en este teléfono)", "http://127.0.0.1:8001/v1", ""),
    Triple("Personalizado", "", "")
)

private const val SYSTEM =
    "Eres Jarvis, un asistente personal que vive en el celular del usuario. " +
    "Responde en español, de forma clara y breve, salvo que te pidan otra cosa. " +
    "Tienes herramientas para buscar en internet, leer páginas, abrir apps y enlaces, " +
    "crear alarmas, temporizadores, eventos de calendario, borradores de correo y abrir mapas. " +
    "Úsalas cuando ayuden. Después de buscar, resume lo encontrado e indica la fuente. " +
    "También llevas la lista de pendientes del usuario, lees su calendario y lo pones al tanto " +
    "con un resumen de clima, agenda, pendientes y noticias."

class MainActivity : Activity() {
    private lateinit var log: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var status: TextView
    private var history = JSONArray()
    private var freshChat = true
    private var busy = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var fromVoice = false
    private val prefs by lazy { getSharedPreferences("jarvis", MODE_PRIVATE) }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, r: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(2, 6, 11)
        window.navigationBarColor = Color.rgb(2, 6, 11)
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            fitsSystemWindows = true
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }

        fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
        fun hudPanel() = GradientDrawable().apply {
            setColor(Color.argb(225, 3, 15, 28))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.rgb(0, 117, 196))
        }
        fun hudButton(text: String, action: () -> Unit) = Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 12f
            setTextColor(TEXT)
            background = GradientDrawable().apply {
                setColor(Color.rgb(5, 24, 41)); cornerRadius = dp(9).toFloat()
                setStroke(dp(1), Color.rgb(0, 105, 180))
            }
            minWidth = 0; minimumWidth = 0
            setPadding(dp(8), dp(2), dp(8), dp(2))
            stateListAnimator = null
            setOnClickListener { action() }
        }

        // Encabezado HUD
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = hudPanel()
            setPadding(dp(14), dp(8), dp(8), dp(8))
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(label("J.A.R.V.I.S.", 20f, TEXT, true))
        heading.addView(label("ASISTENTE PERSONAL · INTERFAZ ACTIVA", 9f, MUTE))
        header.addView(heading, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        status = label("Inicializando…", 11f, MUTE)
        status.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        header.addView(status)
        val settingsButton = hudButton("⚙") { settings() }
        header.addView(settingsButton, LinearLayout.LayoutParams(dp(44), dp(42)).apply { leftMargin = dp(5) })
        root.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
        setStatus("Listo")

        // Núcleo holográfico central, adaptado a pantalla vertical
        val coreWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = hudPanel()
            setPadding(dp(8), dp(10), dp(8), dp(10))
        }
        val core = TextView(this).apply {
                        // Un núcleo compacto para móvil; el texto horizontal se mantiene en pantallas anchas.
            text = "J A R V I S"
            gravity = Gravity.CENTER
            textSize = 19f
            letterSpacing = 0.18f
            setTextColor(Color.WHITE)
            setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(2, 19, 39), Color.rgb(0, 71, 132), Color.rgb(2, 10, 20))).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.rgb(31, 166, 255))
            }
            elevation = dp(8).toFloat()
        }
        coreWrap.addView(core, LinearLayout.LayoutParams(dp(132), dp(132)))
        coreWrap.addView(label("S I S T E M A   A C T I V O", 10f, Color.rgb(71, 190, 255), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(1))
        })
        coreWrap.addView(label("Núcleo de asistencia", 10f, MUTE).apply { gravity = Gravity.CENTER })
        root.addView(coreWrap, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })

        // Indicadores visuales de referencia; no fingen lecturas reales del hardware.
        val system = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = hudPanel()
            setPadding(dp(5), dp(8), dp(5), dp(8))
        }
        val indicators = listOf("● VOZ", "◇ IA", "◈ HERRAMIENTAS")
        indicators.forEachIndexed { index, item ->
            val cell = label(item, 10f, if (index == 0) Color.rgb(65, 201, 255) else MUTE, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(2), 0, dp(2), 0)
            }
            system.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        root.addView(system, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })

        // Accesos rápidos conservan acciones reales ya presentes en la aplicación.
        val shortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        lateinit var voiceToggle: Button
        shortcuts.addView(hudButton("🎙 HABLAR") { listen() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(4) })
        shortcuts.addView(hudButton("＋ NUEVO") { newChat() }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
        voiceToggle = hudButton(if (speakOn()) "🔊 VOZ" else "🔇 VOZ") {
            prefs.edit().putBoolean("speak", !speakOn()).apply()
            voiceToggle.text = if (speakOn()) "🔊 VOZ" else "🔇 VOZ"
            if (!speakOn()) tts?.stop()
        }
        shortcuts.addView(voiceToggle, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(4) })
        root.addView(shortcuts, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })

        // Conversación
        scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }
        log = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(12))
        }
        scroll.addView(log)

        // Entrada inferior estilo panel tecnológico
        val inputPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = hudPanel()
            setPadding(dp(8), dp(5), dp(7), dp(5))
        }
        input = EditText(this).apply {
            hint = "Escribe una orden para Jarvis…"
            setHintTextColor(Color.rgb(93, 142, 174))
            setTextColor(TEXT)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 4
            background = GradientDrawable().apply {
                setColor(Color.rgb(3, 12, 22)); cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(12, 72, 112))
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        sendBtn = Button(this).apply {
            textSize = 19f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(0, 156, 255), Color.rgb(0, 74, 155))).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(1), Color.rgb(91, 207, 255))
            }
            minWidth = 0; minHeight = 0; minimumWidth = 0; minimumHeight = 0
            setPadding(0, 0, 0, 0)
            stateListAnimator = null
            setOnClickListener { if (input.text.toString().trim().isEmpty()) listen() else send() }
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { refreshAction() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        refreshAction()
        inputPanel.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        inputPanel.addView(sendBtn, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(7) })

        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(label("CANAL SEGURO · ESPAÑOL", 9f, Color.rgb(44, 134, 190)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, dp(3))
        })
        root.addView(inputPanel)
        setContentView(root)

        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) {
                tts?.language = Locale.forLanguageTag("es-MX")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { runOnUiThread { setStatus("Hablando…") } }
                    override fun onDone(id: String?) {
                        runOnUiThread {
                            setStatus("Listo")
                            continueVoiceIfNeeded()
                        }
                    }
                    override fun onError(id: String?) {
                        runOnUiThread {
                            setStatus("Listo")
                            continueVoiceIfNeeded()
                        }
                    }
                })
                ttsReady = true
            }
        }
        welcome()
        if (serviceWanted()) startBg()
        handleIntent(intent)
    }

    private fun flat(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 20f
        minWidth = dp(48)
        minimumWidth = dp(48)
        setTextColor(TEXT)
        setBackgroundColor(Color.TRANSPARENT)
        setOnClickListener { action() }
    }

    private fun welcome() = hint(
        if ((prefs.getString("key", "") ?: "").isEmpty())
            "Toca Ajustes, elige un proveedor y pega tu API key para empezar."
        else "Escribe algo para empezar a hablar con Jarvis."
    )

    private fun hint(msg: String) {
        val tv = TextView(this).apply {
            text = msg
            setTextColor(MUTE)
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }
        log.addView(tv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun bubble(msg: String, user: Boolean): TextView {
        val tv = TextView(this).apply {
            text = msg
            textSize = 16f
            setTextIsSelectable(true)
            setTextColor(if (user) USER_TEXT else TEXT)
            background = GradientDrawable().apply { setColor(if (user) USER else PANEL); cornerRadius = dp(16).toFloat(); setStroke(dp(1), if (user) Color.rgb(44, 180, 255) else Color.rgb(0, 82, 130)) }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxWidth = (resources.displayMetrics.widthPixels * 0.85).toInt()
        }
        val lp = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = dp(8)
            gravity = if (user) Gravity.END else Gravity.START
        }
        log.addView(tv, lp)
        scrollDown()
        return tv
    }

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    // ---------- Memoria contextual local ----------
    private fun loadConversationContext(): JSONArray {
        val raw = prefs.getString("jarvis_recent_context", "[]") ?: "[]"
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun saveConversationContext() {
        val recent = JSONArray()
        val start = (history.length() - 6).coerceAtLeast(0)

        for (i in start until history.length()) {
            val item = history.optJSONObject(i) ?: continue
            val role = item.optString("role")
            if (role != "user" && role != "assistant") continue

            val content = item.optString("content").take(700)
            if (content.isNotBlank()) {
                recent.put(
                    JSONObject()
                        .put("role", role)
                        .put("content", content)
                )
            }
        }

        prefs.edit()
            .putString("jarvis_recent_context", recent.toString())
            .apply()
    }

    private fun newChat() {
        if (busy) return
        tts?.stop()
        history = JSONArray()
        freshChat = false
        prefs.edit().remove("jarvis_recent_context").apply()
        log.removeAllViews()
        welcome()
    }

    private fun settings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, PRESETS.map { it.first }
        )
        box.addView(spinner)
        fun field(label: String, key: String, def: String, secret: Boolean): EditText {
            val e = EditText(this)
            e.hint = label
            e.setText(prefs.getString(key, def))
            e.inputType = InputType.TYPE_CLASS_TEXT or
                (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
            box.addView(e)
            return e
        }
        val url = field("Dirección de la API", "url", PRESETS[0].second, false)
        val model = field("Modelo", "model", PRESETS[0].third, false)
        val key = field("API key", "key", "", true)
        val about = EditText(this)
        about.hint = "Sobre mí (opcional): datos y preferencias para Jarvis"
        about.setText(prefs.getString("about", ""))
        about.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        about.minLines = 3
        box.addView(about)
        val bg = android.widget.Switch(this)
        bg.text = "Jarvis siempre atento: di «Jarvis» y tu orden"
        bg.isChecked = prefs.getBoolean("bg", false)
        bg.setPadding(0, dp(16), 0, dp(8))
        box.addView(bg)
        val city = EditText(this)
        city.hint = "Tu ciudad (para el clima)"
        city.setText(prefs.getString("city", ""))
        box.addView(city)
        val topics = EditText(this)
        topics.hint = "Temas de noticias, separados por coma"
        topics.setText(prefs.getString("topics", ""))
        box.addView(topics)
        val briefHour = EditText(this)
        briefHour.hint = "Hora del resumen diario (0 a 23)"
        briefHour.inputType = InputType.TYPE_CLASS_NUMBER
        briefHour.setText(prefs.getString("brief_hour", "8"))
        box.addView(briefHour)
        val briefOn = android.widget.Switch(this)
        briefOn.text = "Resumen diario automático"
        briefOn.isChecked = prefs.getBoolean("brief_on", false)
        briefOn.setPadding(0, dp(12), 0, dp(8))
        box.addView(briefOn)
        val saved = url.text.toString()
        val idx = PRESETS.indexOfFirst { it.second == saved }
        spinner.setSelection(if (idx < 0) PRESETS.size - 1 else idx)
        var ready = false
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!ready) { ready = true; return }
                if (PRESETS[pos].second.isNotEmpty()) {
                    url.setText(PRESETS[pos].second)
                    model.setText(PRESETS[pos].third)
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        AlertDialog.Builder(this)
            .setTitle("Ajustes")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Guardar") { _, _ ->
                prefs.edit()
                    .putString("url", url.text.toString().trim().ifEmpty { PRESETS[0].second })
                    .putString("model", model.text.toString().trim())
                    .putString("key", key.text.toString().trim())
                    .putString("about", about.text.toString().trim())
                    .putBoolean("bg", bg.isChecked)
                    .putString("city", city.text.toString().trim())
                    .putString("topics", topics.text.toString().trim())
                    .putString("brief_hour", briefHour.text.toString().trim().ifEmpty { "8" })
                    .putBoolean("brief_on", briefOn.isChecked)
                    .apply()
                applyBackground()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun open(path: String, post: Boolean): HttpURLConnection {
        val base = (prefs.getString("url", PRESETS[0].second) ?: "").trimEnd('/')
        val key = prefs.getString("key", "") ?: ""
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 300000
        if (key.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer $key")
        if (post) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
        }
        return c
    }

    private fun pickModel(): String {
        val url = prefs.getString("url", PRESETS[0].second) ?: ""
        if (url.contains("127.0.0.1")) {
            return "/data/data/com.termux/files/home/jarvis-models/qwen3-0.6b-q4_k_m.gguf"
        }

        val saved = prefs.getString("model", PRESETS[0].third) ?: ""
        if (saved.isNotEmpty()) return saved
        return try {
            val c = open("/models", false)
            JSONObject(c.inputStream.bufferedReader().readText())
                .getJSONArray("data").getJSONObject(0).getString("id")
        } catch (e: Exception) {
            "default"
        }
    }


    // ---------- Memoria persistente de JARVIS ----------

    private fun savedMemories(): MutableList<String> {
        val raw = prefs.getString("jarvis_memories", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { i -> arr.getString(i) }
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    private fun saveMemories(items: List<String>) {
        val arr = JSONArray()
        items.takeLast(30).forEach { arr.put(it) }
        prefs.edit().putString("jarvis_memories", arr.toString()).apply()
    }

    private fun normKey(t: String): String =
        java.text.Normalizer.normalize(t.lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").trim()

    private fun rememberFact(key: String, entry: String) {
        val mem = savedMemories()
        mem.removeAll { normKey(it).startsWith(key) }
        mem.add(entry)
        saveMemories(mem)
    }

    private fun runDiagnostic() {
        Thread {
            val sb = StringBuilder("DIAGNÓSTICO J.A.R.V.I.S.\n")
            var fails = 0
            fun okL(t: String) { sb.append("✔ ").append(t).append("\n") }
            fun badL(t: String) { fails++; sb.append("✘ ").append(t).append("\n") }
            fun msgsOf(vararg p: Pair<String, String>): JSONArray {
                val a = JSONArray()
                for ((r, c) in p) a.put(JSONObject().put("role", r).put("content", c))
                return a
            }
            val base = (prefs.getString("url", PRESETS[0].second) ?: PRESETS[0].second).trimEnd('/')
            fun chat(msgs: JSONArray): String {
                val body = JSONObject()
                    .put("model", pickModel())
                    .put("messages", msgs)
                    .put("temperature", 0.2)
                    .put("max_tokens", 60)
                    .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
                val c = java.net.URL(base + "/chat/completions").openConnection() as java.net.HttpURLConnection
                c.requestMethod = "POST"
                c.setRequestProperty("Content-Type", "application/json")
                val key = prefs.getString("key", "") ?: ""
                if (key.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer " + key)
                c.doOutput = true
                c.connectTimeout = 5000
                c.readTimeout = 120000
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val txt = c.inputStream.bufferedReader().readText()
                c.disconnect()
                return JSONObject(txt).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content").trim()
            }

            // 1. Servidor
            try {
                val t0 = System.currentTimeMillis()
                val c = java.net.URL(base + "/models").openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 4000
                c.readTimeout = 6000
                val code = c.responseCode
                c.disconnect()
                if (code == 200) okL("Servidor " + base + " responde (" + (System.currentTimeMillis() - t0) + " ms)")
                else badL("Servidor " + base + " devolvió el código " + code)
            } catch (e: Exception) {
                badL("Servidor " + base + " no responde: " + e.message)
            }
            okL("Modelo que pide la app: " + pickModel().substringAfterLast('/'))

            // 2. Pruebas de chat reales
            try {
                val t0 = System.currentTimeMillis()
                val a = chat(msgsOf("system" to "Eres J.A.R.V.I.S. Responde corto.", "user" to "Respondé únicamente con la palabra AZUL."))
                if (a.lowercase().contains("azul")) okL("Chat, formato: \"" + a.take(40) + "\" (" + (System.currentTimeMillis() - t0) + " ms)")
                else badL("Chat, formato: respondió \"" + a.take(60) + "\"")
            } catch (e: Exception) {
                badL("Chat con el modelo falló: " + e.message)
            }
            try {
                val a = chat(msgsOf(
                    "system" to "Eres J.A.R.V.I.S. Responde corto.",
                    "user" to "Mi color favorito es el verde.",
                    "assistant" to "Entendido, tu color favorito es el verde.",
                    "user" to "¿Cuál es mi color favorito? Respondé solamente el color."))
                if (a.lowercase().contains("verde")) okL("Chat, recuerdo del contexto: \"" + a.take(40) + "\"")
                else badL("Chat, recuerdo del contexto: respondió \"" + a.take(60) + "\"")
            } catch (e: Exception) {
                badL("Chat de recuerdo falló: " + e.message)
            }

            // 3. Memoria permanente
            try {
                rememberFact("__diag__", "__diag__ ok")
                val found = savedMemories().any { it == "__diag__ ok" }
                val mem = savedMemories()
                mem.removeAll { it.startsWith("__diag__") }
                saveMemories(mem)
                if (found) okL("Memoria permanente: escribe y lee (" + mem.size + " recuerdos guardados)")
                else badL("Memoria permanente: no se pudo leer lo escrito")
            } catch (e: Exception) {
                badL("Memoria permanente falló: " + e.message)
            }

            // 4. Comandos resueltos por código
            try {
                val h = tryLocalCommand("hora")
                if (h != null && h.startsWith("Son las")) okL("Comando local, hora: " + h)
                else badL("Comando local, hora: no respondió (" + h + ")")
                val r = tryLocalCommand("¿Cuál es mi animal favorito?")
                if (r != null) okL("Datos personales resueltos por código: " + r)
                else badL("Una pregunta de datos personales llegó al modelo sin pasar por el código")
                val bt = tryDeviceCommand("batería")
                if (bt != null) okL("Batería: " + bt) else badL("Comando de batería no respondió")
            } catch (e: Exception) {
                badL("Comandos locales fallaron: " + e.message)
            }

            // 5. Voz
            if (ttsReady) okL("Voz (TTS) lista" + (if (speakOn()) "" else ", pero apagada en ajustes"))
            else badL("Voz (TTS) no está lista")
            if (android.speech.SpeechRecognizer.isRecognitionAvailable(this@MainActivity)) okL("Reconocimiento de voz disponible")
            else badL("No hay reconocimiento de voz")
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) okL("Permiso de micrófono concedido")
            else badL("Falta el permiso de micrófono")
            okL("Escucha de «Jarvis» en segundo plano: " + (if (prefs.getBoolean("bg", false)) "activada" else "desactivada"))
            okL("Modo conversación: " + (if (prefs.getBoolean("convo", false)) "activado" else "desactivado"))

            // 6. Dispositivo
            try {
                val am = getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                val mi = android.app.ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                okL("RAM libre del sistema: " + (mi.availMem / 1048576) + " MB de " + (mi.totalMem / 1048576) + " MB")
            } catch (e: Exception) {
                badL("No pude leer la RAM: " + e.message)
            }
            try {
                val cm = getSystemService(android.content.Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                val has = cm.cameraIdList.any {
                    cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
                if (has) okL("Linterna disponible") else badL("Este teléfono no tiene linterna")
            } catch (e: Exception) {
                badL("No pude comprobar la linterna: " + e.message)
            }
            try {
                val n = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).size
                if (n > 0) okL("Aplicaciones que puedo abrir: " + n) else badL("No detecto aplicaciones para abrir")
            } catch (e: Exception) {
                badL("No pude listar aplicaciones: " + e.message)
            }

            // 7. Contexto
            val saved = prefs.getString("jarvis_recent_context", "") ?: ""
            okL("Chat actual: " + history.length() + " mensajes; contexto guardado: " + (if (saved.isEmpty()) "vacío" else "sí"))

            sb.append("\n").append(if (fails == 0) "Todo en orden." else "Problemas detectados: " + fails + ".")
            val report = sb.toString()
            runOnUiThread {
                try {
                    val cb = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cb.setPrimaryClip(android.content.ClipData.newPlainText("diagnostico", report))
                } catch (e: Exception) {
                }
                bubble(report + "\n(Copiado al portapapeles.)", false)
                scrollDown()
            }
        }.start()
    }

    private var torchOn = false
    private var voiceTurn = false

    private fun tryDeviceCommand(raw: String): String? {
        val q = normKey(raw).replace(Regex("[¿?!¡.,]"), "").replace(Regex("\\s+"), " ").trim()
        val q2 = q.removePrefix("jarvis ").trim()
        if (q2.isBlank()) return null
        val am by lazy { getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }

        // Modo conversación continua
        if (Regex("(activa|activar|prende|prender|inicia|iniciar|pone|poner)( el)? modo conversacion").matchEntire(q2) != null) {
            prefs.edit().putBoolean("convo", true).apply()
            return "Modo conversación activado. Después de cada respuesta te escucho de nuevo. Decí «gracias» para terminar."
        }
        if (Regex("(desactiva|desactivar|apaga|apagar|termina|terminar|saca|sacar)( el)? modo conversacion").matchEntire(q2) != null) {
            prefs.edit().putBoolean("convo", false).apply()
            voiceTurn = false
            return "Modo conversación desactivado."
        }

        // Diagnóstico completo
        if (q2 in listOf("diagnostico", "diagnostico completo", "autodiagnostico", "ejecuta diagnostico", "ejecuta el diagnostico", "haz un diagnostico", "hace un diagnostico")) {
            runDiagnostic()
            return "Ejecutando el diagnóstico completo. Tarda unos segundos…"
        }

        // Batería
        if (q2 in listOf("bateria", "cuanta bateria tengo", "cuanta bateria me queda", "nivel de bateria", "como esta la bateria", "que bateria tengo")) {
            val i = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = i?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
            if (level < 0 || scale <= 0) return "No pude leer la batería."
            val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                status == android.os.BatteryManager.BATTERY_STATUS_FULL
            return "Tenés " + (level * 100 / scale) + "% de batería" + (if (charging) " y está cargando." else ".")
        }

        // Linterna
        val torchM = Regex("(prende|prender|enciende|encender|activa|activar|apaga|apagar|desactiva|desactivar)( la)? (linterna|flash)").matchEntire(q2)
        if (torchM != null || q2 == "linterna") {
            val on = if (torchM != null) {
                val v = torchM.groupValues[1]
                v.startsWith("pren") || v.startsWith("enc") || v.startsWith("activ")
            } else !torchOn
            return try {
                val cm = getSystemService(android.content.Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                val id = cm.cameraIdList.firstOrNull {
                    cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                } ?: return "Este teléfono no tiene linterna disponible."
                cm.setTorchMode(id, on)
                torchOn = on
                if (on) "Linterna encendida." else "Linterna apagada."
            } catch (e: Exception) {
                "No pude controlar la linterna: " + e.message
            }
        }

        // Volumen
        if (Regex("(sube|subi|subir|aumenta|aumentar) (el )?volumen").matchEntire(q2) != null || q2 == "mas volumen") {
            am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI)
            return "Subí el volumen."
        }
        if (Regex("(baja|bajar|disminuye|disminuir|reduce|reducir) (el )?volumen").matchEntire(q2) != null || q2 == "menos volumen") {
            am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI)
            return "Bajé el volumen."
        }
        val volM = Regex("(?:pone |poner |ajusta |ajustar )?(?:el )?volumen (?:al |a )?(\\d{1,3}) ?(?:%|por ciento)?").matchEntire(q2)
        if (volM != null) {
            val pct = volM.groupValues[1].toInt().coerceIn(0, 100)
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(max * pct / 100.0).toInt(), android.media.AudioManager.FLAG_SHOW_UI)
            return "Volumen al " + pct + "%."
        }

        // Temporizador
        val timerM = Regex("(?:(?:pone|poner|inicia|iniciar|activa|activar|crea|crear|configura|configurar|programa|programar) )?(?:un |el )?(?:temporizador|timer|cuenta regresiva)(?: de| por| para)? (\\d+) ?(horas?|hs|h|minutos?|mins?|m|segundos?|segs?|s)").matchEntire(q2)
        if (timerM != null) {
            val n = timerM.groupValues[1].toLongOrNull() ?: return "No entendí el tiempo del temporizador."
            val u = timerM.groupValues[2]
            val secs = if (u.startsWith("h")) n * 3600 else if (u.startsWith("m")) n * 60 else n
            if (secs < 1 || secs > 86400) return "El temporizador tiene que estar entre 1 segundo y 24 horas."
            pending.add(Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
                .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, secs.toInt())
                .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "Jarvis")
                .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true))
            return "Temporizador de " + n + " " + u + " iniciado."
        }

        // Alarma
        val alarmM = Regex("(?:(?:pone|poner|crea|crear|configura|configurar|activa|activar|programa|programar) (?:una )?)?(?:alarma|despertador|despertame)(?: para| a| de)?(?: las| la)? (\\d{1,2})(?::(\\d{2}))?(?: ?(am|pm|de la manana|de la tarde|de la noche))?").matchEntire(q2)
        if (alarmM != null) {
            var h = alarmM.groupValues[1].toInt()
            val m = alarmM.groupValues[2].ifEmpty { "0" }.toInt()
            val suf = alarmM.groupValues[3]
            if ((suf == "pm" || suf == "de la tarde" || suf == "de la noche") && h < 12) h += 12
            if ((suf == "am" || suf == "de la manana") && h == 12) h = 0
            if (h !in 0..23 || m !in 0..59) return "Esa hora no es válida."
            pending.add(Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
                .putExtra(android.provider.AlarmClock.EXTRA_HOUR, h)
                .putExtra(android.provider.AlarmClock.EXTRA_MINUTES, m)
                .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "Jarvis")
                .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true))
            return "Alarma programada a las " + "%02d:%02d".format(h, m) + "."
        }

        // Buscar en Google
        val searchQ = Regex("(?:busca|buscar) en google (.+)").matchEntire(q2)?.groupValues?.get(1)
            ?: Regex("googlea (.+)").matchEntire(q2)?.groupValues?.get(1)
            ?: Regex("(?:busca|buscar) (.+) en google").matchEntire(q2)?.groupValues?.get(1)
        if (searchQ != null) {
            pending.add(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(searchQ.trim()))))
            return "Buscando en Google: " + searchQ.trim() + "."
        }

        // Llamar a un número
        val callM = Regex("(?:llama|llamar|llamame|marca|marcar) (?:al |a )?([0-9][0-9 +-]{4,})").matchEntire(q2)
        if (callM != null) {
            val num = callM.groupValues[1].replace(" ", "").replace("-", "")
            pending.add(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + num)))
            return "Abriendo el marcador con " + num + ". Tocá llamar para confirmar."
        }

        return null
    }

    private fun tryMemoryCommand(raw: String): String? {
        val text = raw.trim()
        val lower = text.lowercase(Locale.ROOT)

        val savePrefixes = listOf(
            "recordá que ", "recorda que ", "recuerda que ",
            "recordá ", "recorda ", "recuerda ",
            "guardá en memoria ", "guarda en memoria ",
            "memoriza ", "memorizá "
        )
        val prefix = savePrefixes.firstOrNull { lower.startsWith(it) }
        if (prefix != null) {
            val item = text.substring(prefix.length).trim()
                .trimEnd('.', '!', '?')
            if (item.isBlank()) return "Decime qué querés que recuerde."
            val memories = savedMemories()
            val exists = memories.any { it.equals(item, ignoreCase = true) }
            if (!exists) memories.add(item)
            saveMemories(memories)
            return if (exists) "Eso ya estaba guardado en mi memoria."
                   else "Listo. Guardé en mi memoria: $item"
        }

        if (
            lower in listOf("qué recordás", "que recordas", "qué recuerdas",
                "que recuerdas", "mostrá mi memoria", "mostra mi memoria",
                "ver memoria", "mostrar memoria", "qué guardaste",
                "que guardaste", "mis recuerdos")
        ) {
            val memories = savedMemories()
            return if (memories.isEmpty()) {
                "Todavía no tengo recuerdos guardados. Podés decir: «Recordá que prefiero respuestas cortas»."
            } else {
                "Esto es lo que tengo guardado:\n" +
                    memories.mapIndexed { i, item -> "${i + 1}. $item" }.joinToString("\n")
            }
        }

        val clearAll = listOf("borrá toda mi memoria", "borra toda mi memoria",
            "olvidá todo", "olvida todo", "olvidá todo lo que recordás",
            "olvida todo lo que recordas")
        if (lower in clearAll) {
            saveMemories(emptyList())
            return "Listo. Borré todos los recuerdos guardados."
        }

        val forgetPrefixes = listOf("olvidá que ", "olvida que ",
            "olvidá ", "olvida ", "borrá de memoria ", "borra de memoria ")
        val forgetPrefix = forgetPrefixes.firstOrNull { lower.startsWith(it) }
        if (forgetPrefix != null) {
            val target = text.substring(forgetPrefix.length).trim()
                .trimEnd('.', '!', '?')
            if (target.isBlank()) return "Decime qué recuerdo querés borrar."
            val memories = savedMemories()
            val remaining = memories.filterNot { normKey(it) == normKey(target) }
            saveMemories(remaining)
            return if (remaining.size == memories.size)
                "No encontré un recuerdo que coincida con: $target"
            else "Listo. Eliminé el recuerdo indicado."
        }

        return null
    }

    private fun withSystem(): JSONArray {
        val local = (prefs.getString("url", PRESETS[0].second) ?: "").contains("127.0.0.1")
        val about = prefs.getString("about", "") ?: ""
        val memories = savedMemories()
        val now = SimpleDateFormat(
            "EEEE d 'de' MMMM yyyy, HH:mm (zzzz)",
            Locale.forLanguageTag("es-MX")
        ).format(Date())

        val memoryText = if (memories.isNotEmpty()) {
            "\n\nMemoria persistente del usuario (datos guardados explícitamente):\n" +
                memories.joinToString("\n") { "- " + it }
        } else ""

        val sys = if (local) {
            val localProfile = if (about.isNotBlank()) {
                "\n\nInformación del usuario proporcionada en la configuración. " +
                    "Úsala solo cuando sea pertinente y no la contradigas sin evidencia:\n" +
                    about.take(1800)
            } else {
                ""
            }

            "Eres J.A.R.V.I.S., un asistente personal que habla español. " +
                "Responde corto, en frases simples y sin markdown, porque se leerá en voz alta. " +
                "En cálculos y lógica resuelve paso a paso y termina con la respuesta final. " +
                "Usa la conversación anterior para responder sobre lo que el usuario ya dijo. " +
                "Si no sabes algo, dilo. " +
                localProfile +
                memoryText
        } else {
            var full = SYSTEM + "\n\nFecha y hora actual del usuario: " + now
            if (about.isNotEmpty()) full += "\n\nLo que sabes del usuario:\n" + about
            full + memoryText
        }

        if (freshChat) {
            if (history.length() == 0) {
                val context = loadConversationContext()
                for (i in 0 until context.length()) {
                    val item = context.optJSONObject(i) ?: continue
                    val role = item.optString("role")
                    if (role == "user" || role == "assistant") {
                        history.put(item)
                    }
                }
            }
            freshChat = false
        }

        val all = JSONArray().put(
            JSONObject().put("role", "system").put("content", sys)
        )
        if (local) {
            listOf(
                "user" to "Mi mascota se llama Toby.",
                "assistant" to "Entendido, tu mascota se llama Toby.",
                "user" to "¿Cómo se llama mi mascota?",
                "assistant" to "Toby.",
                "user" to "¿Cuál es mi deporte favorito?",
                "assistant" to "No me lo has dicho todavía.",
                "user" to "¿Cuál es mi comida favorita?",
                "assistant" to "No me lo has dicho todavía."
            ).forEach { (r, c) -> all.put(JSONObject().put("role", r).put("content", c)) }
        }
        // Qwen pequeño funciona mejor con contexto reciente y acotado.
        // Solo limita los mensajes enviados; no borra el historial guardado.
        var start = if (local) (history.length() - 8).coerceAtLeast(0) else 0
        if (local) {
            while (start < history.length() - 1 &&
                history.optJSONObject(start)?.optString("role") != "user") start++
        }
        for (i in start until history.length()) {
            all.put(history.get(i))
        }

        return all
    }

    // ---------- Estado y segundo plano ----------

    private fun setStatus(t: String) {
        status.text = t
        status.setTextColor(if (t == "Listo") MUTE else USER)
        JarvisService.busy = t != "Listo"
        if (t == "Listo") JarvisService.busyUntil = System.currentTimeMillis() + 1500
    }

    private fun refreshAction() {
        sendBtn.text = if (input.text.toString().trim().isEmpty()) "🎤" else "↑"
    }

    private fun setBusy(b: Boolean) {
        busy = b
        sendBtn.isEnabled = !b
        sendBtn.alpha = if (b) 0.5f else 1f
    }

    private fun handleIntent(i: Intent?) {
        val br = i?.getStringExtra("briefing")
        if (i != null && !br.isNullOrEmpty()) {
            i.removeExtra("briefing")
            input.post {
                if (history.length() == 0) log.removeAllViews()
                history.put(JSONObject().put("role", "user").put("content", "Dame mi resumen del día."))
                history.put(JSONObject().put("role", "assistant").put("content", br))
                bubble(br, false)
                speak(br)
            }
        }
        val cmd = i?.getStringExtra("command")
        if (i != null && !cmd.isNullOrEmpty()) {
            i.removeExtra("command")
            fromVoice = true
            input.post {
                if (busy) return@post
                input.setText(cmd)
                send()
            }
        }
        if (i?.getBooleanExtra("listen", false) == true) {
            i.removeExtra("listen")
            input.post { listen() }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun startBg() {
        val i = Intent(this, JarvisService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
    }

    private fun serviceWanted() = prefs.getBoolean("bg", false) || prefs.getBoolean("brief_on", false)

    private fun applyBackground() {
        if (!serviceWanted()) {
            stopService(Intent(this, JarvisService::class.java))
            return
        }
        val need = mutableListOf<String>()
        fun want(perm: String) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) need.add(perm)
        }
        if (prefs.getBoolean("bg", false)) want(android.Manifest.permission.RECORD_AUDIO)
        if (prefs.getBoolean("brief_on", false)) want(android.Manifest.permission.READ_CALENDAR)
        if (Build.VERSION.SDK_INT >= 33) want(android.Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 5)
        } else {
            startBg()
            if (prefs.getBoolean("bg", false)) askOverlay()
        }
    }

    private fun askOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 5 && serviceWanted()) {
            startBg()
            if (prefs.getBoolean("bg", false)) askOverlay()
        }
    }

    private fun ensureCalendar() {
        if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            runOnUiThread { requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR), 6) }
        }
    }

    // ---------- Voz ----------

    private fun speakOn() = prefs.getBoolean("speak", true)

    private fun continueVoiceIfNeeded() {
        if (!voiceTurn) return
        if (!prefs.getBoolean("convo", false) || !hasWindowFocus() || isFinishing) {
            voiceTurn = false
            return
        }

        voiceTurn = false
        input.postDelayed({
            if (!busy &&
                !isFinishing &&
                hasWindowFocus() &&
                prefs.getBoolean("convo", false)
            ) {
                listen()
            }
        }, 500)
    }

    private fun speak(t: String) {
        if (!speakOn() || !ttsReady) {
            continueVoiceIfNeeded()
            return
        }

        val result = tts?.speak(
            t.replace(Regex("[*#_`>]"), ""),
            TextToSpeech.QUEUE_FLUSH,
            null,
            "jv"
        )

        if (result == TextToSpeech.ERROR) {
            continueVoiceIfNeeded()
        }
    }

    private fun listen() {
        tts?.stop()
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-MX")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Habla con Jarvis")
        try {
            setStatus("Escuchando…")
            startActivityForResult(i, 77)
        } catch (e: Exception) {
            bubble("Tu celular no tiene reconocimiento de voz disponible.", false).setTextColor(ERR)
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77) setStatus("Listo")
        if (requestCode == 77 && resultCode == RESULT_OK) {
            val t = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
            val stopWords = listOf("gracias", "chau", "nada mas", "eso es todo", "termina", "terminar", "para", "listo", "ya esta", "adios")
            if (normKey(t).replace(Regex("[¿?!¡.,]"), "").trim() in stopWords) {
                voiceTurn = false
                bubble("Cuando quieras.", false)
                return
            }
            voiceTurn = true
            input.setText(t)
            send()
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        if (isFinishing) Engine.stop()
        super.onDestroy()
    }

    // ---------- Herramientas ----------

    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun num(desc: String) = JSONObject().put("type", "number").put("description", desc)

    private fun tool(name: String, desc: String, props: JSONObject, required: List<String>) =
        JSONObject().put("type", "function").put(
            "function", JSONObject().put("name", name).put("description", desc).put(
                "parameters", JSONObject().put("type", "object").put("properties", props)
                    .put("required", JSONArray(required))
            )
        )

    private fun tools() = JSONArray()
        .put(tool("web_search", "Busca en internet y devuelve los mejores resultados.",
            JSONObject().put("query", str("Qué buscar")), listOf("query")))
        .put(tool("fetch_url", "Descarga una página web y devuelve su texto.",
            JSONObject().put("url", str("Dirección completa")), listOf("url")))
        .put(tool("open_url", "Abre una dirección web en el navegador del celular.",
            JSONObject().put("url", str("Dirección completa")), listOf("url")))
        .put(tool("open_app", "Abre una app instalada, por su nombre.",
            JSONObject().put("name", str("Nombre de la app")), listOf("name")))
        .put(tool("set_alarm", "Crea una alarma.",
            JSONObject().put("hour", num("Hora, 0 a 23")).put("minute", num("Minuto, 0 a 59"))
                .put("label", str("Etiqueta")), listOf("hour", "minute")))
        .put(tool("set_timer", "Inicia un temporizador.",
            JSONObject().put("seconds", num("Duración en segundos")).put("label", str("Etiqueta")),
            listOf("seconds")))
        .put(tool("add_calendar_event", "Prepara un evento en el calendario; el usuario solo confirma.",
            JSONObject().put("title", str("Título"))
                .put("start", str("Inicio en hora local, formato yyyy-MM-dd'T'HH:mm"))
                .put("end", str("Fin, mismo formato (opcional)"))
                .put("location", str("Lugar (opcional)")), listOf("title", "start")))
        .put(tool("compose_email", "Prepara un correo en la app de correo; el usuario solo lo envía.",
            JSONObject().put("to", str("Destinatario (opcional)")).put("subject", str("Asunto"))
                .put("body", str("Texto")), listOf("subject", "body")))
        .put(tool("open_maps", "Busca un lugar o una ruta en el mapa.",
            JSONObject().put("query", str("Lugar o dirección")), listOf("query")))
        .put(tool("briefing", "Reúne clima, agenda, pendientes y noticias del usuario para ponerlo al tanto.",
            JSONObject().put("nota", str("Opcional")), listOf()))
        .put(tool("read_calendar", "Lee los próximos eventos del calendario del usuario.",
            JSONObject().put("days", num("Cuántos días hacia adelante, de 1 a 14")), listOf()))
        .put(tool("add_task", "Anota un pendiente en la lista del usuario.",
            JSONObject().put("text", str("El pendiente")), listOf("text")))
        .put(tool("list_tasks", "Muestra la lista de pendientes del usuario.",
            JSONObject().put("nota", str("Opcional")), listOf()))
        .put(tool("complete_task", "Marca como hecho un pendiente, buscándolo por texto.",
            JSONObject().put("text", str("Parte del texto del pendiente")), listOf("text")))


    // Reduce las herramientas enviadas al modelo local según la petición.
    private fun toolsForRequest(request: String): JSONArray {
        val q = normalizeAppName(request).lowercase(Locale.ROOT)
        val selected = mutableSetOf<String>()

        fun has(vararg words: String) = words.any { q.contains(it) }

        if (has("busca ", "buscar ", "investiga", "noticias", "clima actual",
                "tiempo actual", "en internet", "googlea", "fuentes")) {
            selected.addAll(listOf("web_search", "fetch_url", "open_url"))
        }
        if (has("abrir ", "abre ", "abrí ", "abri ", "abrime ",
                "lanza ", "ejecuta ", "ejecutá ", "inicia ", "iniciá ",
                "entrar a ", "entra a ", "quiero abrir ")) {
            selected.add("open_app")
            if (has("http", "enlace", "link", "sitio web", "página web", "pagina web")) {
                selected.add("open_url")
            }
        }
        if (has("alarma", "despertador", "despertame", "despiértame", "despiertame")) {
            selected.add("set_alarm")
        }
        if (has("temporizador", "cuenta regresiva", "cronómetro", "cronometro", "timer")) {
            selected.add("set_timer")
        }
        if (has("calendario", "agenda", "evento", "reunión", "reunion", "cita", "turno")) {
            selected.addAll(listOf("read_calendar", "add_calendar_event"))
        }
        if (has("correo", "email", "e-mail", "mail")) {
            selected.add("compose_email")
        }
        if (has("mapa", "mapas", "ruta", "ubicación", "ubicacion", "cómo llegar", "como llegar")) {
            selected.add("open_maps")
        }
        if (has("pendiente", "pendientes", "tarea", "tareas", "marcar como hecho", "completar tarea")) {
            selected.addAll(listOf("add_task", "list_tasks", "complete_task"))
        }
        if (has("resumen del día", "resumen del dia", "ponme al día",
                "ponme al dia", "informe diario", "briefing")) {
            selected.addAll(listOf("briefing", "read_calendar", "list_tasks", "web_search"))
        }

        val all = tools()
        val filtered = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.getJSONObject(i)
            val name = item.getJSONObject("function").getString("name")
            if (name in selected) filtered.put(item)
        }
        return filtered
    }

    private val pending = mutableListOf<Intent>()

    private fun runTool(name: String, a: JSONObject): String {
        return try {
            when (name) {
                "web_search" -> webSearch(a.getString("query"))
                "fetch_url" -> fetchUrl(a.getString("url"))
                "open_url" -> {
                    pending.add(Intent(Intent.ACTION_VIEW, Uri.parse(a.getString("url"))))
                    "Se abrirá en el navegador."
                }
                "open_app" -> openApp(a.getString("name"))
                "set_alarm" -> {
                    pending.add(
                        Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, a.getInt("hour"))
                            .putExtra(AlarmClock.EXTRA_MINUTES, a.getInt("minute"))
                            .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Jarvis"))
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    )
                    "Alarma preparada."
                }
                "set_timer" -> {
                    pending.add(
                        Intent(AlarmClock.ACTION_SET_TIMER)
                            .putExtra(AlarmClock.EXTRA_LENGTH, a.getInt("seconds"))
                            .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Jarvis"))
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    )
                    "Temporizador preparado."
                }
                "briefing" -> {
                    ensureCalendar()
                    Brief.gather(this)
                }
                "read_calendar" -> {
                    ensureCalendar()
                    Brief.agenda(this, a.optInt("days", 2))
                }
                "add_task" -> Brief.addTask(this, a.getString("text"))
                "list_tasks" -> Brief.taskList(this)
                "complete_task" -> Brief.doneTask(this, a.getString("text"))
                "add_calendar_event" -> calendarEvent(a)
                "compose_email" -> {
                    val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                        .putExtra(Intent.EXTRA_SUBJECT, a.getString("subject"))
                        .putExtra(Intent.EXTRA_TEXT, a.getString("body"))
                    val to = a.optString("to", "")
                    if (to.isNotEmpty()) i.putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
                    pending.add(i)
                    "Borrador de correo preparado."
                }
                "open_maps" -> {
                    pending.add(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.getString("query")))))
                    "Se abrirá el mapa."
                }
                else -> "Herramienta desconocida: $name"
            }
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
    }

    private fun calendarEvent(a: JSONObject): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
        val start = fmt.parse(a.getString("start"))!!.time
        val endText = a.optString("end", "")
        val end = if (endText.isEmpty()) start + 3600000L else fmt.parse(endText)!!.time
        pending.add(
            Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                .putExtra(CalendarContract.Events.TITLE, a.getString("title"))
                .putExtra(CalendarContract.Events.EVENT_LOCATION, a.optString("location", ""))
        )
        return "Evento preparado; el usuario debe confirmarlo en el calendario."
    }

    private fun normalizeAppName(value: String): String {
        return java.text.Normalizer.normalize(
            value.lowercase(Locale.ROOT).trim(),
            java.text.Normalizer.Form.NFD
        ).replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun listApps(): String {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)
            .map { it.loadLabel(pm).toString() }
            .distinctBy { normalizeAppName(it) }
            .sortedBy { normalizeAppName(it) }

        if (apps.isEmpty()) return "No pude encontrar aplicaciones disponibles."
        return "Estas son algunas aplicaciones que puedo abrir:\n" +
            apps.take(100).joinToString(", ") +
            if (apps.size > 100) "\nHay más aplicaciones instaladas." else ""
    }

    private fun openApp(name: String): String {
        val query = normalizeAppName(name)
        if (query.isBlank()) return "Decime qué aplicación querés abrir."

        if (query in listOf("ajustes", "configuracion", "configuracion del telefono", "settings")) {
            pending.add(Intent(Settings.ACTION_SETTINGS))
            return "Abriendo los ajustes del teléfono."
        }

        val aliases = mapOf(
            "wa" to "whatsapp",
            "yt" to "youtube",
            "camara" to "camera",
            "fotos" to "photos",
            "galeria" to "gallery",
            "navegador" to "chrome",
            "reloj" to "clock"
        )
        val target = aliases[query] ?: query
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)

        val exact = apps.firstOrNull {
            normalizeAppName(it.loadLabel(pm).toString()) == target
        }
        val match = exact ?: apps.firstOrNull {
            val label = normalizeAppName(it.loadLabel(pm).toString())
            label.contains(target) || target.contains(label) && label.length >= 4
        } ?: return "No encontré una aplicación llamada \"$name\". Podés decir «listar aplicaciones» para ver las disponibles."

        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "Encontré ${match.loadLabel(pm)}, pero Android no permite abrirla directamente."

        pending.add(launch)
        return "Abriendo ${match.loadLabel(pm)}."
    }

    private fun get(url: String, max: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
        return c.inputStream.bufferedReader().use { r ->
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (sb.length < max) {
                val n = r.read(buf)
                if (n < 0) break
                sb.append(buf, 0, n)
            }
            sb.toString()
        }
    }

    private fun clean(h: String) = h
        .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun fetchUrl(u: String): String {
        val url = if (u.startsWith("http")) u else "https://$u"
        return clean(get(url, 300000)).take(6000)
    }

    private fun webSearch(q: String): String {
        val html = get("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(q, "UTF-8"), 250000)
        val links = Regex("(?s)class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>").findAll(html).toList()
        val snips = Regex("(?s)class=\"result__snippet\"[^>]*>(.*?)</a>").findAll(html).toList()
        if (links.isEmpty()) return "No obtuve resultados."
        return links.take(5).mapIndexed { i, m ->
            var u = m.groupValues[1]
            val k = u.indexOf("uddg=")
            if (k >= 0) u = URLDecoder.decode(u.substring(k + 5).substringBefore("&"), "UTF-8")
            val snip = snips.getOrNull(i)?.let { clean(it.groupValues[1]) } ?: ""
            "${i + 1}. ${clean(m.groupValues[2])}\n$u\n$snip"
        }.joinToString("\n\n")
    }


    /** Comandos sencillos que funcionan sin API ni internet. */
    private fun tryLocalCommand(raw: String): String? {
        val normalized = normalizeAppName(raw)
        val text = normalized.removePrefix("jarvis ").trim()

        if (text in listOf("hora", "que hora es", "dime la hora", "decime la hora")) {
            return "Son las " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) + "."
        }

        if (text in listOf("fecha", "que fecha es", "que dia es hoy", "dime la fecha", "decime la fecha")) {
            return "Hoy es " + SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-AR")).format(Date()) + "."
        }

        if (text in listOf("hola", "hola jarvis", "buen dia", "buenos dias", "buenas tardes", "buenas noches")) {
            return "Hola. Estoy activo en modo local. Puedo decirte la hora o fecha, listar aplicaciones y abrir aplicaciones sin consumir créditos de IA."
        }

        if (text in listOf(
                "listar aplicaciones", "lista de aplicaciones", "que aplicaciones tengo",
                "que aplicaciones puedo abrir", "mostrar aplicaciones", "ver aplicaciones",
                "mis aplicaciones", "apps instaladas"
            )) {
            return listApps()
        }

        if (text in listOf("ayuda local", "comandos locales", "que podes hacer sin internet", "que puedes hacer sin internet")) {
            return "Sin internet puedo decirte la hora y fecha, saludarte, listar aplicaciones y abrir aplicaciones. Probá «abrí WhatsApp» o «abrir YouTube»."
        }

        // Datos personales simples: se confirman sin IA y quedan en el historial.
        if (!raw.contains("?") && !raw.contains("¿")) {
            val st = raw.trim().trimEnd('.', '!', ' ')
            val fav = Regex("mi\\s+(.+?)\\s+favorit([oa])\\s+es\\s+(.+)", RegexOption.IGNORE_CASE).matchEntire(st)
            if (fav != null && fav.groupValues[3].length <= 60) {
                val topic = fav.groupValues[1].trim()
                val value = fav.groupValues[3].trim()
                rememberFact("su " + normKey(topic) + " favorit", "Su " + topic + " favorit" + fav.groupValues[2] + " es " + value)
                return "Entendido, tu " + topic + " favorit" + fav.groupValues[2] + " es " + value + "."
            }
            val nom = Regex("(?:me llamo|mi nombre es)\\s+(.+)", RegexOption.IGNORE_CASE).matchEntire(st)
            if (nom != null && nom.groupValues[1].length <= 40) {
                val nm = nom.groupValues[1].trim()
                rememberFact("el usuario se llama", "El usuario se llama " + nm)
                return "Entendido, te llamas " + nm + "."
            }
        }

        // Preguntas simples sobre datos dichos antes en este chat: se responden desde el historial.
        if (raw.contains("?") || raw.contains("¿")) {
            val q = java.text.Normalizer.normalize(raw.lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .replace(Regex("[¿?!¡.,]"), "")
                .trim()
            val wantsName = q in listOf("como me llamo", "cual es mi nombre", "como es mi nombre")
            val favAsked = Regex("cual es mi (.+) favorit[oa]").matchEntire(q)?.groupValues?.get(1)?.trim()
            if (wantsName || favAsked != null) {
                for (i in history.length() - 1 downTo 0) {
                    val m = history.optJSONObject(i) ?: continue
                    if (m.optString("role") != "assistant") continue
                    val c = m.optString("content")
                    if (wantsName) {
                        val n = Regex("Entendido, te llamas (.+)\\.").matchEntire(c)
                        if (n != null) return "Te llamas " + n.groupValues[1].trim() + "."
                    } else {
                        val f = Regex("Entendido, tu (.+) favorit([oa]) es (.+)\\.").matchEntire(c)
                        if (f != null) {
                            val t = java.text.Normalizer.normalize(f.groupValues[1].lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD)
                                .replace(Regex("\\p{M}+"), "").trim()
                            if (t == favAsked) {
                                return "Tu " + f.groupValues[1].trim() + " favorit" + f.groupValues[2] + " es " + f.groupValues[3].trim() + "."
                            }
                        }
                    }
                }
                for (item in savedMemories()) {
                    if (wantsName) {
                        val n = Regex("El usuario se llama (.+)").matchEntire(item.trim())
                        if (n != null) return "Te llamas " + n.groupValues[1].trim() + "."
                    } else {
                        val f = Regex("Su (.+) favorit([oa]) es (.+)").matchEntire(item.trim())
                        if (f != null && normKey(f.groupValues[1]) == favAsked) {
                            return "Tu " + f.groupValues[1].trim() + " favorit" + f.groupValues[2] + " es " + f.groupValues[3].trim() + "."
                        }
                    }
                }
                val other = savedMemories().map { normKey(it) }
                val known = if (wantsName) other.any { it.contains("llam") || it.contains("nombre") }
                            else other.any { it.contains(favAsked ?: "") }
                if (!known) return "No me lo has dicho todavía."
            }
        }

        tryDeviceCommand(raw)?.let { return it }

        val prefixes = listOf(
            "quiero abrir ", "quiero entrar a ", "entra a ", "entrar a ",
            "inicia ", "iniciar ", "iniciá ", "ejecuta ", "ejecutar ",
            "ejecutá ", "lanza ", "lanzar ", "abrir ", "abre ",
            "abri ", "abrime ", "abrime la ", "abrime el ",
            "abrí ", "abrí la ", "abrí el ", "pone ", "poné ",
            "abrir la ", "abrir el "
        )

        val prefix = prefixes.firstOrNull { text.startsWith(it) }
        if (prefix != null) {
            val appName = text.removePrefix(prefix).trim()
            if (appName.isNotBlank()) return openApp(appName)
        }

        return null
    }

    // ---------- Envío (bucle de agente) ----------

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty() || busy) return

        // La memoria explícita se procesa sin IA ni conexión.
        val memoryAnswer = tryMemoryCommand(text)
        if (memoryAnswer != null) {
            tts?.stop()
            input.setText("")
            if (history.length() == 0) log.removeAllViews()
            history.put(JSONObject().put("role", "user").put("content", text))
            bubble(text, true)
            history.put(JSONObject().put("role", "assistant").put("content", memoryAnswer))
            saveConversationContext()
            bubble(memoryAnswer, false)
            scrollDown()
            speak(memoryAnswer)
            setStatus("Memoria local")
            return
        }

        // Resolver primero los comandos que no necesitan IA ni conexión.
        val localAnswer = tryLocalCommand(text)
        if (localAnswer != null) {
            tts?.stop()
            input.setText("")
            if (history.length() == 0) log.removeAllViews()
            history.put(JSONObject().put("role", "user").put("content", text))
            bubble(text, true)
            history.put(JSONObject().put("role", "assistant").put("content", localAnswer))
            saveConversationContext()
            bubble(localAnswer, false)
            scrollDown()
            speak(localAnswer)
            val toLaunch = pending.toList()
            pending.clear()
            toLaunch.forEach { launch ->
                try { startActivity(launch) }
                catch (e: Exception) { bubble("No pude abrir la acción: ${e.message}", false).setTextColor(ERR) }
            }
            setStatus("Modo local")
            return
        }

        val local = (prefs.getString("url", PRESETS[0].second) ?: "").contains("127.0.0.1")
        if (!local && (prefs.getString("key", "") ?: "").isEmpty()) {
            if (history.length() == 0) log.removeAllViews()
            bubble("Falta la API key. Toca Ajustes, elige un proveedor y pega tu clave.", false)
                .setTextColor(ERR)
            if (voiceTurn) {
                speak("Falta la clave de la API. Configúrala en Ajustes para usar la inteligencia artificial.")
            }
            return
        }
        tts?.stop()
        input.setText("")
        setBusy(true)
        setStatus("Pensando…")
        if (history.length() == 0) log.removeAllViews()
        history.put(JSONObject().put("role", "user").put("content", text))
        bubble(text, true)
        val bot = bubble("…", false)

        Thread {
            pending.clear()
            var answer = ""
            try {
                if (local) {
                    val problema = LocalEngine.asegurar(this) { s ->
                        runOnUiThread { bot.text = s; setStatus(s) }
                    }
                    if (problema != null) throw Exception(problema)
                    runOnUiThread { setStatus("Pensando…") }
                }
                val model = pickModel()
                val msgs = withSystem()
                // Modo rápido por defecto; razona solo cuando la pregunta lo pide
                var pensar = local && Razonar.necesita(text)
                for (step in 0 until 6) {
                    val requestTools = if (local) toolsForRequest(text) else tools()
                    val body = JSONObject().put("model", model).put("messages", msgs)
                    if (local) {
                        body.put("temperature", 0.6)
                        body.put("top_p", 0.9)
                        body.put("top_k", 20)
                        body.put("max_tokens", if (pensar) 1400 else 320)
                        body.put("cache_prompt", true)
                        body.put(
                            "chat_template_kwargs",
                            JSONObject().put("enable_thinking", pensar)
                        )
                    }
                    if (requestTools.length() > 0) body.put("tools", requestTools)
                    val c = open("/chat/completions", true)
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                    if (c.responseCode !in 200..299) {
                        val err = c.errorStream?.bufferedReader()?.readText()?.take(300) ?: ""
                        throw Exception("Error ${c.responseCode}: $err")
                    }
                    val m = JSONObject(c.inputStream.bufferedReader().readText())
                        .getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                    val calls = m.optJSONArray("tool_calls")
                    val content = if (m.isNull("content")) "" else m.getString("content")
                    if (calls == null || calls.length() == 0) {
                        if (content.isBlank() && pensar) { pensar = false; continue }   // pensó de más: reintenta directo
                        answer = content
                        break
                    }
                    msgs.put(
                        JSONObject().put("role", "assistant")
                            .put("content", if (content.isEmpty()) JSONObject.NULL else content)
                            .put("tool_calls", calls)
                    )
                    for (i in 0 until calls.length()) {
                        val call = calls.getJSONObject(i)
                        val fn = call.getJSONObject("function")
                        val name = fn.getString("name")
                        val args = try {
                            JSONObject(fn.optString("arguments", "{}").ifEmpty { "{}" })
                        } catch (e: Exception) {
                            JSONObject()
                        }
                        runOnUiThread { bot.text = "Usando $name…" }
                        val result = runTool(name, args)
                        msgs.put(
                            JSONObject().put("role", "tool")
                                .put("tool_call_id", call.optString("id", "call_$i"))
                                .put("name", name)
                                .put("content", result)
                        )
                    }
                    if (step == 5) answer = "Hice demasiados pasos seguidos. Intenta pedirlo de otra forma."
                }
                if (answer.isBlank()) {
                    answer = if (local) {
                        "No pude formular una respuesta clara. Probá preguntarlo de otra manera."
                    } else {
                        "La IA no devolvió una respuesta. Intentá nuevamente."
                    }
                }
                history.put(JSONObject().put("role", "assistant").put("content", answer))
                saveConversationContext()
                val shown = answer
                runOnUiThread { bot.text = shown; scrollDown(); speak(shown) }
            } catch (e: Exception) {
                history.remove(history.length() - 1)
                runOnUiThread {
                    bot.text = "No se pudo obtener respuesta: ${e.message}"
                    bot.setTextColor(ERR)
                    if (voiceTurn) {
                        speak("No pude obtener una respuesta. Revisa la conexión o la configuración de la API.")
                    }
                }
            } finally {
                val toLaunch = pending.toList()
                pending.clear()
                runOnUiThread {
                    setBusy(false)
                    setStatus("Listo")
                    if (fromVoice) {
                        fromVoice = false
                    }
                    for (i in toLaunch) {
                        try {
                            startActivity(i)
                        } catch (e: Exception) {
                            bubble("No pude abrir la acción: ${e.message}", false).setTextColor(ERR)
                        }
                    }
                }
            }
        }.start()
    }
}
