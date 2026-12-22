package com.octavo.jarvis

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Solucionadores EXACTOS para lo que un modelo chico suele fallar: regla de tres, ecuaciones, promedios,
 * conversión de unidades, cuentas con fechas y teoría de números básica. Recibe el texto ya sin tildes y en minúsculas.
 * Devuelve la respuesta o null si el mensaje no es de este tipo (entonces sigue el camino normal).
 */
object Solver {
    private const val NUMP = """\d+(?:[.,]\d+)?"""
    private fun n(s: String) = s.replace(',', '.').toDouble()
    private fun fmt(v: Double) = Calculo.formato(v)

    fun resolver(f: String): String? {
        val t = Calculo.limpiarMiles(f.trim()).trimEnd('?', '.', '!', ' ')
        if (t.length < 4) return null
        return try {
            descuento(t) ?: reglaDeTres(t) ?: ecuacion(t) ?: sistema(t) ?: porcentajes(t) ?: interes(t) ?: geometria(t) ?: movimiento(t) ?:
                promedio(t) ?: unidades(t) ?: fechas(t) ?: numeros(t)
        } catch (e: Exception) {
            null
        }
    }

    // ---------------- Precio con descuento ----------------
    private val rxDescuento = Regex("""^(?:si )?(?:un |una |el |la )?\w+ (?:cuesta|vale) \$? ?(\d+(?:[.,]\d{1,2})?) (?:pesos )?y tiene (?:un )?(?:descuento del? (\d{1,2}(?:[.,]\d+)?) ?%|(\d{1,2}(?:[.,]\d+)?) ?% de descuento)[.,]? ?[¿]?(?:cuanto se descuenta y cual es el precio final|cual es el precio final|cuanto se paga|cuanto queda)(?:[?]? ?comprueba(?: el resultado)?)?$""")

    /** Solo la forma simple (un precio y un porcentaje). Cualquier otro dato la deja para el modelo. */
    private fun descuento(t: String): String? {
        val m = rxDescuento.find(Parsers.fold(t)) ?: return null
        val precio = m.groupValues[1].replace(',', '.').toBigDecimal()
        val pct = m.groupValues[2].ifEmpty { m.groupValues[3] }.replace(',', '.').toBigDecimal()
        val rebaja = precio.multiply(pct).movePointLeft(2)
        fun n(v: java.math.BigDecimal) = java.text.DecimalFormat("#,##0.##", java.text.DecimalFormatSymbols(java.util.Locale("es", "AR"))).format(v)
        return "Se descuentan $${n(rebaja)} y el precio final es $${n(precio - rebaja)}. Comprobación: $${n(precio - rebaja)} + $${n(rebaja)} = $${n(precio)}."
    }

    // ---------------- Regla de tres ----------------
    private val rxVerbo = Regex("""\b(cuestan|cuesta|valen|vale|pesan|pesa|miden|rinden|producen|hacen|tardan|tarda|demoran|demora|cobran|gasta|gastan|consume|consumen|recorre|recorren|fabrican|llenan|pintan|trabajan|dan|da)\b""")
    private val rxPersonas = Regex("""\b(obrer\w+|trabajador\w*|persona\w*|maquina\w*|albanil\w*|pintor\w*|grifo\w*|operario\w*|empleado\w*|cocinero\w*|hombres|costurera\w*)\b""")
    private val rxTarda = Regex("""\b(tard\w+|demor\w+)\b""")

    private fun reglaDeTres(t: String): String? {
        if (!(t.startsWith("si ") || t.contains(" si ")) || !t.contains("cuant")) return null
        val nums = Regex(NUMP).findAll(t).map { n(it.value) }.toList()
        if (nums.size != 3 || !rxVerbo.containsMatchIn(t)) return null
        val a = nums[0]; val b = nums[1]; val c = nums[2]
        if (a == 0.0 || c == 0.0) return null
        val inverso = rxTarda.containsMatchIn(t) && rxPersonas.containsMatchIn(t)
        val r = if (inverso) a * b / c else b * c / a
        return "Por regla de tres ${if (inverso) "inversa" else "directa"}, el resultado es ${fmt(r)}."
    }

