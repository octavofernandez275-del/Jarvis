package com.octavo.jarvis

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.StatFs
import android.view.View
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Marco de neón con esquinas cortadas, como los paneles del diseño. */
class MarcoHud(private val densidad: Float, private val acento: Int = ReactorView.AZUL) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val forma = Path()

    override fun draw(c: Canvas) {
        val r = RectF(bounds).apply { inset(2 * densidad, 2 * densidad) }
        val k = 9 * densidad
        forma.reset()
        forma.moveTo(r.left + k, r.top); forma.lineTo(r.right - k, r.top); forma.lineTo(r.right, r.top + k)
        forma.lineTo(r.right, r.bottom - k); forma.lineTo(r.right - k, r.bottom); forma.lineTo(r.left + k, r.bottom)
        forma.lineTo(r.left, r.bottom - k); forma.lineTo(r.left, r.top + k); forma.close()
        p.style = Paint.Style.FILL; p.color = 0xE6030D1C.toInt(); c.drawPath(forma, p)
        p.style = Paint.Style.STROKE
        p.color = acento; p.alpha = 60; p.strokeWidth = 4 * densidad; c.drawPath(forma, p)   // halo barato, sin desenfoque
        p.alpha = 230; p.strokeWidth = 1.2f * densidad; c.drawPath(forma, p)
        p.strokeWidth = 3 * densidad
        c.drawLine(r.left + k, r.top, r.left + k * 4, r.top, p)
        c.drawLine(r.right - k * 4, r.bottom, r.right - k, r.bottom, p)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Lo que Android sí permite leer: RAM, disco, batería y su temperatura (la CPU total no). */
class DatosEquipo(val ram: Int, val disco: Int, val libreGb: Double, val bateria: Int, val grados: Float) {
    companion object {
        fun leer(ctx: Context): DatosEquipo {
            val m = Recursos.muestrear(ctx)
            val s = StatFs(ctx.filesDir.path)
            return DatosEquipo(
                (100 - m.ramLibreMb * 100 / maxOf(1L, m.ramTotalMb)).toInt(), (100 - s.availableBytes * 100 / s.totalBytes).toInt(),
                s.availableBytes / 1e9, m.bateria, m.tempC
            )
        }
    }
}

/** Panel «Estado del sistema». Solo se redibuja cuando llegan datos nuevos. */
class MedidoresView(context: Context) : View(context) {
    var datos: DatosEquipo? = null
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Chip (RAM), disco, batería y termómetro. */
    private fun icono(c: Canvas, cual: Int, x: Float, y: Float, l: Float) {
        when (cual) {
            0 -> {
                c.drawRect(x + l * .2f, y + l * .2f, x + l * .8f, y + l * .8f, p)
                for (k in 0..2) {
                    val q = l * (.32f + .18f * k)
                    c.drawLine(x + q, y, x + q, y + l * .2f, p); c.drawLine(x + q, y + l * .8f, x + q, y + l, p)
                    c.drawLine(x, y + q, x + l * .2f, y + q, p); c.drawLine(x + l * .8f, y + q, x + l, y + q, p)
                }
            }
            1 -> {
                for (k in 0..2) c.drawOval(x + l * .1f, y + l * .28f * k, x + l * .9f, y + l * (.28f * k + .3f), p)
                c.drawLine(x + l * .1f, y + l * .15f, x + l * .1f, y + l * .71f, p)
                c.drawLine(x + l * .9f, y + l * .15f, x + l * .9f, y + l * .71f, p)
            }
            2 -> {
                c.drawRect(x + l * .25f, y + l * .15f, x + l * .75f, y + l, p)
                c.drawLine(x + l * .4f, y + l * .04f, x + l * .6f, y + l * .04f, p)
                c.drawLine(x + l * .35f, y + l * .65f, x + l * .65f, y + l * .65f, p)
            }
            else -> {
                c.drawRoundRect(x + l * .38f, y, x + l * .62f, y + l * .7f, l * .12f, l * .12f, p)
                c.drawCircle(x + l * .5f, y + l * .78f, l * .22f, p)
            }
        }
    }

    override fun onDraw(c: Canvas) {
        val d = datos ?: return
        val w = width.toFloat()
        val fila = height / 5.05f
        p.style = Paint.Style.FILL; p.color = ReactorView.AZUL_CLARO; p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = fila * 0.55f; p.textAlign = Paint.Align.LEFT
        c.drawText("ESTADO DEL SISTEMA  »", w * 0.05f, fila * 0.65f, p)
        val filas = listOf(
            Triple("RAM", "${d.ram}%", d.ram), Triple("DISCO", "${d.disco}%", d.disco),
            Triple("BATERÍA", "${d.bateria}%", d.bateria), Triple("TEMP.", "%.1f°C".format(d.grados), (d.grados * 2).toInt())
        )
        filas.forEachIndexed { i, (nombre, valor, pct) ->
            val y = fila * (i + 1.45f)
            p.style = Paint.Style.STROKE; p.strokeWidth = fila * 0.07f; p.color = ReactorView.AZUL
            icono(c, i, w * 0.06f, y - fila * 0.5f, fila * 0.66f)
            p.style = Paint.Style.FILL; p.color = Color.WHITE; p.textSize = fila * 0.46f
            c.drawText(nombre, w * 0.20f, y - fila * 0.1f, p)
            p.textAlign = Paint.Align.RIGHT; c.drawText(valor, w * 0.94f, y - fila * 0.1f, p); p.textAlign = Paint.Align.LEFT
            p.color = ReactorView.AZUL_OSCURO; c.drawRect(w * 0.20f, y + fila * 0.08f, w * 0.94f, y + fila * 0.18f, p)
            p.color = ReactorView.AZUL; c.drawRect(w * 0.20f, y + fila * 0.08f, w * (0.20f + 0.74f * pct.coerceIn(0, 100) / 100f), y + fila * 0.18f, p)
        }
    }
}

/** Emblema propio (una J dentro de un hexágono) y la onda del micrófono. */
class GlifoHud(context: Context, private val onda: Boolean, private val encendido: Boolean = false) : View(context) {
    var activo = false
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = if (activo) ReactorView.ROJO else ReactorView.AZUL
        p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.05f
        if (encendido) {       // el símbolo ⏻ no existe en la fuente del teléfono: se dibuja
            val rr = minOf(w, h) * 0.26f
            p.strokeWidth = h * 0.08f
            c.drawCircle(w / 2, h / 2, minOf(w, h) * 0.46f, p)
            c.drawArc(w / 2 - rr, h / 2 - rr, w / 2 + rr, h / 2 + rr, -55f, 290f, false, p)
            c.drawLine(w / 2, h / 2 - rr * 1.25f, w / 2, h / 2 - rr * 0.2f, p)
            return
        }
        if (onda) {
            val altos = floatArrayOf(.1f, .2f, .45f, .3f, .7f, .45f, .25f, .55f, .3f, .15f)
            altos.forEachIndexed { i, a ->
                val x = w * (0.12f + i * 0.085f)
                c.drawLine(x, h / 2 - h * a / 2, x, h / 2 + h * a / 2, p)
            }
            return
        }
        val radio = minOf(w, h) * 0.45f
        val hex = Path()
        for (i in 0 until 6) {
            val a = Math.toRadians(60.0 * i - 90)
            val x = w / 2 + radio * Math.cos(a).toFloat(); val y = h / 2 + radio * Math.sin(a).toFloat()
            if (i == 0) hex.moveTo(x, y) else hex.lineTo(x, y)
        }
        hex.close(); c.drawPath(hex, p)
        p.style = Paint.Style.FILL; p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD; p.textSize = radio * 1.3f
        c.drawText("J", w / 2, h / 2 + radio * 0.45f, p)
    }
}

