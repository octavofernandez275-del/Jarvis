# bloques-1-4 + mejoras (interfaz sin cambios)

La pantalla (`MainActivity.kt`) es EXACTAMENTE la de bloques-1-4: no se tocó.

## Mejoras por debajo
- Modo rápido / razonar automático (`Chat.kt`, `Engine.chat`): contesta al instante y razona solo en cálculos, lógica,
  "por qué", "explica", "compara"... Si el razonamiento no da texto, reintenta rápido. Lo pensado no se muestra.
- Motor (`Engine.kt`): contexto 4096, `--jinja`, lee Ajustes (hilos) y Cpu (núcleos rápidos), descarga con reintentos.
- Planificador de Autopilot en modo rápido siempre (`Engine.chatRapido`).
- Manifest: WAKE_LOCK, READ_CONTACTS y <queries> (reconocedor de voz y apps).
- Workflow con `setup-android@v4`.

## Pendiente de verificar
Sin compilar aquí. Mientras razona, la pantalla de bloques-1-4 no muestra "Pensando…" (se quedaría en silencio unos segundos).
