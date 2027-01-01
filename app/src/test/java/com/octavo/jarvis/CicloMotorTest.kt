package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class CicloMotorTest {
    @Test fun estados() {
        assertEquals(EstadoMotor.APAGADO, EstadoMotor.de(false, false, false, false, false))
        assertEquals(EstadoMotor.LIBERADO, EstadoMotor.de(false, true, true, false, true))
        assertEquals(EstadoMotor.CARGANDO, EstadoMotor.de(true, false, false, false, false))
        assertEquals(EstadoMotor.CARGADO, EstadoMotor.de(true, true, false, false, false))
        assertEquals(EstadoMotor.PREPARADO, EstadoMotor.de(true, true, true, false, false))
        assertEquals(EstadoMotor.ACTIVO, EstadoMotor.de(true, true, true, true, false))
    }

    @Test fun limiteConcurrenteYConVentana() {
        val limite = LimiteRecuperacion(2, 1000)
        val dadas = AtomicInteger()
        List(20) { Thread { if (limite.permitir(5000)) dadas.incrementAndGet() } }.onEach { it.start() }.forEach { it.join() }
        assertEquals(2, dadas.get())
        assertEquals(false, limite.permitir(5999))
        assertEquals(true, limite.permitir(6000))
    }

    @Test fun avisaSoloSiElProcesoSigueSiendoElVigente() {
        for (vigente in listOf(true, false)) {
            val avisos = AtomicInteger()
            val p = ProcessBuilder("sleep", "30").start()
            val hilo = vigiarProceso(p, { vigente }) { avisos.incrementAndGet() }
            p.destroyForcibly()
            hilo.join(5000)
            assertEquals(if (vigente) 1 else 0, avisos.get())
        }
    }

    @Test fun unaInterrupcionPropiaNoCuentaComoFallo() {
        val f = File.createTempFile("guardia", null).apply { delete(); deleteOnExit() }
        repeat(5) { GuardiaFallos(f, 1).apply { assertEquals(true, empezar()); anular() } }
        GuardiaFallos(f, 1).empezar()                                   // un fallo real
        GuardiaFallos(f, 1).apply { empezar(); anular() }               // una interrupción no borra ese fallo
        assertEquals(true, GuardiaFallos(f, 1).empezar())
        assertEquals(false, GuardiaFallos(f, 1).empezar())
    }
}