    // ---------------- Ecuaciones con x (grado 1 o 2) ----------------
    private fun ecuacion(t0: String): String? {
        if (!t0.contains('=') || !t0.contains('x')) return null
        var t = t0.replace(Regex("""^(?:resuelve(?:me)?|calcula(?:me)?|encuentra x en|cuanto vale x en|cual es x en|despeja x en|halla x en|resolver)\s+"""), "")
        t = t.replace(" ", "").replace(',', '.')
        if (!Regex("""^[0-9x+\-*/^().=]+$""").matches(t)) return null
        val partes = t.split('=')
        if (partes.size != 2 || partes[0].isEmpty() || partes[1].isEmpty()) return null
        fun prep(s: String) = s.replace(Regex("""(\d|\))(?=x|\()"""), "$1*").replace(Regex("""x(?=\d|\()"""), "x*")
        fun g(v: Double): Double {
            val e = "(" + prep(partes[0]) + ")-(" + prep(partes[1]) + ")"
            return Calculo.evaluar(e.replace("x", "($v)"))
        }
        val c = g(0.0)
        val g1 = g(1.0)
        val gm = g(-1.0)
        val a = (g1 + gm) / 2 - c
        val b = (g1 - gm) / 2
        val g2 = g(2.0)
        if (Math.abs(g2 - (4 * a + 2 * b + c)) > 1e-6 * (1 + Math.abs(g2))) return null   // no es de grado 1 ni 2
        val eps = 1e-9
        if (Math.abs(a) < eps) {
            if (Math.abs(b) < eps) {
                return if (Math.abs(c) < eps) "Esa ecuación se cumple para cualquier valor de x." else "Esa ecuación no tiene solución."
            }
            return "x = ${fmt(-c / b)}."
        }
        val d = b * b - 4 * a * c
        if (d < -eps) return "Esa ecuación no tiene soluciones reales."
        val raiz = Math.sqrt(Math.max(d, 0.0))
        val r1 = (-b + raiz) / (2 * a)
        val r2 = (-b - raiz) / (2 * a)
        return if (Math.abs(d) < eps) "x = ${fmt(r1)}." else "x = ${fmt(r1)} o x = ${fmt(r2)}."
    }

    // ---------------- Sistemas de ecuaciones escritos por el usuario ----------------
    private fun sistema(t0: String): String? {
        if (t0.count { it == '=' } < 2) return null
        val t = t0.replace(Regex("""^(?:resuelve(?:me)?|calcula(?:me)?|resolver|sistema(?: de ecuaciones)?(?: de)?:?)\s+"""), "")
        val partes = t.split(Regex("""\s*(?:;|,(?!\d)|(?<=[\d)])\s+y\s+(?=[xyz0-9(\-]))\s*""")).filter { it.isNotBlank() }
        if (partes.size < 2 || partes.size > 3 || partes.any { !it.contains('=') }) return null
        val sol = Planteo.resolverEcuaciones(partes) ?: return null
        return "Solución: " + sol.resultados.entries.joinToString("; ") { "${it.key} = ${it.value}" } + "."
    }

    // ---------------- Porcentajes ----------------
    private val PRE = """(?:cuanto es |calcula |calculame |dime )?"""
    private val rxPct1 = Regex("""^(?:que porcentaje|cuanto por ciento|que tanto por ciento) (?:es|representa) ($NUMP) (?:de|sobre) ($NUMP)$""")
    private val rxPct2 = Regex("""^($NUMP) es (?:que porcentaje|cuanto por ciento|que tanto por ciento) de ($NUMP)$""")
    private val rxPctMas = Regex("""^(?:aumenta|aumentar|aumentale|sube|subir|incrementa|incrementar|suma|sumale|agrega|agregale) (?:un |el )?($NUMP) ?(?:%|por ciento) a ($NUMP)$""")
    private val rxPctMenos = Regex("""^(?:descuenta|descuentale|descuento|rebaja|rebajale|resta|restale|quita|quitale|baja|bajale|disminuye|disminuir|reduce|reducir) (?:de |un |el )?($NUMP) ?(?:%|por ciento) (?:a|de) ($NUMP)$""")
    private val rxPctDesc = Regex("""^$PRE($NUMP) con (?:un |el )?($NUMP) ?(?:%|por ciento) de (descuento|recargo|aumento)$""")
    private val rxPctOp = Regex("""^$PRE($NUMP) (mas|menos) (?:el )?($NUMP) ?(?:%|por ciento)$""")

