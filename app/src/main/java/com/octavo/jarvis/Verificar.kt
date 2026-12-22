package com.octavo.jarvis

/**
 * Revisa las cuentas que escribe el modelo («17 × 23 = 381», «2 + 3 × 4 = 20», «(3 + 4) × 5 = 36») con la calculadora.
 * Un modelo chico se equivoca en aritmética aunque el razonamiento esté bien: aquí se detecta y se corrige.
 */
object Verificar {
    private const val N = """\(?\d+(?:[.,]\d+)?\)?"""
    // «a op b op c … = resultado»; no empieza en medio de una palabra ni de un número
    private val rx = Regex("""(?<![\w.,])($N(?:\s*[+\-−×*/÷^]\s*$N)+)\s*=\s*(\d+(?:[.,]\d+)?)""")
    private val rxMiles = Regex("""\d[.,]\d{3}(?!\d)""")

    private val rxResultadoMiles = Regex("""\d{1,3}(?:\.\d{3})+""")
    private fun conPuntos(v: Long): String = v.toString().reversed().chunked(3).joinToString(".").reversed()

    private class Fallo(val texto: String, val rango: IntRange, val correcto: String)

    private fun num(s: String) = s.replace(',', '.').toDouble()

    private fun revisar(texto: String): List<Fallo> {
        val out = ArrayList<Fallo>()
        for (m in rx.findAll(texto)) {
            // «-3 + 5 = 2» o «2 × 3 + 4 = 10» cortado: si antes hay un operador, la cuenta no empieza aquí
            val antes = texto.substring(0, m.range.first).trimEnd()
            if (antes.isNotEmpty() && antes.last() in "+-−×*/÷^(=") continue
            val izq = m.groupValues[1]
            if (rxMiles.containsMatchIn(izq)) continue          // «1.200 + 300»: en el enunciado el punto es ambiguo, no se toca
            val expr = izq.replace(" ", "").replace('−', '-').replace('×', '*').replace('÷', '/').replace(',', '.')
            val real = try { Calculo.evaluar(expr) } catch (e: Exception) { continue }
            if (real.isNaN() || real.isInfinite()) continue
            val dado = m.groupValues[2]
            val decimales = dado.substringAfter('.', dado.substringAfter(',', "")).length
            val tolerancia = 0.5 * Math.pow(10.0, -decimales.toDouble()) + 1e-9
            // «288.563»: puede ser miles (288563) o decimal; se acepta si cualquiera de las dos lecturas coincide con la cuenta
            val conMiles = rxResultadoMiles.matches(dado)
            val lecturas = if (conMiles) listOf(num(dado.replace(".", "")), num(dado)) else listOf(num(dado))
            val tol = if (conMiles) 0.5 else tolerancia
            if (lecturas.none { Math.abs(real - it) <= tol }) {
                val bien = if (conMiles && real == Math.floor(real) && Math.abs(real) >= 1000) conPuntos(real.toLong()) else Calculo.formato(real)
                out.add(Fallo("${izq.trim()} = $bien", m.groups[2]!!.range, bien))
            }
        }
        return out
    }

    /** Las cuentas mal hechas, ya corregidas («17 × 23 = 391»). Vacío si todo está bien. */
    fun errores(texto: String): List<String> = revisar(texto).map { it.texto }

    /** El texto con los resultados erróneos reemplazados por los correctos. */
    fun corregirTexto(texto: String): String {
        val fs = revisar(texto).sortedByDescending { it.rango.first }
        if (fs.isEmpty()) return texto
        val sb = StringBuilder(texto)
        for (f in fs) sb.replace(f.rango.first, f.rango.last + 1, f.correcto)
        return sb.toString()
    }
}
