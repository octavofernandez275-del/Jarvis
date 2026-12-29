package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test

class RegistroPruebaTest {
    @Test fun elProgresoNoSeTapa() =
        assertEquals("Autoprueba 1/5 · Preparando el modelo…", RegistroPrueba.conPrefijo("Autoprueba 1/5", "Preparando el modelo…"))
    @Test fun sinPruebaElEstadoNoCambia() = assertEquals("Jarvis listo", RegistroPrueba.conPrefijo("", "Jarvis listo"))
    @Test fun resumenDistingueElCorte() =
        assertEquals("Autoprueba INTERRUMPIDA: 3 aprobadas, 1 fallidas, en 90 s.", RegistroPrueba.resumen(true, 3, 1, 90))
}
