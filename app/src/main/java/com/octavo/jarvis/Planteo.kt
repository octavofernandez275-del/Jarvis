package com.octavo.jarvis

/**
 * Razonamiento «asistido por programa» para problemas con incógnitas (edades, dinero, números, figuras…).
 * El modelo chico NO resuelve: solo traduce el enunciado a ecuaciones (salida corta y rápida). La calculadora las resuelve
 * de forma exacta, y el modelo solo redacta la respuesta con los valores ya comprobados.
 *   texto del problema -> [modelo] ecuaciones -> [Planteo] solución exacta -> [modelo] respuesta en lenguaje natural
 * También resuelve directamente sistemas escritos por el usuario («x+y=10; x-y=2»).
 */
object Planteo {

    class Solucion(
        val ecuaciones: List<String>,
        val resultados: Map<String, String>,      // «x» -> «24», o «3 o 2» si hay dos soluciones
        val significados: Map<String, String>     // «x» -> «edad de Ana»
    )

    private class Basta : RuntimeException()

    private val rxAlgebra = Regex(
        """\b(edad|edades|anos|doble|triple|cuadruple|mitad|suman|suma|sumados|diferencia|consecutivo|consecutivos|dos numeros|tres numeros|""" +
            """un numero|producto|cociente|mas que|menos que|veces|largo|ancho|perimetro|monedas|billetes|entre los dos|entre ambos|juntos|en total|cada uno)\b"""
    )

    /** ¿Es un problema donde conviene plantear ecuaciones? Debe tener datos numéricos y una relación entre cantidades. */
    fun esAlgebraico(texto: String): Boolean {
        val f = Parsers.fold(texto.trim())
        if (f.length > 600 || !Logica.esProblema(f)) return false
        if (Regex("""\d""").findAll(f).count() < 1) return false
        return rxAlgebra.containsMatchIn(f)
    }

    private const val SISTEMA = "Traduces problemas de matemática a ecuaciones. Responde SOLO con el planteo, sin explicar y sin resolver. " +
        "Primero una línea por cada incógnita con el formato «x: qué representa» (usa x, y, z), y después una ecuación por línea " +
        "usando solo números, x, y, z y los símbolos + - * / ^ ( ). Escribe siempre * para multiplicar. " +
        "Debe haber tantas ecuaciones como incógnitas."

    private val EJEMPLOS: List<Pair<String, String>> = listOf(
        "user" to "Ana tiene el doble de edad que Luis y juntos suman 36 años. ¿Cuántos años tiene cada uno?",
        "assistant" to "x: edad de Ana\ny: edad de Luis\nx = 2*y\nx + y = 36",
        "user" to "Un rectángulo tiene 30 cm de perímetro y su largo es 3 cm más que su ancho. ¿Cuánto mide cada lado?",
        "assistant" to "x: largo\ny: ancho\n2*x + 2*y = 30\nx = y + 3",
        "user" to "Compro 3 cuadernos a 120 pesos cada uno y pago con 500. ¿Cuánto me devuelven?",
        "assistant" to "x: vuelto\nx = 500 - 3*120"
    )

    /**
     * Pide el planteo al modelo (con salida cortada en cuanto hay suficiente) y lo resuelve.
     * [generar] recibe los mensajes y una función a la que entregar cada fragmento de texto.
     * Devuelve null si el planteo no se puede resolver (entonces se sigue por el camino normal).
     */
    fun intentar(texto: String, generar: (List<Pair<String, String>>, (String) -> Unit) -> Unit): Solucion? {
        val msgs = listOf("system" to SISTEMA) + EJEMPLOS + ("user" to texto.trim().take(600))
        val sb = StringBuilder()
        try {
            generar(msgs) { t ->
                sb.append(t)
                if (sb.length > 360 || sb.count { it == '\n' } > 8) throw Basta()
            }
        } catch (e: Basta) {
            // ya hay suficiente: se corta la generación
        }
        val sol = desdeTexto(sb.toString()) ?: return null
        return if (coherente(texto, sol)) sol else null
    }

