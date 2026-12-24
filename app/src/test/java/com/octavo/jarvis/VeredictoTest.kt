package com.octavo.jarvis

import org.junit.Assert.assertTrue
import org.junit.Test

class VeredictoTest {
    private val exps = listOf("a", "b", "c")
    private fun filas(total: (String, Int) -> Long, salida: (String) -> Int = { 64 }) = exps.flatMap { e ->
        (1..2).flatMap { r -> listOf("x", "y").map { q -> Veredicto.Fila(e, r, q, 30, salida(e), total(e, r), 1000, 5.0) } }
    }
    private fun decidir(f: List<Veredicto.Fila>) = Veredicto.decidir(f, exps, 2, 2)

    @Test fun ganaElClaro() = assertTrue(decidir(filas({ e, _ -> if (e == "b") 8000 else 10000 })).contains("GANADOR: b ("))
    @Test fun empateNoDecide() = assertTrue(decidir(filas({ e, _ -> if (e == "b") 9900 else 10000 })).contains("SIN GANADOR"))
    @Test fun ventajaMayorQueElRuido() = assertTrue(decidir(filas({ e, r -> if (e == "b") 7000L + r * 100 else 10000 })).contains("GANADOR: b ("))
    @Test fun variacionGrandeAnula() = assertTrue(decidir(filas({ e, r -> if (e == "b") 5000L + r * 3000 else 10000 })).contains("SIN GANADOR"))
    @Test fun faltanFilas() = assertTrue(decidir(filas({ _, _ -> 10000 }).drop(1)).contains("faltan filas"))
    @Test fun tokensDistintos() = assertTrue(decidir(filas({ _, _ -> 10000 }, { e -> if (e == "c") 60 else 64 })).contains("distinta cantidad"))
}
