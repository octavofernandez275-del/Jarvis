package com.octavo.jarvis

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Calculadora local: las cuentas no se le piden al modelo (un modelo chico se equivoca y además tarda).
 * Entiende «cuánto es 15 por 12», «calcula (3+4)*5», «el 15% de 2300», «raíz cuadrada de 144», «7 al cuadrado», «2 elevado a 10».
 * Recibe el texto ya sin tildes y en minúsculas. Devuelve la frase con el resultado, o null si no es una cuenta.
 */
object Calculo {
    private val rxPrefijo = Regex("""^(?:dime |decime )?(?:cuanto (?:es|da|son|seria|vale)|calcula(?:me)?|resuelve(?:me)?|cual es el resultado de)\s+""")
    private val rxValida = Regex("""^[0-9.+\-*/^()]*(?:sqrt)?[0-9.+\-*/^()sqrt]*$""")

    private val rxMiles = Regex("""(?<![\d.,])[1-9]\d{0,2}(?:\.\d{3})+(?!\d)""")

    /** «1.200 + 300»: el punto de miles (como se escribe en Argentina) se quita antes de calcular. */
    fun limpiarMiles(s: String): String = rxMiles.replace(s) { it.value.replace(".", "") }

    // Seguimiento de la última cuenta: «y por 3», «sumale 5», «dividilo entre 2»
    @Volatile private var ultimo: Double? = null
    @Volatile private var ultimoMs = 0L
    private val rxSeguir = Regex(
        """^(?:y |entonces |ahora )?(?:si )?(?:(?:lo |le )?(multiplic\w*|divid\w*|sum\w*|rest\w*)(?: por| entre| a)? |""" +
            """(por|entre|mas|menos) )(\d+(?:[.,]\d+)?)$"""
    )

    private fun seguimiento(t: String): String? {
        val base = ultimo ?: return null
        if (System.currentTimeMillis() - ultimoMs > 180_000) return null
        val m = rxSeguir.find(t) ?: return null
        val op = m.groupValues[1].ifEmpty { m.groupValues[2] }
        val x = m.groupValues[3].replace(',', '.').toDouble()
        val v = when {
            op.startsWith("multiplic") || op == "por" -> base * x
            op.startsWith("divid") || op == "entre" -> { if (x == 0.0) return "Esa operación no se puede resolver."; base / x }
            op.startsWith("sum") || op == "mas" -> base + x
            else -> base - x
        }
        ultimo = v
        ultimoMs = System.currentTimeMillis()
        return "El resultado es ${formato(v)}."
    }

    // ---------- Descuentos y recargos («descuento del 18% sobre $85.000») ----------

    private const val NUM = """\d+(?:[.,]\d+)?"""
    private const val BASE = """(?:un |una |el |la )?(?:(?:precio|valor|producto|articulo|monto|total)\s+(?:de\s+)?)?\$?\s*($NUM)"""
    private val rxDescA = Regex("""(?:descuento|rebaja|dto)\s+(?:de\s+|del\s+)?($NUM)\s*(?:%|por ciento)\s+(?:sobre|a|en|de|para)\s+$BASE""")
    private val rxRecA = Regex("""(aumento|incremento|recargo|iva|interes|impuesto)\s+(?:de\s+|del\s+)?($NUM)\s*(?:%|por ciento)\s+(?:sobre|a|en|de|para)\s+$BASE""")
    private val rxPctB = Regex("""($NUM)\s*(?:%|por ciento)\s+de\s+(descuento|rebaja|aumento|recargo|iva|interes)""")
    private val rxBaseB = Regex("""(?:cuesta|cuestan|vale|valen|precio de|precio es|precio)\s+\$?\s*($NUM)""")

    private fun dinero(v: Double): String {
        val r = Math.round(Math.abs(v) * 100) / 100.0
        val ent = Math.floor(r).toLong()
        val dec = Math.round((r - ent) * 100).toInt()
        val miles = ent.toString().reversed().chunked(3).joinToString(".").reversed()
        return "$" + (if (v < 0) "-" else "") + miles + (if (dec > 0) "," + "%02d".format(dec) else "")
    }

    private fun comercial(t: String): String? {
        val pct: Double; val base: Double; val tipo: String
        val a = rxDescA.find(t)
        val r = if (a == null) rxRecA.find(t) else null
        val b = if (a == null && r == null) rxPctB.find(t) else null
        when {
            a != null -> { tipo = "descuento"; pct = a.groupValues[1].replace(',', '.').toDouble(); base = a.groupValues[2].replace(',', '.').toDouble() }
            r != null -> { tipo = r.groupValues[1]; pct = r.groupValues[2].replace(',', '.').toDouble(); base = r.groupValues[3].replace(',', '.').toDouble() }
            b != null -> {
                val bb = rxBaseB.find(t) ?: return null
                tipo = if (b.groupValues[2] == "rebaja") "descuento" else b.groupValues[2]
                pct = b.groupValues[1].replace(',', '.').toDouble(); base = bb.groupValues[1].replace(',', '.').toDouble()
            }
            else -> return null
        }
        val monto = base * pct / 100.0
        ultimo = if (tipo == "descuento") base - monto else base + monto
        ultimoMs = System.currentTimeMillis()
        return if (tipo == "descuento") "El descuento es ${dinero(monto)} y el precio final queda en ${dinero(base - monto)}."
        else "El $tipo es ${dinero(monto)} y el total queda en ${dinero(base + monto)}."
    }