    private fun porcentajes(t: String): String? {
        rxPct1.find(t)?.let { m -> val a = n(m.groupValues[1]); val b = n(m.groupValues[2]); if (b == 0.0) return null; return "${fmt(a)} es el ${fmt(a / b * 100)}% de ${fmt(b)}." }
        rxPct2.find(t)?.let { m -> val a = n(m.groupValues[1]); val b = n(m.groupValues[2]); if (b == 0.0) return null; return "${fmt(a)} es el ${fmt(a / b * 100)}% de ${fmt(b)}." }
        rxPctMas.find(t)?.let { m -> return aplicarPct(n(m.groupValues[2]), n(m.groupValues[1]), true) }
        rxPctMenos.find(t)?.let { m -> return aplicarPct(n(m.groupValues[2]), n(m.groupValues[1]), false) }
        rxPctDesc.find(t)?.let { m -> return aplicarPct(n(m.groupValues[1]), n(m.groupValues[2]), m.groupValues[3] != "descuento") }
        rxPctOp.find(t)?.let { m -> return aplicarPct(n(m.groupValues[1]), n(m.groupValues[3]), m.groupValues[2] == "mas") }
        return null
    }

    private fun aplicarPct(base: Double, pct: Double, sube: Boolean): String {
        val cambio = base * pct / 100
        val total = if (sube) base + cambio else base - cambio
        return "El ${fmt(pct)}% de ${fmt(base)} es ${fmt(cambio)}; el resultado es ${fmt(total)}."
    }

    // ---------------- Interés simple y compuesto ----------------
    private fun interes(t: String): String? {
        if (!t.contains("interes")) return null
        val rate = Regex("""($NUMP)\s*(?:%|por ciento)""").find(t) ?: return null
        val tiempo = Regex("""($NUMP)\s*(anos?|meses|mes)\b""").find(t) ?: return null
        val resto = t.replace(rate.value, " ").replace(tiempo.value, " ")
        val capital = Regex(NUMP).find(resto) ?: return null
        val c = n(capital.value)
        val r = n(rate.groupValues[1]) / 100
        var anos = n(tiempo.groupValues[1])
        if (tiempo.groupValues[2].startsWith("mes")) anos /= 12
        return if (t.contains("compuesto")) {
            val total = c * Math.pow(1 + r, anos)
            "Con interés compuesto anual el total es ${fmt(total)} (interés ganado: ${fmt(total - c)})."
        } else {
            val i = c * r * anos
            "Con interés simple el interés es ${fmt(i)} y el total es ${fmt(c + i)}."
        }
    }

    // ---------------- Geometría ----------------
    private fun geometria(t: String): String? {
        if (!Regex("""\b(area|perimetro|volumen|superficie|circunferencia)\b""").containsMatchIn(t)) return null
        val nums = Regex(NUMP).findAll(t).map { n(it.value) }.toList()
        if (nums.isEmpty()) return null
        val pi = Math.PI
        val quiereVol = t.contains("volumen")
        val quierePer = t.contains("perimetro") || t.contains("circunferencia") || t.contains("longitud")
        when {
            t.contains("esfera") -> {
                val r = if (t.contains("diametro")) nums[0] / 2 else nums[0]
                return if (quiereVol) "El volumen de la esfera es ${fmt(4.0 / 3 * pi * r * r * r)}." else "La superficie de la esfera es ${fmt(4 * pi * r * r)}."
            }
            t.contains("cilindro") && nums.size >= 2 -> {
                var r = nums[0]; var h = nums[1]
                val ia = t.indexOf("altura")
                val ir = t.indexOf("radio")
                if (ia >= 0 && ir >= 0 && ia < ir) { val x = r; r = h; h = x }       // «altura 10 y radio 3»
                return if (quiereVol) "El volumen del cilindro es ${fmt(pi * r * r * h)}." else "La superficie total del cilindro es ${fmt(2 * pi * r * (r + h))}."
            }
            t.contains("cubo") -> {
                val l = nums[0]
                return if (quiereVol) "El volumen del cubo es ${fmt(l * l * l)}." else "La superficie del cubo es ${fmt(6 * l * l)}."
            }
            t.contains("circulo") || t.contains("circunferencia") -> {
                val r = if (t.contains("diametro")) nums[0] / 2 else nums[0]
                return if (quierePer) "La circunferencia mide ${fmt(2 * pi * r)}." else "El área del círculo es ${fmt(pi * r * r)}."
            }
            t.contains("cuadrado") && !t.contains("al cuadrado") -> {
                val l = nums[0]
                return if (quierePer) "El perímetro del cuadrado es ${fmt(4 * l)}." else "El área del cuadrado es ${fmt(l * l)}."
            }
            t.contains("rectangulo") && nums.size >= 2 -> {
                return if (quierePer) "El perímetro del rectángulo es ${fmt(2 * (nums[0] + nums[1]))}." else "El área del rectángulo es ${fmt(nums[0] * nums[1])}."
            }
            t.contains("triangulo") && nums.size >= 2 && !quierePer -> {
                return "El área del triángulo es ${fmt(nums[0] * nums[1] / 2)}."
            }
        }
        return null
    }

