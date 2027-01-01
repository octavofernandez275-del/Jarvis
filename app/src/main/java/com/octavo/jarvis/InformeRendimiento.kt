package com.octavo.jarvis

/** Compara las dos últimas versiones medidas y avisa de regresiones. Solo lee: no cambia ningún ajuste. */
object InformeRendimiento {
    private const val MARGEN = 0.10       // diferencias menores se consideran ruido
    private const val MUESTRAS = 3

    private class Datos {
        var ultima = 0L
        val generacion = ArrayList<Double>()
        val lectura = ArrayList<Double>()
        val carga = HashMap<String, Double>()
    }

    private fun campos(linea: String): List<String> {
        val r = ArrayList<String>()
        val s = StringBuilder()
        var comillas = false
        for (ch in linea) when {
            ch == '"' -> comillas = !comillas
            ch == ',' && !comillas -> { r.add(s.toString()); s.clear() }
            else -> s.append(ch)
        }
        r.add(s.toString())
        return r
    }

    private fun mediana(v: Collection<Double>): Double {
        val o = v.sorted()
        return (o[(o.size - 1) / 2] + o[o.size / 2]) / 2
    }

    fun resumir(lineas: List<String>): String {
        val columnas = lineas.firstOrNull { it.startsWith("hora_ms,") }?.split(",") ?: return "Todavía no hay mediciones."
        val versiones = HashMap<String, Datos>()
        for (linea in lineas) {
            val c = campos(linea)
            if (c.size != columnas.size) continue
            fun texto(n: String) = c.getOrNull(columnas.indexOf(n)).orEmpty()
            fun numero(n: String) = texto(n).toDoubleOrNull()
            val hora = texto("hora_ms").toLongOrNull() ?: continue
            if (texto("experimento") != "normal") continue
            val d = versiones.getOrPut(texto("version")) { Datos() }
            d.ultima = maxOf(d.ultima, hora)
            if (!texto("origen").startsWith("calentamiento") && (numero("tok_salida") ?: 0.0) >= 50)
                numero("tok_s")?.let { d.generacion.add(it) }
            val leidos = numero("tok_leidos") ?: 0.0
            val ms = numero("prefill_ms") ?: 0.0
            if (leidos >= 40 && ms > 0) d.lectura.add(leidos * 1000 / ms)
            numero("carga_ms")?.takeIf { it > 0 }?.let { d.carga[texto("pid")] = it / 1000 }
        }
        val orden = versiones.entries.sortedByDescending { it.value.ultima }
        val actual = orden.firstOrNull() ?: return "Todavía no hay mediciones."
        val anterior = orden.drop(1).firstOrNull { it.value.generacion.size >= MUESTRAS }
        fun fila(nombre: String, unidad: String, ahora: Collection<Double>, antes: Collection<Double>?, mayorEsMejor: Boolean): String {
            if (ahora.size < MUESTRAS) return "$nombre: faltan muestras (${ahora.size} de $MUESTRAS)"
            val a = mediana(ahora)
            val base = "$nombre: %.1f %s".format(a, unidad)
            if (antes == null || antes.size < MUESTRAS) return base
            val b = mediana(antes)
            val mejora = if (mayorEsMejor) (a - b) / b else (b - a) / b
            val juicio = when { mejora > MARGEN -> "mejor"; mejora < -MARGEN -> "⚠ REGRESIÓN"; else -> "igual" }
            return "$base (antes %.1f): $juicio".format(b)
        }
        val p = anterior?.value
        return "Versión ${actual.key}" + (anterior?.let { " frente a ${it.key}" } ?: "") + "\n" +
            fila("Generación", "tok/s", actual.value.generacion, p?.generacion, true) + "\n" +
            fila("Lectura", "tok/s", actual.value.lectura, p?.lectura, true) + "\n" +
            fila("Carga", "s", actual.value.carga.values, p?.carga?.values, false)
    }
}
