# Jarvis unificado

Base: la app de la rama `main` (com.jarvis.chat), con su interfaz HUD, burbujas, herramientas, resumen diario,
memoria, diagnóstico y escucha de "Jarvis" en segundo plano. Sin tocar su interfaz.

## Añadido
- **Motor local integrado**: llama-server dentro de la APK (se compila en el workflow) + descarga del modelo la primera vez.
  Se usa al elegir en Ajustes el proveedor "Jarvis local (en este teléfono)" (http://127.0.0.1:8001/v1).
  Si ya hay un servidor en ese puerto (por ejemplo el de Termux), lo usa en vez de arrancar otro.
- **Modo rápido / razonar** (automático): contesta al instante, y razona solo en cálculos, lógica, "por qué", "explica", "compara"...
  Si el razonamiento no produce texto, reintenta en modo rápido.
- Ajustes de rendimiento (hilos, núcleos rápidos) leídos de las mismas preferencias "jarvis".
- Prompt local pensado para voz (frases cortas, sin markdown).

## Arreglado
- `main` no traía `settings.gradle.kts`, `build.gradle.kts` raíz ni `gradle.properties`: no podía compilar. Añadidos.
- Workflow con `setup-android@v4`, que arregla el error "Failed to find package 'tools'".

## No incluido todavía (está en los bloques, paquete com.octavo.jarvis)
Autopilot, Creative Studio, Developer Engine, pantalla de memoria, reactor animado y manos libres por turnos.

## Sin verificar
No se pudo compilar aquí. Falta comprobar el workflow, la URL del modelo en Hugging Face y la velocidad en el teléfono.
