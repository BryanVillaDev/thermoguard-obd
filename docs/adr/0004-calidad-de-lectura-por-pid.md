# 0004. Calidad de lectura generalizada por PID

- Estado: propuesto
- Fecha: 2026-12-05
- Decisores: Brayan Villalobos
- Relacionados: [0001](0001-contrato-de-datos-para-ia.md), [0007](0007-adaptadores-y-protocolos.md), [spec de talleres](../specs/scanner-talleres-prueba-de-ruta.md)

## Contexto y problema

Hoy la calidad del dato es binaria y solo para el refrigerante:

- `PidDecoder.decode` devuelve `null` si faltan bytes y el ATF se descarta fuera de -40 a 160 °C. Una lectura decodificable pero absurda pasa tal cual.
- `Sample.quality` (`GOOD`, `STALE`, `NO_DATA`, `ERROR`) y la columna `data_quality` del CSV miden frescura, no plausibilidad.
- `TripDistance` ya tiene una regla ad hoc de plausibilidad: descarta pasos del contador `0131` que bajan o que implican más de 250 km/h.

En paralelo (otra sesión) se implementa la clasificación del voltaje: columna CSV `voltage_flag` con `OK`, `ISOLATED_GLITCH` (un valor fuera de rango que no se repite: mala lectura, se descarta), `INTERMITTENT` (lecturas aisladas que se repiten varias veces en una ventana de minutos) y `SUSTAINED` (varias lecturas seguidas fuera de rango: condición real), más los eventos `VOLTAGE_INTERMITTENT` y `VOLTAGE_SUSTAINED`. El caso que la motivó: picos aislados de 16,4 V en el Mazda 3.

Los clones ELM327 producen lecturas espurias en cualquier PID (respuestas corridas, bytes perdidos, otro módulo contestando, como pasó con `0131`). El escáner para talleres ([spec](../specs/scanner-talleres-prueba-de-ruta.md)) registrará muchos más PID (trims, O2, MAF, MAP). La IA ([0001](0001-contrato-de-datos-para-ia.md)) necesita distinguir "mala lectura" de "condición real" para no alarmar por un pico.

## Factores de decisión

- Un solo algoritmo, probado con JUnit, parametrizado por métrica.
- Nunca inventar ni corregir valores: una lectura descartada queda como ausente para el análisis, igual que `NO DATA`.
- Compatible con lo que ya implementa la sesión del voltaje (mismos nombres de valores y eventos).
- Barato: corre en el bucle de sondeo de `MonitoringService` sin asignaciones por muestra.

## Opciones consideradas

1. Mantener reglas ad hoc por métrica (como `TripDistance` y el voltaje).
2. Clasificador genérico de tres niveles (aislada, intermitente, sostenida) con una tabla de rangos por métrica (elegida).
3. Filtros estadísticos (mediana móvil, Hampel). Suavizan y ocultan picos reales cortos, justo lo que un técnico quiere ver; además el motor térmico ya decidió no suavizar para alertar (README: "el suavizado es solo para la gráfica").

## Decisión

Opción 2: un `ReadingQualityClassifier` por métrica, que generaliza la lógica del voltaje.

### Qué es "fuera de rango"

Cada métrica tiene dos niveles:

1. **Rango decodificable** (lo que permite la fórmula OBD-II). Fuera de él la lectura es un error de decodificación: se trata como sin dato (`null`), igual que hoy, y no entra al clasificador.
2. **Rango plausible de operación** y **salto máximo** entre lecturas. Una lectura fuera del rango plausible, o que salta más de lo físicamente posible desde la anterior válida, es "fuera de rango" para el clasificador.

### Estados

| Flag | Condición (parámetros por métrica) | Qué pasa con el valor |
|---|---|---|
| `OK` | Dentro del rango plausible y sin salto imposible. | Se usa. |
| `ISOLATED_GLITCH` | Una lectura fuera de rango y la siguiente vuelve a `OK`. | Se guarda en Room para auditoría, pero no entra al motor térmico, alertas, máximos, promedios ni al resumen de la IA. |
| `INTERMITTENT` | Al menos `N_int` lecturas aisladas en una ventana de `W` minutos. | Cada lectura sigue descartada, pero el patrón genera el evento `<MÉTRICA>_INTERMITTENT` (una vez por ventana). Puede indicar un conector flojo, masa o el propio adaptador. |
| `SUSTAINED` | `N_sus` lecturas fuera de rango seguidas. | Se usa: es una condición real. Evento `<MÉTRICA>_SUSTAINED` al entrar y al salir. Las lecturas previas de la racha se reclasifican de `ISOLATED_GLITCH` a `SUSTAINED`. |

Consecuencia del diseño: confirmar un `ISOLATED_GLITCH` exige ver la lectura siguiente. El flag de una lectura se resuelve con una lectura de retraso (unos 5 s para el voltaje, 0,75 a 1 s para el refrigerante). Las **alertas críticas del refrigerante no esperan**: `ThermalAnalysisEngine` sigue alertando con la lectura cruda como hoy, porque una falsa alarma cuesta menos que una alarma tardía. El clasificador solo afecta al registro, al análisis y a la IA.

### Rangos por métrica (propuesta)