    fun resolver(f: String): String? {
        var t = limpiarMiles(f.trim()).trimEnd('?', '.', ' ')
        t = t.replace('×', '*').replace('÷', '/').replace('−', '-').replace("$", "")     // los símbolos que escribe el teclado y la voz
        seguimiento(t)?.let { return it }
        comercial(t)?.let { return it }
        val conPrefijo = rxPrefijo.containsMatchIn(t)
        t = rxPrefijo.replace(t, "").trim()
        if (conPrefijo) t = t.replace(Regex("""(?<=\d)\s*x\s*(?=\d)"""), "*")      // «347x829» solo si piden la cuenta (si no, podría ser «1920x1080»)
        t = t.replace(Regex("""^(?:el|la)\s+"""), "")     // «el 15% de 2300»
        if (t.isEmpty() || t.none { it.isDigit() }) return null
        // Porcentajes y palabras -> símbolos
        t = t.replace(Regex("""(\d+(?:[.,]\d+)?)\s*(?:%|por ciento)\s*de\s+""")) { "(" + it.groupValues[1].replace(',', '.') + "/100)*" }
        t = t.replace(Regex("""raiz cuadrada de\s*"""), "sqrt")
            .replace(Regex("""raiz de\s*"""), "sqrt")
            .replace(Regex("""\s+al cuadrado\b"""), "^2")
            .replace(Regex("""\s+al cubo\b"""), "^3")
            .replace(Regex("""\s+elevado a(?: la)?\s+"""), "^")
            .replace(Regex("""\s+(?:dividido (?:por|entre)|dividido|entre)\s+"""), "/")
            .replace(Regex("""\s+(?:multiplicado por|por|x)\s+"""), "*")
            .replace(Regex("""\s+mas\s+"""), "+")
            .replace(Regex("""\s+menos\s+"""), "-")
        val limpio = t.replace(" ", "").replace(',', '.')
        if (!rxValida.matches(limpio) || limpio.none { it.isDigit() }) return null
        val hayOperador = limpio.any { it in "+*/^" } || limpio.contains("sqrt") || (limpio.indexOf('-') > 0)
        if (!hayOperador) return null
        // Sin «cuánto es / calcula» solo se acepta si hay un operador inequívoco (un «-» suelto puede ser un teléfono o una fecha)
        if (!conPrefijo && !limpio.any { it in "+*/^" } && !limpio.contains("sqrt")) return null
        return try {
            val p = Parser(limpio)
            val v = p.expr()
            if (p.i != limpio.length || v.isNaN() || v.isInfinite()) return null
            ultimo = v
            ultimoMs = System.currentTimeMillis()
            "El resultado es ${formato(v)}."
        } catch (e: ArithmeticException) {
            "Esa operación no se puede resolver."
        } catch (e: Exception) {
            null
        }
    }

    fun formato(v: Double): String {
        if (Math.abs(v) < 1e15 && v == Math.floor(v)) return v.toLong().toString()
        return BigDecimal(v).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',')
    }

    /** Evalúa una expresión ya limpia (sin espacios, con punto decimal). Lanza excepción si no es válida. */
    fun evaluar(limpio: String): Double {
        val p = Parser(limpio)
        val v = p.expr()
        if (p.i != limpio.length) throw IllegalArgumentException("sobra texto")
        return v
    }

    private class Parser(val s: String) {
        var i = 0
        fun expr(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i++]
                val r = term()
                v = if (op == '+') v + r else v - r
            }
            return v
        }
        private fun term(): Double {
            var v = pot()
            while (i < s.length && (s[i] == '*' || s[i] == '/')) {
                val op = s[i++]
                val r = pot()
                if (op == '*') v *= r else { if (r == 0.0) throw ArithmeticException("división por cero"); v /= r }
            }
            return v
        }
        private fun pot(): Double {
            val b = unario()
            if (i < s.length && s[i] == '^') { i++; return Math.pow(b, pot()) }
            return b
        }
        private fun unario(): Double {
            if (i < s.length && s[i] == '-') { i++; return -unario() }
            if (i < s.length && s[i] == '+') { i++; return unario() }
            return atomo()
        }
        private fun atomo(): Double {
            if (s.startsWith("sqrt", i)) {
                i += 4
                val v = unario()
                if (v < 0) throw ArithmeticException("raíz negativa")
                return Math.sqrt(v)
            }
            if (i < s.length && s[i] == '(') {
                i++
                val v = expr()
                if (i >= s.length || s[i] != ')') throw IllegalArgumentException("falta )")
                i++
                return v
            }
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (st == i) throw IllegalArgumentException("número esperado")
            return s.substring(st, i).toDouble()
        }
    }
}
