package com.octavo.jarvis

import org.junit.Assert.assertEquals
import org.junit.Test

class AlmacenCoreTest {
    private val mb = 1_048_576L

    @Test fun noEscribeConPocoEspacio() {
        assertEquals(false, AlmacenCore.hayEspacio(511 * mb, AlmacenCore.MINIMO_BASE))
        assertEquals(true, AlmacenCore.hayEspacio(512 * mb, AlmacenCore.MINIMO_BASE))
        assertEquals(false, AlmacenCore.hayEspacio(900 * mb, AlmacenCore.MINIMO_CONVERSACION))
    }

    @Test fun tamanos() {
        assertEquals("300 MB", AlmacenCore.tamano(300 * mb))
        assertEquals("1.5 GB", AlmacenCore.tamano(1536 * mb).replace(',', '.'))
    }
}
