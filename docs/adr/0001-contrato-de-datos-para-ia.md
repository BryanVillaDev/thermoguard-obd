# 0001. Contrato de datos para análisis con IA

- Estado: propuesto
- Fecha: 2026-12-05
- Decisores: Brayan Villalobos
- Relacionados: [0002](0002-ia-local-prediagnostico.md), [0003](0003-proveedor-nube-api-key.md), [0004](0004-calidad-de-lectura-por-pid.md), [spec de prediagnóstico](../specs/ia-prediagnostico.md)

## Contexto y problema

ThermoGuard ya guarda cada viaje en Room (`data/database/Database.kt`, esquema v5) y lo exporta a CSV (`data/repository/CsvExporter.kt`):

- `sessions`: inicio, fin, `simulated`, `scenario`, `deviceName` (nombre Bluetooth del adaptador), máxima y promedio del refrigerante, conteos de alertas, segundos sobre 105 °C, segundos en ralentí, desconexiones y `distanceKm`.
- `samples`: una fila cada 2 s con `coolantC, rpm, speedKmh, engineLoadPct, voltageV, trendCPerMin, thermalState, dataQuality, atfC, idleTotalSec, idleStreakSec, distanceKm, voltageFlag`.
- `events`: `WARNING, CRITICAL, DISCONNECT, RECONNECT, MONITORING_LOST, IDLE_ANOMALY, RAPID_RISE`, más `FAN_CYCLE`, `FAN_MISSED` y `AUTO_STOP` que emite `MonitoringService`.
- Recién llegado a `main` (commit `e6c4574`): `ReadingClassifier`, columna CSV `voltage_flag` (`OK`, `ISOLATED_GLITCH`, `INTERMITTENT`, `SUSTAINED`) y eventos `VOLTAGE_GLITCH` (con el valor crudo descartado), `VOLTAGE_INTERMITTENT` y `VOLTAGE_SUSTAINED`.

Un modelo de lenguaje (local o en la nube, ver [0002](0002-ia-local-prediagnostico.md) y [0003](0003-proveedor-nube-api-key.md)) necesita una entrada estable, pequeña, con unidades explícitas y sin datos personales. El CSV tal cual no sirve: un viaje de una hora son unas 1.800 filas (más de 100 kB de texto), mezcla dos fuentes en `voltage_v` (ver abajo) y no trae el contexto del vehículo ni de los umbrales.

Detalles del código que el contrato tiene que corregir o hacer explícitos:

1. `voltage_v` es el voltaje de la ECU (`0142`) si está fresco en 15 s y, si no, el del adaptador (`ATRV`): `MonitoringService.recordSample`. Un modelo no puede saber cuál de los dos leyó. Los eventos `VOLTAGE_*` sí dicen la fuente en el mensaje, pero `voltage_flag` no.
2. `data_quality` solo describe la frescura del refrigerante (`GOOD`, `STALE`, `NO_DATA`), no la del resto de columnas.
3. El ATF usa un DID y una fórmula comunitarios sin confirmar (README, sección ATF).
4. Campo vacío significa "sin dato"; nunca 0. El modelo debe recibir `null`, no 0.
5. `timestamp` trae el desfase horario (`ISO_OFFSET_DATE_TIME`).

## Factores de decisión

- Privacidad: nada que identifique a la persona o al adaptador sale del teléfono.
- Tamaño: el modelo local tiene ventanas de contexto pequeñas y la nube cobra por token.
- Trazabilidad: cada hallazgo de la IA debe poder citar columna y tiempo y que eso se verifique contra el CSV.
- Estabilidad: el contrato se versiona aparte del esquema de Room.

## Opciones consideradas

1. Enviar el CSV crudo completo.
2. Enviar solo un resumen agregado del viaje.
3. Resumen agregado obligatorio más ventanas de muestras crudas alrededor de los eventos, con esquema versionado (elegida).

## Decisión

Opción 3. El paquete que se entrega a cualquier proveedor de IA es un JSON `tg-ai` versionado, generado en el teléfono a partir de Room (no a partir del CSV exportado).

### Estructura (esquema `tg-ai/1`)

