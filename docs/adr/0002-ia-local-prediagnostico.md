# 0002. IA local en el teléfono para prediagnósticos

- Estado: propuesto
- Fecha: 2026-12-05
- Decisores: Brayan Villalobos
- Relacionados: [0001](0001-contrato-de-datos-para-ia.md), [0003](0003-proveedor-nube-api-key.md), [0004](0004-calidad-de-lectura-por-pid.md), [spec de prediagnóstico](../specs/ia-prediagnostico.md)

## Contexto y problema

ThermoGuard ya hace análisis determinista en el teléfono: `ThermalAnalysisEngine` (estados, tendencia de 45 s, alerta en ralentí, subida rápida) y `FanCycleDetector` (ciclos inferidos del electroventilador, `FAN_MISSED`). Lo que falta es una **explicación del viaje completo** en lenguaje natural: qué patrón se vio, qué tan grave es, en qué datos se apoya y qué revisar después. La app funciona sin internet y eso debe seguir así.

El resultado es un **prediagnóstico orientativo, nunca un diagnóstico**: no reemplaza al mecánico ni certifica nada, en la misma línea del aviso del README.

## Factores de decisión

- Funcionar sin conexión y sin cuenta.
- Cubrir el teléfono real de Brayan y los Samsung Galaxy que usan los talleres, no solo los de gama alta.
- No afectar el monitoreo en vivo: el servicio en primer plano tiene prioridad sobre todo.
- Tamaño de la app y del modelo descargado; batería y temperatura del teléfono.
- Salida estructurada verificable (hallazgos con evidencia citada).

## Opciones consideradas

1. **Reglas sin LLM.** Detectores deterministas sobre el JSON `tg-ai` ([0001](0001-contrato-de-datos-para-ia.md)) con textos plantilla.
2. **Gemini Nano vía AICore con ML Kit GenAI (Prompt API).**
3. **Modelo pequeño propio con LiteRT-LM** (sucesor de MediaPipe LLM Inference) o **llama.cpp**.

### 1. Reglas sin LLM

- Corre en cualquier teléfono, en milisegundos, sin descarga. Se prueba con JUnit como el resto del núcleo.
- Cubre bien los patrones conocidos: termostato abierto (refrigerante bajo en carretera), ventilador que no entra (`FAN_MISSED`), voltaje sostenido fuera de rango, pocos datos.
- No redacta ni combina patrones nuevos.

### 2. Gemini Nano (AICore, ML Kit GenAI)

Datos verificados el 2026-12-05:

- La Prompt API está en **beta** desde 2026-01-28, "not subject to any SLA or deprecation policy"; ninguna API GenAI de ML Kit es GA ([notas de versión de ML Kit](https://developers.google.com/ml-kit/release-notes), [Prompt API](https://developers.google.com/ml-kit/genai/prompt/android)).
- API mínima 26 (la misma `minSdk` de ThermoGuard), pero lo que manda es la lista de dispositivos ([primeros pasos](https://developers.google.com/ml-kit/genai/prompt/android/get-started)).
- **Samsung en la lista oficial:** Galaxy S25, S25+, S25 Edge, S25 Ultra, S26, S26+, S26 FE, S26 Ultra, Tab S12+, Tab S12 Ultra, Z Flip7, Z Flip8, Z Fold7, Z Fold8, Z Fold8 Ultra y Z TriFold. **No aparecen el Galaxy S24 ni ningún Galaxy A** ([ML Kit GenAI, dispositivos](https://developers.google.com/ml-kit/genai)). No se consultó samsung.com: cualquier otra afirmación de Samsung queda **sin verificar**.
- Contexto: entrada más salida dentro de la ventana, "typically 4,000 tokens"; las notas de 2026-07-14 hablan de salida de hasta 4.096 tokens. Las dos fuentes no coinciden del todo: se lee `getTokenLimit()` en el equipo ([primeros pasos](https://developers.google.com/ml-kit/genai/prompt/android/get-started), [notas de versión](https://developers.google.com/ml-kit/release-notes)).
- **Solo en primer plano:** las llamadas en segundo plano pueden fallar con `BACKGROUND_USE_BLOCKED` ([ML Kit GenAI](https://developers.google.com/ml-kit/genai)).
- **Cuota por app** para proteger la batería: errores `BUSY` o `PER_APP_BATTERY_USE_QUOTA_EXCEEDED` (misma página).
- No funciona con el bootloader desbloqueado ([primeros pasos](https://developers.google.com/ml-kit/genai/prompt/android/get-started)).
- El modelo lo descarga y comparte AICore (`checkStatus()`: `AVAILABLE`, `DOWNLOADABLE`, `DOWNLOADING`, `UNAVAILABLE`) y luego funciona sin conexión ([Gemini Nano en Android](https://developer.android.com/ai/gemini-nano)). El tamaño de la descarga **no está publicado** (sin verificar).
- La API de Summarization no soporta español (inglés, japonés y coreano). La calidad de la Prompt API en español **no está verificada**.
- Las librerías GenAI recientes exigen Kotlin 2.3 o superior ([notas de versión](https://developers.google.com/ml-kit/release-notes)); el proyecto usa Kotlin 2.1.0 (`gradle/libs.versions.toml`), así que habría que subirlo.

Conclusión: no sirve como única opción local (deja fuera el S24 y toda la serie A), pero no pesa en el APK y es la mejor calidad local en los equipos que lo tienen.

### 3. LiteRT-LM o llama.cpp

- MediaPipe LLM Inference quedó en **modo de mantenimiento** y Google recomienda migrar a LiteRT-LM (cita vista en resultados de búsqueda de la [guía de LLM Inference](https://developers.google.com/edge/mediapipe/solutions/genai/llm_inference/android); la URL hoy redirige a contenido de LiteRT-LM, **parcialmente verificado**).
- LiteRT-LM: API de Kotlin marcada como estable, CPU, GPU y NPU en Android ([LiteRT-LM](https://developers.google.com/edge/litert-lm/overview)). Tamaños publicados: Gemma3-1B 1.005 MB, Gemma 4 E2B 2.583 MB, Gemma 4 E4B 3.654 MB. Referencia publicada: Gemma 4 E2B en GPU de un Galaxy S26 Ultra, 52 tokens/s de decodificación y 676 MB de memoria pico (misma página). Requisito mínimo de RAM: **no publicado**.
- llama.cpp: guía oficial para Android con la app de ejemplo `examples/llama.android`, compilación con NDK para arm64-v8a ([docs/android.md](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md)). Aceleración OpenCL verificada solo en GPU Adreno 750 a 840 ([OPENCL.md](https://github.com/ggml-org/llama.cpp/blob/master/docs/backend/OPENCL.md)); los Galaxy con Exynos (GPU Xclipse) quedarían en CPU. Tamaño de un GGUF Q4_K_M de 1B a 3B: 0,7 a 2 GB (**sin verificar**).
- Ambos exigen descargar el modelo aparte (1 a 3,6 GB): no puede ir en el APK. La descarga necesita red una vez, lo que choca con "sin conexión primero" y con el almacenamiento del teléfono.

## Decisión

**Arquitectura en capas, con reglas como base obligatoria:**

1. **Reglas sin LLM (siempre).** Producen los hallazgos con el formato de salida de la [spec](../specs/ia-prediagnostico.md). Si no hay más proveedores, el usuario igual recibe un prediagnóstico.
2. **Gemini Nano, opcional, si `checkStatus()` es `AVAILABLE` o `DOWNLOADABLE`.** El LLM no inventa hallazgos: recibe el JSON `tg-ai` y los hallazgos de las reglas, y su trabajo es explicarlos en español, priorizarlos y sugerir la siguiente prueba. Su salida se valida contra el mismo esquema y cada evidencia citada se comprueba contra el JSON; si algo no valida, se muestra solo el resultado de las reglas.
3. **LiteRT-LM con Gemma queda fuera de la v1.** Se reevalúa cuando haya datos de calidad en español con los casos de la spec y si los usuarios sin Gemini Nano lo piden. llama.cpp se descarta por ahora (NDK, compilación nativa propia, aceleración irregular en Exynos).
4. Para modelos grandes está la nube con llave del usuario ([0003](0003-proveedor-nube-api-key.md)).

### Cuándo corre

- **Al cerrar un viaje, no en vivo.** El monitoreo en vivo ya tiene alertas deterministas con latencia de segundos; un LLM no agrega valor ahí y competiría por CPU, batería y temperatura con el sondeo Bluetooth.
- **Las reglas** corren solas al cerrar el viaje (`stopMonitoring` o la parada automática), en un hilo de fondo, en menos de 1 s, y su resultado queda guardado con el viaje.
- **Gemini Nano** corre solo cuando el usuario abre el viaje en Historial y toca "Explicar" (la API exige primer plano). No se ejecuta desde `MonitoringService`.
- Nunca mientras `MonitoringService` tiene una sesión activa: el botón se deshabilita con "termina el viaje para analizarlo".

### Límites

- Entrada: el JSON `tg-ai` recortado para que entrada más salida quepan en `getTokenLimit()` (objetivo 2.500 de entrada y 800 de salida en Gemini Nano). Se recortan ventanas de muestras antes que el resumen ([0001](0001-contrato-de-datos-para-ia.md)).
- Una inferencia por toque; sin reintentos automáticos si AICore devuelve `BUSY` o `PER_APP_BATTERY_USE_QUOTA_EXCEEDED` (se muestra el resultado de las reglas y "inténtalo más tarde").
- Temperatura del teléfono: si `PowerManager.getThermalHeadroom()` (API 30+) indica estrangulamiento, se omite el LLM ([ADPF térmico](https://developer.android.com/games/optimize/adpf/thermal)). Esa guía es para juegos; no hay guía oficial de batería o temperatura específica para LLM en el teléfono (**sin verificar**).
- Tamaño: cero MB extra en el APK (AICore gestiona el modelo). La dependencia de ML Kit GenAI se mide en el APK antes de aceptarla.

### Lenguaje del resultado

Todo texto que muestre la app dice "prediagnóstico orientativo", usa "compatible con" y "posible" en vez de "falla de", y cierra con "confírmalo con un mecánico". La spec define las palabras prohibidas y las pruebas que lo verifican.

## Consecuencias

Positivas:
- Todos los usuarios reciben algo útil sin red ni descarga; los que tienen Gemini Nano, mejor redactado.
- Los hallazgos son reproducibles y probables con JUnit (reglas); el LLM solo explica.

Negativas:
- Dos caminos de código (reglas y LLM) que mantener alineados al mismo esquema.
- Gemini Nano en beta puede cambiar de API o de lista de equipos sin aviso.
- El teléfono actual de Brayan puede no estar en la lista (ver decisiones abiertas).

## Decisiones abiertas

- ¿Qué teléfono usa Brayan y los talleres objetivo? Si es S24 o serie A, Gemini Nano no aplica y LiteRT-LM con Gemma3-1B (1 GB de descarga) pasa a ser la única IA local; habría que decidir si vale esa descarga.
- ¿Se acepta subir Kotlin de 2.1.0 a 2.3 para usar ML Kit GenAI?