Los rangos decodificables salen de las fórmulas SAE J1979 (fuente secundaria: [OBD-II PIDs, Wikipedia](https://en.wikipedia.org/wiki/OBD-II_PIDs); la norma no es de libre acceso). Los rangos plausibles y los saltos son **propuestas de este ADR, no datos del fabricante**, configurables como `ThermalConfig`, y hay que ajustarlos con viajes reales.

| Métrica (PID) | Decodificable | Plausible de operación | Salto máximo | `N_sus` | `N_int` en `W` |
|---|---|---|---|---|---|
| Voltaje ECU (`0142`) y adaptador (`ATRV`) | 0 a 65,5 V | Según la implementación en curso de `voltage_flag` (se adopta tal cual) | idem | idem | idem |
| Refrigerante (`0105`) | -40 a 215 °C | -40 a 130 °C | 5 °C por segundo | 3 | 3 en 10 min |
| RPM (`010C`) | 0 a 16.383 | 0 a 8.000 | 4.000 rpm por segundo | 3 | 3 en 10 min |
| Velocidad (`010D`) | 0 a 255 km/h | 0 a 220 km/h | 30 km/h por segundo | 3 | 3 en 10 min |
| Carga (`0104`) | 0 a 100 % | 0 a 100 % | sin límite | no aplica | no aplica |
| IAT (`010F`) | -40 a 215 °C | -40 a 80 °C | 5 °C por segundo | 3 | 3 en 10 min |
| ATF (DID `1E1C`) | -40 a 160 °C (filtro actual) | -40 a 150 °C | 3 °C por segundo | 3 | 3 en 10 min |
| STFT (`0106`, `0108`) | -100 a 99,2 % | -25 a 25 % | sin límite | 10 (unos 20 s) | 5 en 10 min |
| LTFT (`0107`, `0109`) | -100 a 99,2 % | -25 a 25 % | 5 % por segundo | 5 | 3 en 10 min |
| MAF (`0110`) | 0 a 655 g/s | 0 a 250 g/s | sin límite | 3 | 3 en 10 min |
| MAP (`010B`) | 0 a 255 kPa | 15 a 105 kPa (sin turbo) | sin límite | 3 | 3 en 10 min |
| Avance (`010E`) | -64 a 63,5 ° | -20 a 50 ° | sin límite | 3 | 3 en 10 min |

Notas:

- Para los trims, "fuera del rango plausible" no es una mala lectura sino una mezcla corrida: `SUSTAINED` en LTFT es un hallazgo real (posible entrada de aire o inyección), y así lo trata la IA. Los trims de ±25 % se citan como referencia general de la industria, **sin verificar** para el MZR 2.0.
- Velocidad y RPM se cruzan: velocidad mayor que 0 con RPM igual a 0 en varias lecturas seguidas es incoherente. Las reglas de coherencia entre PID quedan fuera de este ADR (se agregan como detectores de la IA, no como flags).
- Los saltos se miden contra la última lectura `OK` y se escalan por el tiempo transcurrido (con un piso de 1 s para no penalizar dos respuestas casi simultáneas).
- El escáner de talleres usa los mismos rangos por defecto y permite **perfiles por motor** ([0007](0007-adaptadores-y-protocolos.md)) que los sobrescriban (por ejemplo, MAP hasta 250 kPa con turbo).

### Cómo se registra

- **ThermoGuard (formato ancho, como hoy):** una columna `<métrica>_flag` por cada métrica que ya está en el CSV: `coolant_flag`, `rpm_flag`, `speed_flag`, `voltage_flag` (ya en curso), `atf_flag`. Vacía cuando la lectura es nula. Se agregan al final del `HEADER` en ese orden para no romper a quien lee por posición. En Room, columnas `TEXT` nuevas en `samples` con migración (patrón `MIGRATION_1_2`).
- **Escáner de talleres (formato largo):** con 20 o más PID el formato ancho no escala. Tabla `readings(sessionId, t_ms, metric, value, flag)` y CSV largo `t_s, metric, value, unit, flag`. La exportación ancha se genera a partir de la larga.
- **Eventos:** `<MÉTRICA>_INTERMITTENT` y `<MÉTRICA>_SUSTAINED` en la tabla `events` existente (`type` es texto libre), con `message` que incluya el valor, el rango y la cantidad de lecturas. `VOLTAGE_*` es el primer caso.
- **Resumen para la IA:** conteos por flag en `quality.flags` y lecturas `ISOLATED_GLITCH` excluidas de las estadísticas ([0001](0001-contrato-de-datos-para-ia.md)).
- **UI:** el panel no cambia; Historial y Diagnóstico muestran los conteos por métrica.

### Ubicación en el código

- `core/telemetry/ReadingQualityClassifier.kt`: lógica pura, sin Android, con su tabla `QualityRange` por `Metric`. Pruebas JUnit con secuencias sintéticas (un pico, tres picos en 10 min, racha de 3).
- `MonitoringService.pollLoop` llama al clasificador tras `PidDecoder.decodeResponse`, junto donde hoy actualiza el `TelemetrySnapshot`.
- La regla actual de `TripDistance` para `0131` se queda como está (es de un contador, no de una medición).

## Consecuencias

Positivas:
- Un criterio único y documentado de "mala lectura" para todas las métricas; la IA puede ignorar picos aislados con justificación.
- El técnico ve cuándo un sensor (o el adaptador) es intermitente, que también es un hallazgo.

Negativas:
- Una lectura de retraso para cerrar cada flag.
- Más columnas en el CSV de ThermoGuard y una migración de Room.
- Los rangos propuestos necesitan calibración con viajes reales; mientras tanto pueden marcar falsos `INTERMITTENT`.

## Decisiones abiertas

- Confirmar con la sesión del voltaje: ¿la lectura `ISOLATED_GLITCH` se guarda en `voltage_v` con su flag o se deja vacía? Este ADR propone guardarla con el flag (auditoría) y excluirla del análisis.
- ¿Los rangos plausibles se exponen en Ajustes o solo en código hasta tener datos?
