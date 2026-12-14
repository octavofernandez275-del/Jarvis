# Núcleo cognitivo v1.3 — registro de cambios

Base: rama bloques-multimodelo-v5 + parches v7.1, v7.2 (ya presentes) y v7.3 (aplicado en esta entrega).

## Archivos nuevos (app/src/main/java/com/octavo/jarvis)
Bus.kt (bus de eventos + telemetría) · Saber.kt (grafo de conocimiento, fiabilidad, extractor) · Recuerdos.kt (memoria episódica/operativa/decisiones, almacén con respaldos) · Gobernanza.kt (permisos, autonomía, aprobación, auditoría, freno) · Recursos.kt (RAM/batería/temperatura, modos automáticos) · Metacognicion.kt (confianza, bucles, cambio de tema, capacidades, autodiagnóstico) · Voluntad.kt (objetivos, pasos, agenda) · Agentes.kt (10 especialistas + coordinador) · Evolucion.kt (parámetros versionados, prueba y reversión) · Extensiones.kt (plugins, documentación automática) · Nucleo.kt (fachada, comandos, batería de pruebas) · app/src/test/.../NucleoTest.kt

## Archivos modificados
Assistant.kt (ganchos: inicio, tic, entrada, contexto, corte de bucles, salida, medición, historial adaptativo, cambio de tema) · Commands.kt (+1 línea) · Ajustes.kt (+modo ahorro reduce un hilo) · Proceso.kt (+2 funciones) · build.gradle.kts (versión 1.3, deps de test) · .github/workflows/build.yml (paso de pruebas informativo) · parche v7.3 aplicado.

## Problemas del punto 13
Primera respuesta: contexto cognitivo solo si hay coincidencias y con tope por modo; historial menor si el teléfono sufre. Invenciones: puerta v7.3 + confianza + datos web solo como HECHO con ≥2 dominios. Mezcla de contexto: se suelta el historial ante un tema sin palabras en común. Bucles: corte y recorte durante la generación. Calibración: modo automático por batería/calor/RAM.

## Comandos nuevos
estado cognitivo · diagnóstico · tus capacidades · nuevo objetivo X [prioridad alta, para N días, proyecto P] · mis objetivos · pausa/reanuda/elimina objetivo N · completa paso N del objetivo M · avanza objetivos · apaga/enciende la autonomía · autonomía 0-3 · aprueba/rechaza [N] · aprobaciones pendientes · auditoría · recursos [automático|rendimiento|equilibrado|ahorro] · respalda/restaura la memoria · consolida la memoria · datos desactualizados · qué debes mejorar · aplica la mejora N · revierte el último cambio · historial de cambios · restaura versión estable · pruebas del sistema · documenta el sistema · extensiones · coordina X · especialistas

## Verificación REAL realizada (y lo que no)
Hecho: parche v7.3 aplicado con git apply sin conflictos; balance de delimitadores en todos los archivos tocados; análisis léxico Kotlin (los únicos tokens marcados son `$` literales en regex, ya existentes en el código base); referencias cruzadas a todos los objetos/funciones existentes comprobadas por script (0 símbolos inexistentes).
NO hecho: no hay compilador Kotlin ni Android SDK en este entorno, así que NO se ejecutó assembleDebug, ni las pruebas JUnit, ni se midió RAM/batería/latencia. Las pruebas están escritas (≈25 en JVM + 4 en teléfono con «pruebas del sistema») pero sin ejecutar. La compilación real ocurre en GitHub Actions; si falla, pegue el error y lo corrijo.

## Límites honestos
No modifica el modelo ni su código; la autoevolución ajusta 3 parámetros propios con reversión automática. Las aprobaciones pendientes no sobreviven a un reinicio. Extensiones: aislamiento por hilo y tiempo, sin ninguna instalada. Los pasos de «programar» son listas de control, no ejecución de código.