    private fun normNum(s: String): String {
        val d = s.replace(',', '.').toDouble()
        return if (d == Math.floor(d) && Math.abs(d) < 1e12) d.toLong().toString() else d.toString()
    }

    /**
     * Comprueba que el planteo respete el enunciado antes de fiarse de él:
     *  - todos los números del enunciado deben aparecer en alguna ecuación (si el modelo se comió un dato, el planteo es incompleto);
     *  - cantidades de personas, edades, monedas, etc. no pueden ser negativas ni con decimales.
     */
    private fun coherente(enunciado: String, s: Solucion): Boolean {
        val rxNum = Regex("""\d+(?:[.,]\d+)?""")
        val enEc = HashSet<String>()
        for (e in s.ecuaciones) for (m in rxNum.findAll(e)) enEc.add(normNum(m.value))
        val f = Parsers.fold(Calculo.limpiarMiles(enunciado))
        for (m in rxNum.findAll(f)) {
            val v = normNum(m.value)
            if (v in enEc) continue
            val d = v.toDouble()
            val comoFraccion = normNum((d / 100).toString())          // «20%» escrito como 0,2
            if (comoFraccion in enEc) continue
            if (d in 1900.0..2100.0) continue                         // un año en el enunciado no entra en las cuentas
            return false
        }
        val contable = Regex("""\b(edad|edades|personas|alumnos|alumnas|monedas|billetes|animales|libros|cuadernos|manzanas|caramelos|hermanos|hijos|autos|ninos|ninas|estudiantes|paginas)\b""").containsMatchIn(f)
        for (r in s.resultados.values) for (p in r.split(" o ")) {
            val d = p.replace(',', '.').toDoubleOrNull() ?: return false
            if (contable && (d < 0 || d != Math.floor(d))) return false
        }
        return true
    }

    private fun desdeTexto(salida: String): Solucion? {
        val signif = LinkedHashMap<String, String>()
        val ecs = ArrayList<String>()
        for (linea in salida.lines()) {
            val l = linea.trim().trimStart('-', '*', '•', ' ')
            if (l.isEmpty()) continue
            val sig = Regex("""^([xyzXYZ])\s*:\s*(.{1,80})$""").find(l)
            if (sig != null) { signif[sig.groupValues[1].lowercase()] = sig.groupValues[2].trim(); continue }
            if (limpiarEc(l) != null) ecs.add(l)
        }
        if (ecs.isEmpty() || ecs.size > 3) return null
        return resolverEcuaciones(ecs, signif)
    }

    /** Texto que se añade al mensaje del usuario para que el modelo redacte la respuesta con los valores ya resueltos. */
    fun nota(s: Solucion): String {
        val sig = s.significados.entries.joinToString("; ") { "${it.key} = ${it.value}" }
        val res = s.resultados.entries.joinToString("; ") { "${it.key} = ${it.value}" }
        return "\n\n(Planteo resuelto y comprobado con la calculadora. " +
            (if (sig.isNotEmpty()) "Incógnitas: $sig. " else "") +
            "Ecuaciones: ${s.ecuaciones.joinToString("; ")}. Resultado: $res. " +
            "Responde la pregunta original en 2 o 3 frases usando exactamente estos valores; no repitas las ecuaciones ni cambies los números.)"
    }

    // ---------------------------------------------------------------- álgebra

    private fun limpiarEc(s: String): String? {
        val t = s.lowercase().replace("×", "*").replace("·", "*").replace("÷", "/").replace("−", "-")
            .replace(" ", "").replace(',', '.').replace(Regex("""^\d+\)"""), "")
        if (!Regex("""^[0-9xyz+\-*/^().=]+$""").matches(t)) return null
        if (t.count { it == '=' } != 1) return null
        val p = t.split('=')
        if (p[0].isEmpty() || p[1].isEmpty()) return null
        return t
    }

    private fun prep(s: String): String =
        s.replace(Regex("""(\d|\))(?=[xyz]|\()"""), "$1*")
            .replace(Regex("""([xyz])(?=\d|\(|[xyz])"""), "$1*")