    // ---------------- Movimiento (distancia, velocidad, tiempo) ----------------
    private val rxVel = Regex("""($NUMP)\s*(?:km/h|kilometros por hora|km por hora)""")

    private fun movimiento(t: String): String? {
        val v = rxVel.find(t)
        if (v != null) {
            val vel = n(v.groupValues[1])
            val resto = t.replace(v.value, " ")
            if (Regex("""\b(recorre|recorrera|recorrio|distancia|avanza)\b""").containsMatchIn(resto)) {
                val tm = Regex("""($NUMP)\s*(horas?|h|minutos?|min)\b""").find(resto) ?: return null
                var horas = n(tm.groupValues[1])
                if (tm.groupValues[2].startsWith("min")) horas /= 60
                return "Recorre ${fmt(vel * horas)} km."
            }
            if (Regex("""\b(tarda|demora|tiempo|tardara)\b""").containsMatchIn(resto)) {
                val d = Regex("""($NUMP)\s*(?:km|kilometros)\b""").find(resto) ?: return null
                if (vel == 0.0) return null
                val horas = n(d.groupValues[1]) / vel
                val h = Math.floor(horas).toLong()
                val min = Math.round((horas - h) * 60)
                return "Tarda ${fmt(horas)} horas (${h} h ${min} min)."
            }
            return null
        }
        if (Regex("""\bvelocidad\b""").containsMatchIn(t)) {
            val d = Regex("""($NUMP)\s*(?:km|kilometros)\b""").find(t) ?: return null
            val tm = Regex("""($NUMP)\s*(horas?|minutos?)\b""").find(t) ?: return null
            var horas = n(tm.groupValues[1])
            if (tm.groupValues[2].startsWith("min")) horas /= 60
            if (horas == 0.0) return null
            return "La velocidad es ${fmt(n(d.groupValues[1]) / horas)} km/h."
        }
        return null
    }

    // ---------------- Promedio y suma ----------------
    private fun promedio(t: String): String? {
        val m = Regex("""^(?:cual es |cuanto es |calcula |dime )?(?:el |la )?(promedio|media|suma) de (.+)$""").find(t) ?: return null
        val nums = Regex("""-?\d+(?:[.,]\d+)?""").findAll(m.groupValues[2]).map { n(it.value) }.toList()
        if (nums.size < 2) return null
        val suma = nums.sum()
        return if (m.groupValues[1] == "suma") "La suma es ${fmt(suma)}." else "El promedio es ${fmt(suma / nums.size)}."
    }

