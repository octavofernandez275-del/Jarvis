# Cambios de esta revisión

## Velocidad y razonamiento
- **Dos modos** (`Chat.kt`): RAPIDO (sin "pensar", respuesta inmediata) y RAZONAR (el modelo piensa antes de contestar).
  `Razonar.necesita()` elige solo: cálculos, "por qué", "explica", "compara", "paso a paso", textos largos, etc.
  Lo que piensa no se muestra ni se dice; el estado muestra "Pensando…". Si piensa demasiado y no llega texto, repite en modo rápido.
- Antes el camino activo usaba `Engine.chat` sin desactivar el razonamiento de Qwen: respuestas lentas o vacías. Ahora todo pasa por `Chat.stream`.
- Muestreo ajustado (`top_p`, `top_k`) y `cache_prompt` para reutilizar lo ya procesado.
- Prompt del sistema nuevo: español claro, frases cortas para voz, sin markdown, paso a paso en cálculos, sin inventar datos.

## Motor (`Engine.kt`)
- Contexto 2048 -> 4096 (cabe el razonamiento y el historial). `--jinja` explícito.
- Ahora SÍ lee `Ajustes` (hilos, hilos de lectura) y `Cpu` (fijar núcleos rápidos si `hilos` <= núcleos rápidos). Antes se ignoraban.
- Descarga del modelo con hasta 4 reintentos, reanudación y comprobación de que no quedó a medias.

## Pantalla (`MainActivity.kt`)
- Estaba sin conectar a `Assistant`: no había micrófono, manos libres, reactor ni comandos. Ahora hay reactor, botón de micrófono,
  botón "Manos libres", botón Enviar que se convierte en "detener" mientras responde, y acceso a AUTOPILOT.
- Retiene el motor mientras la pantalla está visible y arranca el servicio en primer plano.

## Manifest
- Añadidos `WAKE_LOCK` (sin él el wakelock de `Assistant` lanzaba excepción), `READ_CONTACTS` (los comandos de llamar lo piden)
  y `<queries>` (sin ellos Android 11+ no ve el reconocedor de voz ni las apps a abrir).

## Pendiente de verificar (no pude compilar aquí)
- Compilar en GitHub Actions y probar en el teléfono.
- Confirmar que la URL del modelo en Hugging Face sigue existiendo.