```json
{
  "schema": "tg-ai/1",
  "app": {"name": "ThermoGuard", "version": "x.y.z", "db_schema": 5},
  "vehicle": {
    "make": "Mazda", "model": "3 (BL)", "year": 2013,
    "engine": "MZR 2.0 gasolina", "transmission": "automática FS5A-EL",
    "vin_prefix": null, "odometer_km": null, "notes_by_user": null
  },
  "adapter": {
    "kind": "ELM327", "id_string": "ELM327 v1.5", "protocol": "ISO 15765-4 CAN 11 bit 500 kbaud",
    "protocol_code": "6", "avg_latency_ms": 180, "supported_pids": ["0104", "0105", "010C", "010D", "010F", "0131", "0142"],
    "atf_source": {"did": "1E1C", "header": "7E1", "formula": "(signed(A)*256+B)/16", "verified": false}
  },
  "thresholds": {"stable_from_c": 80, "elevated_from_c": 101, "warning_from_c": 105, "critical_from_c": 110,
                 "origin": "preventivos de la app, no del fabricante"},
  "trip": {
    "duration_s": 2710, "distance_km": 31.4, "simulated": false,
    "local_start_hour": 18, "disconnects": 1, "auto_stop_reason": "Vehículo apagado"
  },
  "summary": {
    "coolant_c": {"min": 31, "max": 97, "avg": 84.2, "p95": 95, "time_above_105_s": 0},
    "coolant_by_speed_band": [
      {"band_kmh": "0-5", "seconds": 640, "avg_c": 92.1, "max_c": 97},
      {"band_kmh": "80-100", "seconds": 900, "avg_c": 77.3, "max_c": 79}
    ],
    "warmup_s_to_80c": null,
    "idle": {"total_s": 640, "longest_streak_s": 210, "max_rise_c_in_streak": 6},
    "fan_cycles": {"count": 3, "median_peak_c": 97, "missed": 0},
    "voltage": {"source": "ecu_0142", "min_v": 13.6, "max_v": 14.4, "flag_counts": {"OK": 540, "ISOLATED_GLITCH": 2}},
    "atf_c": {"min": null, "max": null, "verified_formula": false}
  },
  "quality": {
    "coverage_pct": {"coolant": 99.1, "rpm": 97.0, "speed": 97.2, "voltage": 88.0},
    "flags": {"voltage": {"ISOLATED_GLITCH": 2, "INTERMITTENT": 0, "SUSTAINED": 0}}
  },
  "dtc": {"read_at_s": 12, "stored": [], "pending": ["P0128"]},
  "events": [
    {"t_s": 1520, "type": "VOLTAGE_INTERMITTENT", "coolant_c": 93, "message": "..."},
    {"t_s": 2400, "type": "FAN_CYCLE", "coolant_c": 97, "message": "..."}
  ],
  "windows": [
    {"reason": "evento FAN_CYCLE t=2400", "from_s": 2340, "to_s": 2460, "step_s": 2,
     "columns": ["t_s", "coolant_temp_c", "rpm", "speed_kmh", "engine_load_pct", "voltage_v", "voltage_flag"],
     "rows": [[2340, 95, 740, 0, 21.2, 14.1, "OK"]]}
  ]
}
```

Reglas del contrato:

- **Tiempos relativos.** Todo tiempo es `t_s`, segundos desde el inicio del viaje. No se envían fechas absolutas ni el desfase horario; solo `local_start_hour` (contexto de tráfico o calor del día).
- **Nulos explícitos.** Un dato ausente es `null`. Nunca 0.
- **Unidades en el nombre.** Igual que el CSV (`_c`, `_kmh`, `_pct`, `_v`, `_s`, `_km`).
- **Nombres de columna iguales al CSV** dentro de `windows`, para que la evidencia que cite el modelo (`coolant_temp_c` entre `t_s` 2340 y 2460) se pueda buscar en el CSV exportado. El CSV agrega una columna `t_s` (ver Consecuencias).
- **Fuente del voltaje.** `summary.voltage.source` (`ecu_0142` o `adapter_atrv`), y el CSV separa la fuente (ver Consecuencias).
- **Flags de calidad.** Cada métrica con clasificación ([0004](0004-calidad-de-lectura-por-pid.md)) aporta conteos en `quality.flags` y su columna `<métrica>_flag` en las ventanas. Las lecturas `ISOLATED_GLITCH` no entran en mínimos, máximos ni promedios del resumen.
- **Lo no verificado se marca.** El ATF va con `verified: false` mientras no se valide contra FORScan ([roadmap](../specs/roadmap.md)).