/** Clima opcional de Open-Meteo: solo si el usuario eligió una ciudad. */
object Clima {
    class Dia(val nombre: String, val icono: String, val max: Int, val min: Int)
    class Parte(val ciudad: String, val grados: Int, val icono: String, val texto: String, val dias: List<Dia>)

    @Volatile private var ultimo: Parte? = null
    @Volatile private var cuando = 0L
    @Volatile private var falloEn = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("clima", Context.MODE_PRIVATE)
    fun ciudad(ctx: Context): String = prefs(ctx).getString("ciudad", "").orEmpty()
    fun fijarCiudad(ctx: Context, c: String) { prefs(ctx).edit().putString("ciudad", c.trim()).apply(); ultimo = null; cuando = 0L; falloEn = 0L }

    fun icono(codigo: Int) = when (codigo) {
        0 -> "☀"; 1, 2 -> "⛅"; 3 -> "☁"; 45, 48 -> "🌫"; in 71..77, 85, 86 -> "❄"; in 95..99 -> "⛈"; else -> "🌧"
    }
    fun texto(codigo: Int) = when (codigo) {
        0 -> "Despejado"; 1, 2 -> "Algo nublado"; 3 -> "Nublado"; 45, 48 -> "Niebla"; in 71..77, 85, 86 -> "Nieve"; in 95..99 -> "Tormenta"; else -> "Lluvia"
    }

    private fun json(u: String): JSONObject {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 8_000
        try { return JSONObject(c.inputStream.bufferedReader().readText()) } finally { c.disconnect() }
    }

    /** BLOQUEA (red). Se guarda 30 minutos; null sin ciudad o sin conexión. */
    fun leer(ctx: Context): Parte? {
        val ciudad = ciudad(ctx)
        if (ciudad.isEmpty()) return null
        ultimo?.let { if (System.currentTimeMillis() - cuando < 30 * 60_000) return it }
        if (System.currentTimeMillis() - falloEn < 5 * 60_000) return null   // sin conexión: no insistir cada 10 s
        return try {
            val g = json("https://geocoding-api.open-meteo.com/v1/search?count=1&language=es&name=" + URLEncoder.encode(ciudad, "UTF-8"))
                .getJSONArray("results").getJSONObject(0)
            val j = json("https://api.open-meteo.com/v1/forecast?latitude=${g.getDouble("latitude")}&longitude=${g.getDouble("longitude")}" +
                "&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=5")
            val ahora = j.getJSONObject("current")
            val d = j.getJSONObject("daily")
            val entrada = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val salida = java.text.SimpleDateFormat("EEE", java.util.Locale("es"))
            val dias = (1..4).map { i ->
                Dia(salida.format(entrada.parse(d.getJSONArray("time").getString(i))!!), icono(d.getJSONArray("weather_code").getInt(i)),
                    Math.round(d.getJSONArray("temperature_2m_max").getDouble(i)).toInt(), Math.round(d.getJSONArray("temperature_2m_min").getDouble(i)).toInt())
            }
            val codigo = ahora.getInt("weather_code")
            Parte(g.getString("name"), Math.round(ahora.getDouble("temperature_2m")).toInt(), icono(codigo), texto(codigo), dias)
                .also { ultimo = it; cuando = System.currentTimeMillis() }
        } catch (e: Exception) {
            falloEn = System.currentTimeMillis()
            null
        }
    }
}
