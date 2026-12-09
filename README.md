# ThermoGuard OBD

Monitor de temperatura del refrigerante para Android, nativo (Kotlin + Jetpack Compose), que lee un adaptador **ELM327 Bluetooth** y avisa de comportamientos térmicos anormales antes de que aparezca el testigo del tablero.

Nació para un **Mazda 3 2013 (BL, MZR 2.0, automático)** que se sobrecalentó detenido en un trancón, que el concesionario no logró reproducir. Con los datos de la app se vio que la PCM ordena el electroventilador y, a veces, a más de 100 °C el ventilador no arranca aunque la orden siga activa; otras veces sí funciona. Es una falla intermitente entre la orden de la PCM y el ventilador, observada por el autor y todavía sin pieza identificada. Sirve para cualquier vehículo con OBD-II.

> **Aviso importante.** ThermoGuard es una herramienta de monitorización complementaria. **No certifica que el vehículo sea seguro para conducir**, no reemplaza los indicadores del vehículo ni el diagnóstico de un mecánico. Los umbrales son preventivos y configurables, **no son especificaciones oficiales del fabricante**. La app es **estrictamente de lectura**: no borra códigos, no ejecuta actuadores y no modifica la ECU.

## Pruébalo

**Estado: experimental.** Es un proyecto personal construido con ayuda de IA para investigar una falla real. Funciona en el carro del autor, pero cada vehículo y cada adaptador responden distinto.

Necesitas:
- un teléfono Android 8 o superior;
- un adaptador **ELM327 Bluetooth Classic** (los BLE no sirven);
- un carro con OBD-II (gasolina, en general de 2008 en adelante).