### Resumen agregado vs. muestras crudas

- El **resumen** (`summary`, `quality`, `dtc`, `events`) siempre va. Objetivo: menos de 2.000 tokens.
- Las **ventanas** de muestras crudas van solo alrededor de eventos (60 s antes y 60 s después, paso de 2 s, como guarda Room), con un máximo de 8 ventanas por viaje. Si hay más eventos, se priorizan por severidad: `CRITICAL`, `FAN_MISSED`, `*_SUSTAINED`, `WARNING`, `IDLE_ANOMALY`, `RAPID_RISE`, `*_INTERMITTENT`, y el resto.
- Presupuesto total por solicitud: 6.000 tokens de entrada para la nube y lo que permita el modelo local (ver [0002](0002-ia-local-prediagnostico.md)). Si no cabe, se reduce el número de ventanas, nunca el resumen.
- El usuario puede exportar el CSV completo aparte (función que ya existe). El CSV crudo no se envía a la IA en la v1.

### Versión del esquema

- `schema` sigue `tg-ai/<mayor>`. Agregar un campo opcional no sube la versión; quitar, renombrar o cambiar unidades sí.
- `app.db_schema` lleva la versión de Room (hoy 5) para depurar.
- La versión de los prompts ([spec](../specs/ia-prediagnostico.md)) declara qué versión del esquema espera.

### Qué nunca sale del teléfono

| Dato | Dónde existe hoy | Regla |
|---|---|---|
| Ubicación | No se recoge (km sin GPS, README). | Prohibido agregarla al contrato. |
| MAC del adaptador OBD y del dispositivo disparador | `AppPreferences` (`device_address`, ajustes de inicio automático), `MonitoringService`. | Nunca en el JSON, en prompts ni en logs enviados. |
| Nombre Bluetooth del adaptador y del disparador | `sessions.deviceName`, ajustes de inicio automático. | Se reemplaza por `adapter.kind` e `id_string` (respuesta de `ATI`). El nombre puede contener el nombre de la persona ("Carro de ..."). |
| Nombre del usuario, cuentas, correo | No se recoge. | Prohibido en el contrato. |
| VIN completo | No se lee hoy (el escáner de talleres lo leerá con 09 02). | Solo `vin_prefix` (posiciones 1 a 11: fabricante, modelo, año y planta). El número de serie (12 a 17) no sale. |
| API key | [0003](0003-proveedor-nube-api-key.md). | Nunca en el JSON, el CSV ni los logs. |
| Fechas absolutas y zona horaria | `timestamp` del CSV. | Solo tiempos relativos y `local_start_hour`. |

La IA local ([0002](0002-ia-local-prediagnostico.md)) recibe el mismo JSON: un solo contrato evita que el modo local se vuelva una puerta trasera para datos que la nube no ve.

## Consecuencias

Positivas:
- El mismo JSON sirve para reglas, modelo local y nube, y se puede guardar con el resultado para auditar.
- La evidencia citada por el modelo se verifica automáticamente (columna y rango de `t_s` existen).

Negativas o trabajo derivado:
- Hay que separar la fuente del voltaje: nueva columna `voltage_source` (`ECU`, `ADAPTER`) o dos columnas `ecu_voltage_v` y `adapter_voltage_v`. Recomendado: dos columnas, porque el voltaje del adaptador (pin 16) y el de la ECU difieren en caídas del cableado. Requiere migración de Room (v6) y cambio de `CsvExporter.HEADER`.
- El CSV gana la columna `t_s` (segundos desde el inicio), al final, para no romper a quien lee por posición.
- Guardar `ATI`, el protocolo (`ATDPN`) y los PID soportados en la sesión (hoy solo viven en memoria, en `MonitorRepository`). Migración de Room.
- Agregar un perfil del vehículo (marca, modelo, año, motor, caja) editable por el usuario; hoy el Mazda 3 solo está en el README.

## Decisiones abiertas

- ¿Dos columnas de voltaje o una columna `voltage_source`?
- ¿Se permite enviar `local_start_hour` o se quita también?
- ¿El texto libre del usuario (`notes_by_user`, "huele a refrigerante") entra en el contrato? Puede contener datos personales; si entra, se muestra literal en la pantalla de consentimiento.