    // ---------------- Unidades ----------------
    private class U(val dim: String, val f: Double)
    private val UNID = HashMap<String, U>().apply {
        fun add(dim: String, f: Double, vararg nombres: String) { for (nom in nombres) put(nom, U(dim, f)) }
        add("L", 1.0, "m", "metro", "metros")
        add("L", 1000.0, "km", "kilometro", "kilometros")
        add("L", 0.01, "cm", "centimetro", "centimetros")
        add("L", 0.001, "mm", "milimetro", "milimetros")
        add("L", 1609.344, "milla", "millas")
        add("L", 0.3048, "pie", "pies")
        add("L", 0.0254, "pulgada", "pulgadas")
        add("L", 0.9144, "yarda", "yardas")
        add("M", 1.0, "kg", "kilo", "kilos", "kilogramo", "kilogramos")
        add("M", 0.001, "g", "gramo", "gramos")
        add("M", 0.45359237, "libra", "libras")
        add("M", 0.028349523, "onza", "onzas")
        add("M", 1000.0, "tonelada", "toneladas")
        add("V", 1.0, "l", "litro", "litros")
        add("V", 0.001, "ml", "mililitro", "mililitros")
        add("V", 3.785411784, "galon", "galones")
        add("S", 1.0, "segundo", "segundos")
        add("S", 60.0, "minuto", "minutos")
        add("S", 3600.0, "hora", "horas")
        add("S", 86400.0, "dia", "dias")
        add("S", 604800.0, "semana", "semanas")
        add("T", 1.0, "c", "celsius", "centigrado", "centigrados")
        add("T", 2.0, "f", "fahrenheit")
        add("T", 3.0, "k", "kelvin")
    }
    private val rxUni1 = Regex("""^(?:cuantos?|cuantas?)\s+(\w+)\s+(?:son|es|hay en|equivalen?\s+a|valen?)\s+($NUMP)\s*(?:grados?\s+)?(\w+)$""")
    private val rxUni2 = Regex("""^(?:(?:cuanto|cuantos|cuantas)\s+(?:es|son|seria|serian|equivale|equivalen)\s+|convierte\s+|convertir\s+|pasa\s+|pasar\s+|transforma\s+)?($NUMP)\s*(?:grados?\s+)?(\w+)\s+(?:a|en)\s+(?:grados?\s+)?(\w+)$""")

    private fun unidades(t: String): String? {
        rxUni1.find(t)?.let { m -> return convertir(n(m.groupValues[2]), m.groupValues[3], m.groupValues[1]) }
        rxUni2.find(t)?.let { m -> return convertir(n(m.groupValues[1]), m.groupValues[2], m.groupValues[3]) }
        return null
    }

    private fun convertir(v: Double, de: String, a: String): String? {
        val u1 = UNID[de] ?: return null
        val u2 = UNID[a] ?: return null
        if (u1.dim != u2.dim) return null
        val r = if (u1.dim == "T") {
            val c = when (u1.f) { 2.0 -> (v - 32) * 5 / 9; 3.0 -> v - 273.15; else -> v }
            when (u2.f) { 2.0 -> c * 9 / 5 + 32; 3.0 -> c + 273.15; else -> c }
        } else v * u1.f / u2.f
        return "${fmt(v)} $de equivalen a ${fmt(r)} $a."
    }

    // ---------------- Fechas ----------------
    private val MESES = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
    private fun hoy(): LocalDate = LocalDate.now(ZoneId.of("America/Argentina/Buenos_Aires"))
    private fun largo(f: LocalDate) = "${f.dayOfMonth} de ${MESES[f.monthValue - 1]} de ${f.year}"
    private fun dia(f: LocalDate) = f.dayOfWeek.getDisplayName(TextStyle.FULL, Locale("es", "AR"))

    private fun parseFecha(s0: String, h: LocalDate, futura: Boolean): LocalDate? {
        val s = s0.trim().removePrefix("el ").trim()
        var d: Int
        var m: Int
        var y = -1
        when {
            s.startsWith("navidad") -> { d = 25; m = 12 }
            s.startsWith("nochebuena") -> { d = 24; m = 12 }
            s.startsWith("ano nuevo") || s.startsWith("fin de ano") -> { d = 1; m = 1 }
            else -> {
                val r = Regex("""^(\d{1,2})\s+de\s+([a-z]+)(?:\s+del?\s+(\d{4}))?$""").find(s) ?: return null
                d = r.groupValues[1].toInt()
                m = MESES.indexOf(r.groupValues[2]) + 1
                if (m == 0) return null
                if (r.groupValues[3].isNotEmpty()) y = r.groupValues[3].toInt()
            }
        }
        var f = try { LocalDate.of(if (y > 0) y else h.year, m, d) } catch (e: Exception) { return null }
        if (y < 0 && futura && f.isBefore(h)) f = f.plusYears(1)
        return f
    }

