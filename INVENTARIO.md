# Inventario de la versión actual (app/)

Extraído del código; no es una prueba de que cada función opere.

| Módulo | Descripción en el código |
|---|---|
| Agente.kt | El "obrero" de Jarvis: hace las tareas por su cuenta, una a la vez. - Investigar: busca en Wikipedia y en la web, lee las mejores páginas y las resume con el mo |
| Agentes.kt | Sistema multiagente. Cada especialista está respaldado por código que ya existe y funciona (no hay «agentes» de adorno): investigar delega en el agente de tarea |
| Ajustes.kt | Ajustes de rendimiento del motor que se cambian con comandos ("hilos 4"), sin recompilar. Por defecto: reparto AUTOMÁTICO según el procesador (ver Cpu.perfil: p |
| Assistant.kt | Se lanza dentro del callback de tokens para abortar una respuesta en curso. */ private class Cancelado : RuntimeException() /** Cerebro de Jarvis, independiente |
| Autopilot.kt | Persistencia local independiente del chat y del motor conversacional. */ private object MissionStore { private const val PREF = "jarvis_autopilot" private const |
| BootReceiver.kt | Al encender el teléfono (o actualizar la app) arranca el servicio, que carga el motor en segundo plano: así Jarvis ya está listo cuando lo necesitas. Se desacti |
| Boxeo.kt | Acceso al juego Jarvis Boxeo (app aparte, hecha con Godot en la carpeta boxeo/). Solo lo abre; si no está instalado, avisa. |
| Bus.kt | Bus central de eventos: los módulos del núcleo cognitivo se avisan entre sí por aquí sin conocerse. Los suscriptores se ejecutan en el hilo que publica y un fal |
| Calculo.kt | Calculadora local: las cuentas no se le piden al modelo (un modelo chico se equivoca y además tarda). Entiende «cuánto es 15 por 12», «calcula (3+4)*5», «el 15% |
| Charla.kt | Control de calidad de las respuestas del modelo (sirve para el central y para los especialistas): - limpiar(): quita markdown (**, #, `), enlaces/«Fuentes» inve |
| Chat.kt | Chat con el modelo local EN STREAMING: llama a onToken con cada fragmento apenas llega, así se ve el texto y empieza la voz sin esperar la respuesta completa. E |
| Cierres.kt | «Caja negra» de los cierres que NO son errores de Kotlin (esos ya los guarda Assistant): cuando Android mata el proceso por falta de memoria, por abuso de recur |
| Commands.kt | Respuesta de un comando local. - texto: lo que Jarvis muestra y dice. - permiso: si no es null, falta ese permiso; hay que pedirlo y repetir el comando. - despu |
| Companero.kt | El lado «persona» de Jarvis: criterio propio, iniciativa y debate. - PERSONA: cómo conversa (opina, discrepa con razones, retoma lo hablado). - Debate: «debatam |
| Compresor.kt | Compresión de datos para que llegue MÁS información en MENOS texto (y por tanto más rápido: en este teléfono cada token que el modelo tiene que leer cuesta tiem |
| CorreccionVoz.kt | Corrige lo que el reconocedor de voz del teléfono entiende mal cuando dices "Jarvis" (por ejemplo "llaves", "yarvis", "charvis") y elige, entre las alternativas |
| Cpu.kt | Lee cómo es el procesador para repartir los hilos del modelo con criterio: los núcleos más rápidos primero (p. ej. los 2 Cortex-A75 de un Unisoc T7200 antes que |
| Documentos.kt | Crea archivos reales sin librerías: PowerPoint (.pptx), Word (.docx) y PDF. Los .pptx y .docx se arman a mano (son ZIP con XML) y los PDF con la herramienta de  |
| Engine.kt | Motor local: corre llama-server (empaquetado en la APK) y habla con él por HTTP en 127.0.0.1. |
| EngineManager.kt | Ciclo de vida del motor (llama-server) para cuidar la RAM y la batería. El motor se puede apagar (y con él el servicio en primer plano) y se vuelve a encender c |
| Evolucion.kt | Banco de parámetros versionado (puro, sin Android). Cada cambio guarda cómo estaba todo antes, se prueba con tráfico real y se declara estable o se revierte sol |
| Extensiones.kt | Una extensión: añade respuestas o herramientas sin tocar el núcleo. Declara los permisos que necesita. */ interface Plugin { val id: String val nombre: String v |
| Gguf.kt | Revisión de la estructura de un GGUF (sin Android, para poder probarla en la JVM). |
| Gobernanza.kt | Seguridad y gobernanza de todo lo que Jarvis hace POR SU CUENTA (lo que tú le pides directamente no pasa por aquí). Permisos granulares, niveles de autonomía co |
| HandsFree.kt | Modo manos libres por TURNOS: escucha -> responde -> vuelve a escuchar. - No escucha mientras Jarvis habla (así no se oye a sí mismo). - Para cuidar la batería  |
| Hilos.kt | Prioridad de hilos de Jarvis: MÁXIMA y permanente (por defecto; se puede volver atrás con "prioridad baja"). - Modelo (llama-server): todos sus hilos a PRIORIDA |
| Importador.kt | Importa modelos .gguf elegidos en el teléfono a la carpeta de modelos de Jarvis. No cambia el modelo en uso. |
| JarvisService.kt | Servicio en primer plano: mantiene vivo el proceso (y con él el motor de IA y la voz) cuando sales de la app o apagas la pantalla. Muestra una notificación con  |
| Logica.kt | Detecta problemas de lógica o de cuentas con enunciado y les da el tratamiento que mejora a un modelo chico: pasos cortos y numerados, comprobar el resultado, r |
| MainActivity.kt | Pantalla de Jarvis: burbujas de conversación (tú en rojo, Jarvis en azul), reactor, estado en píldora, barra de entrada redonda y accesos rápidos. Solo muestra  |
| Memory.kt | Memoria de Jarvis, en tres niveles y sin gastar IA ni batería: 1. Datos: lo que le pides recordar ("recuerda que…") y lo que aprende solo de lo que cuentas de t |
| Metacognicion.kt | Jarvis examinando a Jarvis: confianza e incertidumbre de lo que contesta, cambios de tema que evitan mezclar contexto, bucles de generación, inventario real de  |
| ModelosActivity.kt | Administrador de modelos: importar, elegir y borrar los .gguf que hay en el teléfono. |
| Motores.kt | Modo multimodelo. El motor CENTRAL (Engine, puerto 8001, el modelo potente) sigue siendo el cerebro: hace las tareas, redacta con los datos de internet y es el  |
| Nucleo.kt | Núcleo cognitivo: el coordinador de todos los subsistemas (bus, memoria, saber, gobernanza, recursos, metacognición, voluntad, agentes, evolución y extensiones) |
| Orquestador.kt | Coordinador del modo multimodelo. Decide con reglas (sin gastar el modelo) a quién le toca cada cosa: - charla corriente             -> especialista de CHARLA - |
| Parsers.kt | Utilidades de texto en español: normalizar, leer horas y duraciones, fecha y hora actuales. |
| Planteo.kt | Razonamiento «asistido por programa» para problemas con incógnitas (edades, dinero, números, figuras…). El modelo chico NO resuelve: solo traduce el enunciado a |
| Plantillas.kt | (sin descripción) |
| Proceso.kt | La estructura de pensamiento de Jarvis: un proceso con puertas de control, como el de una empresa seria. *   1 ACLARAR     ¿se entiende lo que pide? Si es ambig |
| Razonar.kt | Decide si una pregunta debe "pensar" antes de contestar. En un teléfono el razonamiento es MUY lento (el modelo escribe cientos de palabras ocultas a pocos toke |
| ReactorView.kt | Reactor de Jarvis: círculos azules con acentos rojos, triángulo central y brillo que respira. Reacciona a lo que hace Jarvis: - en reposo: gira lento y respira  |
| Recuerdos.kt | Memoria episódica, operativa y de decisiones (pura, sin Android). Operativa: lo que se maneja ahora mismo (caduca a los 10 min). Episódica: lo vivido, que se co |
| Recursos.kt | Mide el teléfono (RAM, batería, temperatura, estado térmico) y decide solo el modo de trabajo: rendimiento, equilibrado o ahorro. Detecta saturación y suspende  |
| Saber.kt | Utilidades de texto del núcleo: palabras significativas sin tildes ni mayúsculas. |
| Solver.kt | Solucionadores EXACTOS para lo que un modelo chico suele fallar: regla de tres, ecuaciones, promedios, conversión de unidades, cuentas con fechas y teoría de nú |
| SpeechText.kt | Limpia el texto de la IA para que suene bien al hablarlo: sin markdown, sin emojis, sin enlaces ni etiquetas. |
| Tareas.kt | Lista de tareas guardada en un archivo de la app. Se puede usar desde cualquier hilo. |
| TareasActivity.kt | Pantalla de tareas: lista con tarjetas, botones para que Jarvis las haga, piloto automático y curiosidad. Mismo estilo que la pantalla principal (fondo oscuro,  |
| Tema.kt | Estilo compartido de las pantallas: fondo oscuro, azul y rojo, bordes de neón. |
| Termico.kt | Vigila el calor y el ahorro de energía del teléfono para no forzar el procesador cuando está caliente. - Android 10+: usa el estado térmico oficial del sistema  |
| Verificar.kt | Revisa las cuentas que escribe el modelo («17 × 23 = 381», «2 + 3 × 4 = 20», «(3 + 4) × 5 = 36») con la calculadora. Un modelo chico se equivoca en aritmética a |
| VoiceController.kt | Voz de Jarvis: reconocimiento de voz del sistema y TTS, sin bibliotecas externas. Todas las operaciones de Android se ejecutan en el hilo principal. |
| VoiceInput.kt | Voz de entrada (SpeechRecognizer de Android, en español). Se usa SOLO desde el hilo principal (así lo exige SpeechRecognizer). * Ahorro: el reconocedor se crea  |
| VoiceOutput.kt | Voz de salida (TextToSpeech en español). Habla frase por frase mientras llegan los tokens de Engine.chat. * Uso:  val t = startReply();  feed(t, token)...;  end |
| Voluntad.kt | Voluntad: objetivos persistentes con prioridad, fecha, proyecto y pasos con dependencias. Divide lo complejo en pasos (por plantillas, sin inventar), elige el s |
| Web.kt | Internet para las tareas de Jarvis: buscar, leer páginas y descargar archivos. Sin claves ni dependencias. |

## Fases
1. Administrador de modelos y cero descargas automáticas (esta entrega; falta compilar y probar en el teléfono).
2. Asignar modelos a los papeles de especialista, con control de RAM.
3. Selección automática opcional por complejidad.
4. Mediciones de RAM, temperatura y velocidad, y ajuste de hilos y contexto.