Pasos: instala el APK (ver [Instalación](#instalación)), empareja el adaptador ([Emparejar el ELM327](#emparejar-el-elm327)) y pulsa **Conectar**. Si no tienes adaptador, el **simulador** de Diagnóstico muestra la app completa sin carro.

**Seguridad, antes que nada:**
- No manipules la app mientras conduces: el flotante y las alertas existen para eso. Las marcas de la prueba de ruta las pone el copiloto.
- No abras el radiador ni metas las manos en el vano del motor con el carro encendido o caliente.
- Si el tablero marca temperatura alta, detente y apaga el motor. La app no reemplaza ese testigo ni a un mecánico.
- No provoques un sobrecalentamiento para probar nada. La prueba guiada se aborta sola a 100 °C.

**Cómo ayudar.** Abre un [issue](https://github.com/BryanVillaDev/thermoguard-obd/issues) con marca, modelo, año y motor del carro, el adaptador que usaste, qué funcionó y qué no, y si quieres el CSV del viaje. El CSV no lleva el VIN; revisa igual que no tenga nada que no quieras compartir. Los DID de fabricante que respondan en tu carro (Mazda PID Lab) son la evidencia más útil.

## Qué hace

- Conexión real a ELM327 por Bluetooth Classic SPP (UUID `00001101-0000-1000-8000-00805F9B34FB`) con dispositivos ya emparejados, reconexión automática con backoff exponencial (1, 2, 4, 8, 16, 30 s) y diferencia entre "Bluetooth conectado" y "ECU respondiendo".
- Inicialización `ATZ, ATE0, ATL0, ATS0, ATH0, ATSP0, 0100`, un comando a la vez esperando el prompt `>`, con timeouts, resincronización, manejo de eco, `SEARCHING...`, `NO DATA`, `STOPPED`, `UNABLE TO CONNECT`, `CAN ERROR`, `?` y respuestas parciales.
- Detección de PIDs soportados por bitmaps (`0100`, `0120`, `0140`... solo si están soportados).
- Telemetría: refrigerante (`0105`, prioridad máxima, cada 0,5 a 1 s), RPM (`010C`), velocidad (`010D`), carga (`0104`), voltaje ECU (`0142`), admisión (`010F`), aceite (`015C`, opcional) y `ATRV` como **voltaje del adaptador** (no de la ECU). Además, si el carro la entrega, la **temperatura del aceite de la caja automática (ATF)** (ver abajo). El sondeo se adapta a la latencia real del adaptador y nunca inventa valores: `NO DATA` nunca se convierte en 0 °C.
- Motor de análisis térmico (`ThermalAnalysisEngine`): actual, máxima, mínima, promedio, tendencia por regresión lineal (ventana de 45 s), tiempo sobre umbrales, diferencia ralentí vs movimiento, edad del dato, estados `WARMING_UP, STABLE, ELEVATED, WARNING, CRITICAL, SENSOR_UNAVAILABLE, CONNECTION_LOST`, histéresis de 2 °C, alerta crítica inmediata con la lectura cruda (el suavizado es solo para la gráfica), alerta por subida rápida y patrón sospechoso en ralentí.
- Alertas desde el Foreground Service (no dependen de que la app esté visible): sonido en canal de alarma, vibración, notificación de prioridad alta, alarma repetitiva y voz (TextToSpeech offline si hay motor instalado) en estado crítico, alerta de pérdida de monitorización (dato desactualizado a los 5 s, pérdida a los 10 s). Cooldown con escalada inmediata y botón para reconocer la alarma sin borrar el estado visual.
- Overlay flotante sobre Google Maps o Waze (`TYPE_APPLICATION_OVERLAY`), no enfocable, no táctil en modo conducción, arrastrable en modo configuración, con posición guardada.
- Historial de viajes en Room (muestra cada 2 s), gráfica temperatura vs tiempo, detección de calentamientos durante detenciones y exportación CSV (Sharesheet o "Guardar como").
- Lectura de códigos DTC almacenados (modo 03) y pendientes (modo 07) con descripciones locales de los códigos de refrigeración (P0115 a P0119, P0128, P0217, P0480, P0481, P0483).
- Simulador con 10 escenarios y aceleración de tiempo, marcado en panel, overlay, notificaciones e historial. Nunca se activa solo cuando falla el Bluetooth.

## Temperatura del ATF (caja automática)

No es un PID OBD-II estándar. ThermoGuard prueba al conectar el identificador `1E1C` de Mazda/Ford con modo 22 (lectura por identificador, sin escritura), primero en el módulo de la caja (TCM, cabecera `7E1`) y luego en el del motor (PCM, `7E0`), y vuelve a la cabecera funcional `7DF` en la misma operación. Solo se intenta en CAN de 11 bits. En **Diagnóstico > Sensores disponibles** aparece si respondió y qué módulo lo hizo.

En el Mazda 3 BL 2.0 automático (caja FS5A-EL) el manual de taller lista la TFT en el TCM, pero **el identificador y la fórmula `(A con signo × 256 + B) / 16` vienen de la comunidad y no están confirmados para este modelo**. Compara la lectura con un escáner (FORScan, IDS) antes de confiar en el número. El CSV guarda el ATF con 2 decimales: el valor crudo es `atf_temp_c × 16`, así se puede recalibrar sin volver a grabar.

## Tiempo en ralentí

El panel muestra la detención actual con motor encendido (velocidad ≤ 5 km/h y RPM > 300), cuánto subió el refrigerante desde que empezó y el total del viaje. El CSV trae `idle_total_s` (acumulado) e `idle_streak_s` (detención actual) en cada fila para correlacionarlos con la temperatura.

## Km recorridos

Sin GPS ni permisos de ubicación. Cada viaje suma la velocidad del PID `010D` en el tiempo (décimas de km). Si la ECU entrega el contador `0131` (km desde el último borrado de códigos, en km enteros), se lee al inicio y cada 30 s y solo sirve de piso: recupera lo recorrido durante un corte de Bluetooth. Con el motor en marcha varios módulos contestan ese contador con valores distintos; se toma siempre el mayor y se descartan los saltos imposibles (más de 250 km/h) y las bajadas. El odómetro total (`01A6`) solo existe en carros de 2019 en adelante. El panel y el indicador flotante (opción "Km del viaje") muestran los km del viaje en curso; el Historial, los de cada viaje y el total; el CSV trae `distance_km` acumulado en cada fila.

## Monitoreo eléctrico

`ElectricalMonitoringEngine` (en `core/electrical`) vigila el voltaje con dos fuentes que nunca se mezclan: el PID `0142` de la ECU, si el bitmap lo anuncia, y `ATRV`, el voltaje que mide el adaptador en su pin 16. Cada una se consulta por separado, cada 5 s, por la misma cola serializada del ELM327. Los umbrales son preventivos y configurables en `ElectricalConfig`; no son especificaciones de Mazda.

- **Lecturas independientes.** Cada consulta es una muestra con su número (`voltage_sample_id`), su respuesta original, su valor y su hora. Las filas del CSV (cada 2 s) solo la citan, con su antigüedad (`voltage_age_ms`). Una muestra repetida en varias filas cuenta una sola vez.
- **ATRV estricto.** Solo vale una línea con el formato del ELM327 (`12.6V`) entre 6 y 30 V. Basura, otras unidades, respuestas truncadas o corridas cuentan como error de comunicación, nunca como 0 V.
- **Nada se descarta.** Un pico de 16,3 V queda en el panel, el CSV y el evento, venga de la ECU o de ATRV.
- **La ECU manda.** Con `0142` disponible y reciente, la ECU es la fuente prioritaria: `voltage_v` es la suya y ella decide las alertas. ATRV sigue midiéndose aparte y nunca se mezcla.
- **Sobretensión.** Una lectura de más de 15 V da un aviso preventivo "sin confirmar". Se distinguen tres casos:
  - **Confirmada:** las dos fuentes sobre 15 V a la vez (advertencia). Si la ECU suma tres lecturas seguidas de 15,5 V o más, pasa a crítica.
  - **No corroborada:** dos lecturas seguidas de una sola fuente que la otra no acompaña. Es advertencia si viene de la ECU o si no hay ECU para contrastar, y aviso si es el ATRV con la ECU normal. Siempre pide verificar con multímetro.
  - **Picos repetidos:** tres picos aislados en 10 min.
- **Desfase sistemático.** Si en 6 pares seguidos el ATRV se aparta de la ECU siempre en lo mismo (más de 0,5 V, con dispersión de 0,15 V o menos), se registra una vez como "desfase sistemático". Desde ahí, un ATRV que sigue a la ECU con ese desfase no dispara alertas propias. Solo avisa si, aun descontando el desfase, pasa de 15 V, o si se aparta de él. **Ningún valor se corrige**: el CSV guarda lo que contestó el adaptador. Calibrar exige comparar antes con un multímetro en la batería.
  - Viaje real del 5 de diciembre: el ATRV marcó una mediana de +2,19 V sobre la ECU (16,1 frente a 13,9 V), también con el motor apagado (14,6 frente a 12,34 V).
  - Antes salían 706 filas `OVERVOLTAGE_CRITICAL`. Ahora quedan tres avisos en los primeros 30 s y luego `SENSOR_OFFSET`.
- **Voltaje bajo.** Dos lecturas seguidas bajo 12,5 V con el motor encendido, o bajo 11,5 V con el motor apagado. Durante el arranque, y los 10 s siguientes, la caída es normal y no cuenta. El estado del motor sale de las RPM y, sin ellas, del contexto de `ThermalIntelligence`.
- **Discrepancia.** ECU y ATRV se comparan solo con muestras nuevas tomadas con menos de 3 s de diferencia. Tres pares seguidos con más de 0,5 V de diferencia son una discrepancia entre sensores, no una falla eléctrica. Con un desfase reconocido, cuenta apartarse 0,4 V de ese desfase.
- **Caída en ralentí.** Con el motor encendido y a 5 km/h o menos, dos lecturas seguidas 0,3 V bajo la mediana de los últimos 90 s quedan como `IDLE_VOLTAGE_DROP`. Usa la ECU, o el ATRV si no hay ECU. Es informativa: no alerta ni notifica.
  - Al cerrar una recuperación térmica, las caídas ocurridas desde 30 s antes del pico se registran juntas en el evento `VOLTAGE_DROP_RECOVERY`, como coincidencia en el tiempo y sin atribuirlas al electroventilador.
  - Viaje real a las 15:29: a 0-3 km/h y 103 °C, las dos fuentes bajaron juntas (ECU de 13,7 a 12,0 V). La carga subió de 40 a 55 % y el refrigerante bajó a 99 °C.
- **Tres categorías.** Cada evento es una anomalía eléctrica sospechada, una discrepancia entre sensores o un error de comunicación. Guarda el contexto: estado del motor, RPM, velocidad y refrigerante. La orden del electroventilador no se puede leer, así que una caída de voltaje nunca se le atribuye.

Cada evento es inmutable y se guarda en la tabla `electrical_events` (Room v7, la migración solo agrega). La notificación, la tarjeta del panel y el Historial muestran ese mismo evento con su número. Las filas del CSV grabadas mientras sigue vigente lo citan en `electrical_event_id`. El detalle de cada viaje trae una gráfica con las dos fuentes, sus lecturas reales y los eventos como marcadores, por capas. Las gráficas de refrigerante y voltaje comparten el eje de tiempo de la sesión. Las dos muestran las recuperaciones térmicas como franjas, y la de refrigerante marca arriba los eventos eléctricos.

El CSV agrega al final: `voltage_atrv_raw`, `voltage_atrv_v`, `voltage_atrv_timestamp`, `voltage_ecu_v`, `voltage_ecu_timestamp`, `voltage_delta_v` (ECU menos ATRV), `voltage_source`, `voltage_age_ms`, `voltage_sample_id` y `electrical_event_id`. `voltage_v` sigue en su lugar: es la ECU si está fresca y si no ATRV, y `voltage_source` dice cuál.

**Cambio de significado de `voltage_flag`.** Hasta la v6 era la calidad de una sola fuente (`OK`, `ISOLATED_GLITCH`, `INTERMITTENT`, `SUSTAINED`) y los picos de ATRV no lo cambiaban si había `0142`. Desde la v7 combina las dos fuentes, su discrepancia y la comunicación. Sus valores, por prioridad, son:
- `OVERVOLTAGE_CRITICAL` y `OVERVOLTAGE` (confirmadas por ambas fuentes);
- `LOW_VOLTAGE` y `OVERVOLTAGE_UNCORROBORATED`;
- `HIGH_INTERMITTENT` y `HIGH_ISOLATED`;
- `IDLE_VOLTAGE_DROP`;
- `SENSOR_DISCREPANCY` y `SENSOR_OFFSET`;
- `LOW_ISOLATED`;
- `COMM_ERROR`, `OK` y `NO_DATA`. Los viajes viejos conservan los valores anteriores.

**Pendiente.** Si dos módulos contestan `0142` con escalas distintas (ya pasó con `0131`), con `ATH0` no se ve cuál habló. La respuesta original de cada lectura queda en el evento: si trae dos líneas, contestaron dos módulos. Confirmarlo exige `ATH1`, que cambia el formato de todas las respuestas, así que no se usa. Tampoco se calibra el adaptador (`ATCV`).

## Análisis térmico (contexto, recuperaciones y electroventilador)

Es un motor estadístico determinista y explicable, sin aprendizaje automático. Todos los parámetros son valores iniciales configurables en `ThermalIntelConfig`; ninguno es una especificación de Mazda.

- **Contexto de conducción** (`DrivingContextEngine`). Clasifica el momento con velocidad, RPM, carga, refrigerante y su historial reciente. Usa ventanas de tiempo e histéresis: un contexto nuevo debe sostenerse 8 s, salvo motor apagado o sin datos. No deduce pendientes solo por RPM o carga: "carga alta" no afirma que sea una subida. Los contextos posibles son:
  - motor apagado;
  - calentando;
  - detenido en ralentí;
  - tráfico lento o con paradas (también si en 45 s la velocidad no pasa de 15 km/h, para no llamar "normal" al avance a paso de tráfico);
  - carga baja, normal o carga alta;
  - recuperación en movimiento;
  - sin datos.
- **Recuperaciones térmicas** (`ThermalRecoveryEngine`). Cada bajada de al menos 3 °C desde un pico de 85 °C o más queda como evento. Registra:
  - temperatura inicial, pico y mínimo;
  - duración y velocidad de enfriamiento;
  - velocidad, RPM y carga promedio;
  - variación de carga;
  - contexto y calidad de las muestras.

  Se clasifica en movimiento, probable ventilador en ralentí, a baja velocidad (`LOW_SPEED_THERMAL_RECOVERY`, sin pasar de 5 km/h ni cumplir los criterios del ventilador), mixta o indeterminada. Una bajada de temperatura por sí sola nunca se atribuye al ventilador. Si la conexión se corta 20 s o más después del mínimo, el descenso ya estaba completo: se clasifica igual, con calidad parcial, y no alimenta el aprendizaje.
- **Ciclo probable del electroventilador** (`FanCycleInferenceEngine`). Exige todo lo siguiente:
  - motor encendido y 0 km/h;
  - al menos 30 s detenido antes del pico;
  - RPM y carga estables;
  - pico de más de 90 °C;
  - descenso de al menos 3 °C sostenido 20 s, sin moverse y sin huecos en la telemetría.

  Si el auto arranca, cambia la carga, se apaga el motor o se pierde la conexión, el ciclo se invalida. El nivel de evidencia (insuficiente, baja, moderada o alta) no es una probabilidad. Un ciclo nunca se marca como confirmado.
- **Anomalía en ralentí** (`IdleThermalAnomalyDetector`). Se activa con el auto detenido, 100 °C o más y una tendencia robusta de más de 2 °C/min sostenida 30 s. También si pasa 60 s sin recuperarse por encima de 103 °C (o del pico habitual aprendido más 2 °C, si es menor). Muestra "Incremento térmico sostenido en ralentí. Posible anomalía de refrigeración". No espera a que se complete un ciclo y no diagnostica el ventilador.
- **Predicción** (`ThermalPredictor`). Calcula la pendiente de Theil-Sen en los últimos 60 s y la proyecta a 30 y 60 s, con el tiempo estimado hasta 105 y 110 °C. Solo se muestra con una subida sostenida y un contexto, una velocidad y una carga estables. Es una estimación: no reemplaza las alertas por temperatura real.
- **Perfil aprendido** (`VehicleThermalProfile`, en Room). Guarda mediana, P10, P50, P90, P95 y MAD de:
  - la temperatura por contexto, en bloques de 60 s limpios;
  - la subida en ralentí;
  - los picos y valles de los ciclos probables;
  - la duración y velocidad de las recuperaciones.

  La referencia del ventilador aparece con 5 ciclos válidos repartidos en 3 sesiones; antes dice "Aprendiendo comportamiento térmico". No aprende de simulaciones, motor apagado, desconexiones, anomalías, eventos críticos ni ciclos fuera de lo normal. Nunca sube umbrales ni normaliza temperaturas peligrosas.
- **Seguridad.** Elevada de 101 a 104 °C, advertencia de 105 a 109 °C y crítica desde 110 °C, todo configurable. Las alertas salen de la temperatura real sin suavizar y no dependen del contexto: subir una montaña no baja la gravedad.
- **PID de fabricante.** En Diagnóstico se listan los del Mazda 3 BL. El sondeo normal lee el ATF (DID 1E1C, fórmula sin verificar) y, si la PCM respondió en esta conexión, la demanda del electroventilador (03B9) y el compresor del A/C (099B) (ver "Electroventilador y A/C en el tablero"). Los relés del ventilador, `ALTT V`, `ALTF`, el interruptor del A/C y el testigo de carga son candidatos del Mazda PID Lab (abajo); `VPWR` sigue sin DID verificable (su equivalente estándar es 0142). Las fuentes están en `ManufacturerPids.kt` y `MazdaLabCatalog`.

El CSV agrega estas columnas: `driving_context`, `engine_running`, `idle_duration_s`, `thermal_trend_30s`, `thermal_trend_60s`, `thermal_recovery_type`, `fan_cycle_inferred`, `fan_inference_evidence`, `fan_requested_duty_pct` (demanda de la PCM, 03B9, valor original sin tope; vacía si la PCM no respondió), `predicted_temp_60s` y `thermal_anomaly`. La tabla `thermal_events` guarda cada recuperación y cada anomalía con su inicio y su fin. El Historial compara los viajes por contexto. Los eventos separan "motor apagado con el vehículo detenido" de "pérdida inesperada de comunicación con el motor encendido".

## Electroventilador y A/C en el tablero (experimental)

Debajo del instrumento principal, una tarjeta muestra la **demanda de la PCM al electroventilador** (DID `03B9`, 7E0 a 7E8, `uint16BE × 40 / 13107`, OBDb `MAZDA3_COOLING_FAN_DUTY`). Es la orden electrónica de la PCM, **no las RPM del ventilador**, y no está validada en este vehículo.

- **Sondeo.** Se prueba una vez al conectar. Si responde positivo entra al mismo `PollingScheduler` (cada ~2,5 s), con `Elm327Client.readDid`, igual que el ATF: una sola cola serializada. Las lecturas de tres comandos (cabecera física) solo empiezan justo después de leer el refrigerante, nunca cuando está por vencer. Con 3 fallos seguidos (NO DATA, negativa o trama inválida) sale del sondeo en esa conexión y la tarjeta dice "Sin lectura de la PCM"; se puede reintentar desde el laboratorio.
- **Validación de la trama.** Con `ATH0` no se ve qué módulo contesta, así que se exige el eco exacto `62 03 B9` y la longitud esperada. Varias tramas, otro DID u otra longitud no son un valor: nunca se convierten en 0.
- **Estados.** Turquesa con demanda (las aspas giran proporcional al duty, con transición de ~600 ms), gris con 0 % válido (aspas quietas), amarillo con el dato de más de 10 s, y "Desconocido" con aro punteado si se pierde la comunicación o el dato pasa de 30 s. Nunca dice "apagado". Más de 100 % se muestra tal cual con "fuera de rango, requiere validación"; solo el giro se limita a 100 %. Con la animación del sistema desactivada no gira. Solo pide frames mientras hay demanda y la pantalla está visible.
- **Fila inferior.** Tiempo con demanda mayor que 0 en la sesión y máximo de la sesión.
- **Compresor del A/C.** DID `099B` (OBDb `MAZDA3_AC_STATE`, "A/C compressor, state"): estado del compresor, no la solicitud del climatizador. Entra al sondeo (~3 s) solo si respondió positivo en esta conexión. Copo azul "Compresor activo", gris "Compresor inactivo" o "?" "Sin lectura".
- **Memoria por calibración.** Los DID que respondieron se guardan con la CALID de la PCM (`0904`, p. ej. `LFKGE0000LFXA050`): al reconectar el mismo carro se sondean sin pasar por el laboratorio. Otra CALID no hereda nada.
- **Flotante.** "Electroventilador (demanda PCM)" y "Compresor A/C" en el grupo "Experimental" (no vienen activados): fila con ventilador mini animado o copo, valor y etiqueta corta.
- **CSV.** `fan_requested_duty_pct` y, al final, `fan_duty_raw_hex`, `fan_duty_age_ms`, `ac_state`, `ac_state_raw_hex`, `gen_v_pcm`, `gen_fc_pct` y `correlation_event_id` (Room v8). Ningún valor experimental dispara alarmas ni cambia el estado térmico.

### Coincidencias eléctricas (sin causalidad)

`CorrelationDetector` (en `core/correlation`) cruza en el tiempo: subida de la demanda del ventilador (de 0 a más de 0, o 20 puntos o más), compresor activo o inactivo, GEN_FC que sube 15 puntos o más en 10 s, la caída de voltaje en ralentí del monitor eléctrico (`IDLE_VOLTAGE_DROP`, sin recalcularla), la vuelta a menos de 0,15 V de su línea base y los cierres de recuperación térmica. Las señales que caen dentro de 30 s desde la primera se agrupan con un `correlation_event_id` y el texto dice "ocurrieron juntos": nunca atribuye una relación. Se ven en el historial (eventos y rombos en la gráfica eléctrica) y se exportan en el CSV y en el JSON del laboratorio (`correlation_events`, con hora, valores, tramas y estado de validación: NO VALIDADO salvo validación manual).

## Mazda PID Lab (experimental)

En Diagnóstico, "Abrir Mazda PID Lab". Sirve para comprobar, con el vehículo estacionado, si este Mazda contesta a identificadores de fabricante publicados para otros Mazda 3, y juntar evidencia para validarlos a mano. **Ningún parámetro está validado en este vehículo**: una respuesta positiva solo dice que el módulo contesta al identificador, no qué significa ni si la fórmula es correcta, y `NO DATA` no prueba que no exista.

- **Identificar ECU**: `ATI`, `ATDP`, `ATDPN`, y con cabeceras visibles (`ATH1`) `0100` (qué IDs CAN responden: 7E8, 7E9...), `0904` (calibración), `0906` (CVN) y `090A` (nombre de ECU). Guarda la respuesta original y la decodificada. El VIN no se pide.
- **Comprobación de direccionamiento**: si el TCM (7E9) respondió, envía `221E1C` con cabecera 7E0. Si lo contesta 7E9, el adaptador no respeta `ATSH` (todo sale en funcional 7DF y la PCM calla los NRC): queda `physical_addressing_honored=false` en la identificación y el JSON, y la pantalla avisa que un NO DATA puede ser un rechazo silencioso. Así pasó con el ELM327 v2.1 clon del BL (5-dic-2026).
- **Candidatos A/C**: 099B (estado del compresor), 1101 bix 7 (relé del A/C), 0393 (presión del compresor), 0604 (presión del refrigerante), 9800 (voltaje del sensor de presión) y 03E5 (señal de carga del A/C), con icono de copo, fuente OBDb, filtro de años y evidencia de las pruebas 2011 a 2013. La UI y el JSON separan el estado del compresor, la solicitud del climatizador (1104, `AC_REQ_SW`, que OBDb nombra "interruptor de presión") y la observación manual (marcadores). 1104 ya dio NO DATA en este carro: queda solo para el descubrimiento, nunca en el sondeo ni en la prueba guiada.
- **Prueba guiada "Validación A/C y ventilador"**: con velocidad 0, motor en marcha (más de 400 RPM), sin advertencia térmica, comunicación viva y las casillas "Caja en P" y "Freno de estacionamiento aplicado". El usuario marca "A/C apagado", "A/C encendido" y "Desempañado" (60 s sugeridos, con cuenta) y maneja el climatizador con sus manos: la app nunca ejecuta actuadores. Registra en ciclo AC_STATE, FAN_DUTY, GEN_V, GEN_FC y TFT (solo los que ya respondieron, una consulta por segundo como máximo, el refrigerante primero) junto con refrigerante, 0142, ATRV, RPM y carga, cada uno con su hora y la trama original. Muestra las transiciones con las fases sombreadas y una tabla por fase (media, mínimo y máximo). Se suspende como el descubrimiento. No provoque un sobrecalentamiento para esta prueba.
- **Validar candidatos Mazda**: consulta una vez cada candidato del catálogo, uno por segundo, intercalado con el sondeo normal justo después de cada lectura del refrigerante. Solo usa cabeceras físicas (7E0 PCM, 7E1 TCM) en CAN de 11 bits y hacia un módulo que se vio responder. Cada consulta restaura `ATH0` y la cabecera 7DF (try/finally en `Elm327Client.experimental`). Un reintento como máximo, solo ante timeout o error del adaptador.
- **Estados**: `NOT_TESTED`, `POSITIVE_RESPONSE`, `NEGATIVE_RESPONSE` (con su NRC, p. ej. 0x31 requestOutOfRange), `NO_DATA`, `TIMEOUT`, `ADAPTER_ERROR`, `INVALID_PAYLOAD`, `CANDIDATE_DECODED` y `VEHICLE_VALIDATED`. Este último solo lo pone el usuario, a mano y con una nota (multímetro, FORScan).
- **En vivo**: los candidatos que respondieron se monitorean (uno cada 2 s como máximo) en gráficas sincronizadas con refrigerante, RPM, velocidad, carga, ECU 0142 y ATRV, con marcadores manuales (ventilador y A/C encendidos o apagados, multímetro, observación del mecánico) que solo se guardan estacionado. FAN_DUTY es la orden de la PCM, no las RPM físicas del ventilador.
- **Seguridad**: lista cerrada en `Elm327Client.isReadOnly` (lectura del catálogo y los AT necesarios; nada de 0x10, 0x11, 0x14, 0x27, 0x2E, 0x2F, 0x31, 0x34-0x37, 0x3D, modo 04 ni `ATCV`; sin barridos de DID). Solo corre con velocidad 0 reciente, ECU respondiendo y sin advertencia térmica (umbrales de `ThermalConfig`); se suspende en cuanto falla alguna.
- **Exportar evidencia JSON** (botón principal de exportación; "Exportar también en CSV" debajo): CSV (`timestamp, adapter_id, protocol, ecu_calibration, request_header, response_header, command, raw_response, payload_hex, decoded_candidate_value, candidate_formula, validation_status, coolant_temp_c, rpm, speed_kmh, engine_load_pct, voltage_ecu_v, voltage_atrv_v, manual_observation`) y JSON (catálogo con fórmulas, fuentes y rol A/C, identificación con `physical_addressing_honored`, todas las respuestas y errores, marcadores, `ac_evidence`, `guided_tests` y `correlation_events`). Vacío = sin dato. Todo VIN escrito a mano se enmascara. El laboratorio vive en memoria: si no se exporta, se pierde al cerrar la app.

Fuente de los candidatos: [OBDb Mazda-3](https://github.com/OBDb/Mazda-3) (CC BY-SA 4.0), `signalsets/v3/default.json` del commit `17b81f1`, con el enlace a la línea de cada definición en `MazdaLabCatalog`. Varios están filtrados en OBDb a otras generaciones (03B9 desde 2019; 0393 y 9800 desde 2014; 1101, 1103, 1104 y 0968 hasta 2009) y se marcan así en la pantalla. OBDb pide que quien publique un producto con sus datos los contacte antes (support@clutch.engineering).

## Lo que OBD-II genérico no puede decir

No es posible conocer por OBD-II genérico las RPM reales del electroventilador, la presión ni el nivel del aceite ni el nivel del refrigerante. La app no los muestra ni los estima. Tampoco diagnostica que el electroventilador esté dañado: solo señala patrones compatibles con un problema de refrigeración.

## Instalación

1. Descarga el APK de la última versión en [Releases](https://github.com/BryanVillaDev/thermoguard-obd/releases) o compílalo (abajo). Es un APK de depuración, sin firma de tienda: Android te va a advertir al instalarlo.
2. En el teléfono permite "Instalar apps desconocidas" para el navegador o el gestor de archivos que uses.
3. Abre el APK e instala.

### Compilar

Requisitos: JDK 17 y Android SDK (plataforma 35).

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.

Para un APK release firmado crea `keystore.properties` en la raíz (no se versiona) con `storeFile`, `storePassword`, `keyAlias` y `keyPassword`, y ejecuta `./gradlew assembleRelease`. Sin ese archivo el release queda sin firmar.

## Emparejar el ELM327

1. Conecta el adaptador al puerto OBD-II (en el Mazda 3 BL está bajo el tablero, a la izquierda de la columna de dirección).
2. Pon el contacto en ON o arranca el motor.
3. En Android: **Ajustes > Conexiones > Bluetooth**, busca el adaptador (suele llamarse `OBDII`, `OBD2`, `V-LINK` o `ELM327`) y vincúlalo. El PIN suele ser `1234` o `0000`.
4. En ThermoGuard abre **Conexión**, concede el permiso de Bluetooth, elige el adaptador y pulsa **Conectar**.

Solo se admiten adaptadores **Bluetooth Classic (SPP)**. Los adaptadores BLE (Bluetooth Low Energy) no aparecen como dispositivos SPP y no son compatibles con esta versión.

## Permisos

| Permiso | Para qué |
|---|---|
| `BLUETOOTH_CONNECT` (Android 12+), `BLUETOOTH` y `BLUETOOTH_ADMIN` (hasta Android 11) | Conectarse al ELM327 ya emparejado. No se hace descubrimiento, por eso no se pide `BLUETOOTH_SCAN`. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Seguir monitorizando con la app minimizada, con Waze o Maps abiertos o con la pantalla bloqueada. |
| `CHANGE_NETWORK_STATE` | Permiso normal que Android exige para el tipo de servicio `connectedDevice` cuando se usa el simulador sin Bluetooth. |
| `POST_NOTIFICATIONS` (Android 13+) | Notificación persistente y alertas. |
| `SYSTEM_ALERT_WINDOW` | Overlay flotante sobre otras apps. Si se revoca, la monitorización sigue por servicio y notificaciones. |
| `WAKE_LOCK` | Mantener el sondeo con la pantalla apagada mientras se monitoriza; se libera al detener. |
| `VIBRATE` | Vibración de alertas. |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `FOREGROUND_SERVICE_LOCATION` | Solo en la prueba de ruta y solo si lo activas: velocidad, altitud y pendiente por GPS en el CSV. La ubicación no sale del teléfono salvo que compartas el CSV. |
| `RECORD_AUDIO`, `FOREGROUND_SERVICE_MICROPHONE` | Solo al pedir una nota de voz o una captura acústica del ventilador (10 s). No se guarda audio: solo el texto dictado o el espectro. |

## Batería en Samsung (importante)

One UI puede suspender apps en segundo plano. Para que el monitor no se detenga:

1. **Ajustes > Aplicaciones > ThermoGuard OBD > Batería > Sin restricciones.**
2. **Ajustes > Batería > Límites de uso en segundo plano**: quita ThermoGuard de "Aplicaciones en suspensión" y "Aplicaciones en suspensión profunda", y agrégala a "Aplicaciones que nunca se suspenden".
3. No cierres la app desde "Cerrar todo" de recientes mientras conduces.

Aun así, Android puede detener la app (cierre forzado, ahorro extremo de batería, reinicio del sistema). La monitorización **no está garantizada de forma permanente**.

## Inicio automático

Un ELM327 Bluetooth clásico nunca se conecta solo al teléfono, así que no sirve como disparador. Lo que sí se conecta solo al encender el carro es su Bluetooth de audio (receptor del encendedor, radio o manos libres). Cuando ese dispositivo se conecta, ThermoGuard arranca la monitorización del adaptador OBD guardado y, si lo eliges, abre el panel. Al desconectarse, espera 2 minutos (las caídas breves del receptor no cortan el viaje) y cierra la sesión.

Configuración (una sola vez): en la tarjeta "Inicio automático" activa la opción, elige el dispositivo del carro y toca "Vincular como dispositivo acompañante" con el carro encendido y la ubicación del teléfono activa. Esa asociación es la que permite a Android 12+ iniciar el servicio en segundo plano. Sin ella solo aparece una notificación "Carro detectado: toca para iniciar ThermoGuard".

Límites: no funciona tras "Forzar detención" hasta volver a abrir la app; requiere los ajustes de batería de Samsung de la sección anterior; si Android bloquea abrir el panel, la monitorización arranca igual y queda en la notificación.

## Parada automática

En sesiones reales, la monitorización se detiene sola, cierra el viaje en Historial y deja una notificación "Monitoreo detenido" con el motivo:

- **Bluetooth del teléfono apagado:** se detiene en cuanto el reintento lo detecta (1 a 2 s). No sigue reintentando.
- **Vehículo apagado:** 5 minutos sin motor en marcha. El puerto OBD tiene corriente aunque el carro esté apagado, así que el adaptador puede seguir enlazado. Por eso la señal es el motor: RPM ≥ 300, o refrigerante si la ECU no da RPM. Cuentan igual el contacto en ON sin arrancar, la ECU que no contesta y el adaptador desconectado. Un semáforo o un trancón no la disparan, porque en ralentí el motor sigue en marcha.

Un corte de Bluetooth de más de 5 minutos con el carro andando también cierra el viaje. Con el inicio automático configurado, el siguiente encendido abre uno nuevo. El simulador nunca se detiene solo.

## Uso

- **Panel**: medidor semicircular, temperatura actual, estado, máxima de la sesión, tendencia, RPM, velocidad, voltaje, carga, ATF, ralentí, km del viaje, gráfica de 5 minutos, edad del dato y botón del overlay.
- **Modo conducción**: solo temperatura, estado y tendencia en grande. No requiere interacción con el vehículo en movimiento.
- **Overlay**: actívalo desde el panel. Para moverlo, activa "Modo configuración" en Ajustes, arrástralo y vuelve a modo conducción (no táctil).
- **Ajustes**: umbrales, sonido, vibración, voz, botones de prueba, pantalla encendida e instrucciones de batería.
- **CSV**: en Historial, abre un viaje y usa "Compartir CSV" o "Guardar CSV". Columnas: `timestamp, coolant_temp_c, rpm, speed_kmh, engine_load_pct, voltage_v, thermal_trend_c_min, thermal_state, data_quality, atf_temp_c, idle_total_s, idle_streak_s, distance_km, voltage_flag` (vacío = sin dato).

## Prueba de ruta (experimental)

En Diagnóstico, "Prueba de ruta", y en la página 2 del flotante (desliza a la izquierda). Sirve para dejar en el CSV lo que el OBD no ve:
- **Marcas** de estado (A/C, marcha, luces) y de evento (ventilador girando o quieto, testigo de temperatura, A/C sin enfriar, olor o vapor, pare en tráfico, subida fuerte, nota de voz), con deshacer de 30 s.
- **Ráfaga**: ante una transición (ventilador, A/C, salto de temperatura) sube el ritmo de muestreo unos segundos y guarda `burst_<n>.csv` con los 10 s previos. El refrigerante nunca pasa más de 3 s sin leerse.
- **Prueba guiada del ventilador con A/C**: con el carro detenido en P, compara el calentamiento sin y con A/C y da un veredicto con su evidencia (`guided_<hora>.txt`). Se aborta a 100 °C.
- **Firma acústica** del ventilador con el micrófono, **GPS e inclinación** del teléfono y **fotos de DTC** (modos 03, 07 y 0A, y freeze frame) al inicio y al final.

Los archivos de la ruta se comparten junto con el CSV desde el Historial. Esta sección todavía no se ha probado en un carro.

## Arquitectura

Un solo módulo, MVVM con repositorios, sin Hilt.

```
app/src/main/java/com/thermoguard/obd/
  core/bluetooth   BluetoothObdTransport (SPP)
  core/obd         ObdTransport, Elm327Client, Elm327Parser, PidDecoder, SupportedPids, DtcDecoder
  core/telemetry   Sample, TelemetrySnapshot, PollingScheduler
  core/thermal     ThermalAnalysisEngine, ThermalConfig
  core/alerts      AlertPolicy (cooldown, escalada, reconocimiento)
  alerts           AlertNotifier (sonido, vibración, voz), Notifications
  data             Room (sesiones, muestras, eventos), DataStore, repositorios, CSV
  service          MonitoringService (Foreground Service, dueño de todo el monitoreo)
  overlay          FloatingTemperatureOverlay
  simulation       SimulatedVehicle, MockObdTransport
  core/obd/lab     Mazda PID Lab: catálogo OBDb, parser ISO-TP, estados, seguridad y exportación (sin Android)
  ui               dashboard, connection, history, diagnostics, lab, settings, theme
```

El servicio es el dueño de la conexión, el sondeo, el motor térmico, las alertas, el registro y el overlay. La Activity solo observa un `StateFlow`.

## Estado de las pruebas

Las pruebas unitarias cubren el parsing ELM327, la decodificación de PIDs, los bitmaps de PIDs soportados, la tendencia, los estados térmicos, la histéresis, la escalada de alertas, los datos obsoletos, el backoff de reconexión y la priorización del sondeo. El flujo completo se probó con el simulador en un emulador Android 15: arranque del servicio, panel, alerta crítica con la app minimizada, reconocimiento de alarma, desconexión y reconexión automática, datos desactualizados (indicador en gris y alerta de pérdida a los 10 s), overlay sobre otras apps, historial y exportación CSV. El monitoreo de temperatura, voltaje y los DID 03B9 y 099B se han usado en viajes reales con el Mazda 3 BL 2013 y un ELM327 v2.1 clon. La prueba de ruta, la ráfaga, la prueba guiada y los sensores del teléfono solo se han probado con el simulador y con tramas grabadas. Con otros carros y adaptadores no hay pruebas: repórtalo en un issue si lo pruebas.

## Créditos

- [OBDb](https://github.com/OBDb), en particular [OBDb/Mazda-3](https://github.com/OBDb/Mazda-3): los identificadores y fórmulas de fabricante del Mazda PID Lab, el electroventilador y el A/C salen de su base, con licencia [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Cada candidato enlaza a su línea de origen en `MazdaLabCatalog`.
- Construido con ayuda de [Claude Code](https://claude.com/claude-code).

## Licencia

El código es MIT. Ver [LICENSE](LICENSE). Los datos tomados de OBDb (catálogo de DID y fórmulas en `core/obd/lab` y `ManufacturerPids.kt`) siguen bajo CC BY-SA 4.0: si los reutilizas, da crédito a OBDb y compártelos con la misma licencia.