    private fun fechas(t: String): String? {
        val h = hoy()
        Regex("""^cuantos dias (?:faltan|quedan|hay) (?:para|hasta) (.+)$""").find(t)?.let { m ->
            val f = parseFecha(m.groupValues[1], h, true) ?: return null
            val dias = ChronoUnit.DAYS.between(h, f)
            return if (dias == 0L) "Es hoy." else "Faltan $dias días para el ${largo(f)}."
        }
        Regex("""^cuantos dias (?:pasaron|han pasado|pasaron) desde (.+)$""").find(t)?.let { m ->
            val f = parseFecha(m.groupValues[1], h, false) ?: return null
            return "Pasaron ${ChronoUnit.DAYS.between(f, h)} días desde el ${largo(f)}."
        }
        Regex("""^que dia (?:de la semana )?(?:fue|es|sera|cae|caera|cayo) (.+)$""").find(t)?.let { m ->
            val f = parseFecha(m.groupValues[1], h, false) ?: return null
            val verbo = if (f.isBefore(h)) "fue" else if (f == h) "es" else "será"
            return "El ${largo(f)} $verbo ${dia(f)}."
        }
        Regex("""^(?:que (?:fecha|dia) sera dentro de|dentro de) (\d+) (dias?|semanas?|mes|meses)(?: que (?:fecha|dia) sera)?$""").find(t)?.let { m ->
            val k = m.groupValues[1].toLong()
            val f = when {
                m.groupValues[2].startsWith("dia") -> h.plusDays(k)
                m.groupValues[2].startsWith("semana") -> h.plusWeeks(k)
                else -> h.plusMonths(k)
            }
            return "Dentro de $k ${m.groupValues[2]} será ${dia(f)} ${largo(f)}."
        }
        Regex("""^(?:que (?:fecha|dia) fue hace|hace) (\d+) (dias?|semanas?|mes|meses|anos?)(?: que (?:fecha|dia) fue)?$""").find(t)?.let { m ->
            val k = m.groupValues[1].toLong()
            val f = when {
                m.groupValues[2].startsWith("dia") -> h.minusDays(k)
                m.groupValues[2].startsWith("semana") -> h.minusWeeks(k)
                m.groupValues[2].startsWith("mes") -> h.minusMonths(k)
                else -> h.minusYears(k)
            }
            return "Hace $k ${m.groupValues[2]} fue ${dia(f)} ${largo(f)}."
        }
        return null
    }

    // ---------------- Teoría de números ----------------
    private fun primo(x: Long): Long {          // 0 si es primo; si no, el menor divisor
        if (x < 2) return x
        var d = 2L
        while (d * d <= x) { if (x % d == 0L) return d; d++ }
        return 0L
    }
    private fun mcd(a: Long, b: Long): Long = if (b == 0L) a else mcd(b, a % b)

    private fun numeros(t: String): String? {
        Regex("""^(?:es )?(\d{1,12})(?: es)? (?:un )?(?:numero )?primo$""").find(t)?.let { m ->
            val x = m.groupValues[1].toLong()
            if (x < 2) return "$x no es primo."
            val d = primo(x)
            return if (d == 0L) "$x es un número primo." else "$x no es primo: es divisible entre $d."
        }
        Regex("""^(?:cual es el )?(?:mcd|maximo comun divisor) de (\d{1,15}) y (\d{1,15})$""").find(t)?.let { m ->
            return "El máximo común divisor es ${mcd(m.groupValues[1].toLong(), m.groupValues[2].toLong())}."
        }
        Regex("""^(?:cual es el )?(?:mcm|minimo comun multiplo) de (\d{1,9}) y (\d{1,9})$""").find(t)?.let { m ->
            val a = m.groupValues[1].toLong(); val b = m.groupValues[2].toLong()
            if (a == 0L || b == 0L) return null
            return "El mínimo común múltiplo es ${a / mcd(a, b) * b}."
        }
        Regex("""^(?:cuanto es el |cual es el )?factorial de (\d{1,2})$""").find(t)?.let { m ->
            val k = m.groupValues[1].toInt()
            if (k > 20) return "Ese factorial es demasiado grande para calcularlo aquí."
            var r = 1L
            for (i in 2..k) r *= i
            return "El factorial de $k es $r."
        }
        Regex("""^(?:descompon|factoriza|descomposicion en factores primos de|factores primos de) (\d{1,12})$""").find(t)?.let { m ->
            var x = m.groupValues[1].toLong()
            val orig = x
            if (x < 2) return null
            val fs = ArrayList<String>()
            var d = 2L
            while (d * d <= x) {
                var e = 0
                while (x % d == 0L) { x /= d; e++ }
                if (e == 1) fs.add("$d") else if (e > 1) fs.add("$d^$e")
                d++
            }
            if (x > 1) fs.add("$x")
            return "$orig = ${fs.joinToString(" × ")}."
        }
        return null
    }
}
