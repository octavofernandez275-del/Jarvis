package com.octavo.jarvis

import com.octavo.jarvis.Detector.Formato
import org.junit.Assert.assertEquals
import org.junit.Test

class DetectorTest {
    private fun de(vararg b: Int, nombre: String = "m.bin") =
        Detector.formato(ByteArray(16) { (b.getOrElse(it) { 0 }).toByte() }, nombre)

    @Test fun gguf() = assertEquals(Formato.GGUF, de(0x47, 0x47, 0x55, 0x46, nombre = "x.cualquiera"))
    @Test fun ggml() = assertEquals(Formato.GGML, de(0x74, 0x6a, 0x67, 0x67))
    @Test fun safetensors() = assertEquals(Formato.SAFETENSORS, de(40, 0, 0, 0, 0, 0, 0, 0, '{'.code, '"'.code))
    @Test fun pytorchZip() = assertEquals(Formato.PYTORCH, de(0x50, 0x4b, 3, 4, nombre = "m.pt"))
    @Test fun pytorchViejo() = assertEquals(Formato.PYTORCH, de(0x80, 2))
    @Test fun onnx() = assertEquals(Formato.ONNX, de(0x08, 7, nombre = "m.onnx"))
    @Test fun zipCualquiera() = assertEquals(Formato.DESCONOCIDO, de(0x50, 0x4b, 3, 4, nombre = "fotos.zip"))
    @Test fun elNombreNoEngana() = assertEquals(Formato.DESCONOCIDO, de(1, 2, 3, 4, nombre = "falso.gguf"))
}