    /** Resuelve 1 a 3 ecuaciones con x, y, z (lineales; con una sola incógnita también de segundo grado). */
    fun resolverEcuaciones(ecs0: List<String>, signif: Map<String, String> = emptyMap()): Solucion? {
        val ecs = ArrayList<String>()
        for (e in ecs0) ecs.add(limpiarEc(e) ?: return null)
        val vars = listOf("x", "y", "z").filter { v -> ecs.any { it.contains(v) } }
        if (vars.isEmpty() || vars.size != ecs.size) return null
        val n = vars.size

        fun residuo(i: Int, vals: Map<String, Double>): Double {
            val p = ecs[i].split('=')
            var e = "(" + prep(p[0]) + ")-(" + prep(p[1]) + ")"
            for (v in vars) e = e.replace(v, "(" + vals.getValue(v) + ")")
            return Calculo.evaluar(e)
        }

        val ceros = HashMap<String, Double>()
        for (v in vars) ceros[v] = 0.0
        val c = DoubleArray(n) { residuo(it, ceros) }
        val a = Array(n) { DoubleArray(n) }
        for (j in 0 until n) {
            val m = HashMap<String, Double>(ceros)
            m[vars[j]] = 1.0
            for (i in 0 until n) a[i][j] = residuo(i, m) - c[i]
        }
        // ¿Es lineal? Se comprueba en otro punto
        val punto = HashMap<String, Double>()
        for ((k, v) in vars.withIndex()) punto[v] = k + 2.0
        var lineal = true
        for (i in 0 until n) {
            var esp = c[i]
            for (j in 0 until n) esp += a[i][j] * (j + 2.0)
            if (Math.abs(residuo(i, punto) - esp) > 1e-6 * (1 + Math.abs(esp))) lineal = false
        }
        val resultados = LinkedHashMap<String, String>()
        if (lineal) {
            val sol = gauss(a, DoubleArray(n) { -c[it] }) ?: return null
            for ((k, v) in vars.withIndex()) resultados[v] = Calculo.formato(sol[k])
        } else {
            if (n != 1) return null
            val v = vars[0]
            fun g(x: Double): Double { val m = HashMap<String, Double>(); m[v] = x; return residuo(0, m) }
            val c0 = g(0.0)
            val g1 = g(1.0)
            val gm = g(-1.0)
            val qa = (g1 + gm) / 2 - c0
            val qb = (g1 - gm) / 2
            if (Math.abs(g(2.0) - (4 * qa + 2 * qb + c0)) > 1e-6 * (1 + Math.abs(g(2.0)))) return null
            val d = qb * qb - 4 * qa * c0
            if (Math.abs(qa) < 1e-9 || d < -1e-9) return null
            val raiz = Math.sqrt(Math.max(d, 0.0))
            val r1 = (-qb + raiz) / (2 * qa)
            val r2 = (-qb - raiz) / (2 * qa)
            resultados[v] = if (Math.abs(d) < 1e-9) Calculo.formato(r1) else Calculo.formato(r1) + " o " + Calculo.formato(r2)
        }
        return Solucion(ecs0.map { it.trim() }, resultados, signif)
    }

    private fun gauss(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        for (i in 0 until n) {
            var p = i
            for (r in i + 1 until n) if (Math.abs(a[r][i]) > Math.abs(a[p][i])) p = r
            if (Math.abs(a[p][i]) < 1e-12) return null          // sin solución única
            val ta = a[i]; a[i] = a[p]; a[p] = ta
            val tb = b[i]; b[i] = b[p]; b[p] = tb
            for (r in i + 1 until n) {
                val f = a[r][i] / a[i][i]
                for (cc in i until n) a[r][cc] -= f * a[i][cc]
                b[r] -= f * b[i]
            }
        }
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var s = b[i]
            for (cc in i + 1 until n) s -= a[i][cc] * x[cc]
            x[i] = s / a[i][i]
        }
        return x
    }
}
