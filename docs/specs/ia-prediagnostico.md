# Spec: prediagnóstico con IA

- Estado: borrador para revisión
- Fecha: 2026-12-05
- Decisiones de base: [0001 contrato de datos](../adr/0001-contrato-de-datos-para-ia.md), [0002 IA local](../adr/0002-ia-local-prediagnostico.md), [0003 nube con llave del usuario](../adr/0003-proveedor-nube-api-key.md), [0004 calidad de lectura](../adr/0004-calidad-de-lectura-por-pid.md)

## Objetivo

Que, al terminar un viaje, el usuario reciba un **prediagnóstico orientativo**: qué patrones se vieron, qué tan importantes son, en qué datos exactos se apoyan y qué revisar después. Nunca es un diagnóstico ni una certificación de que el carro esté bien o mal.

## Alcance

- Dentro: viajes guardados en Historial (reales, no simulados salvo en modo desarrollo), con reglas, Gemini Nano opcional y nube opcional con llave del usuario.
- Fuera: análisis en vivo durante el viaje, recomendaciones de reparación con costos, borrado de códigos, comparación entre varios viajes (queda para una fase posterior, ver [roadmap](roadmap.md)).

## Flujos de usuario

### F1. Prediagnóstico automático con reglas

1. El viaje se cierra (botón Detener, parada automática por vehículo apagado o Bluetooth apagado).
2. En segundo plano se arma el JSON `tg-ai/1` y corren las reglas (menos de 1 s).
3. El resultado se guarda con el viaje. La notificación "Monitoreo detenido" que ya existe agrega una línea: "Prediagnóstico: 1 hallazgo de severidad media".

### F2. Explicación local (Gemini Nano)

1. En Historial, el usuario abre el viaje y entra a la pestaña "Prediagnóstico".
2. Si `checkStatus()` es `AVAILABLE`, aparece "Explicar con IA del teléfono". Si es `DOWNLOADABLE`, el botón dice "Descargar IA del teléfono" y avisa que usa datos.
3. Al tocar, se muestra un indicador "analizando en el teléfono" y, al terminar, el resultado reemplaza los textos de las reglas (los hallazgos y la evidencia siguen siendo los mismos o un subconjunto validado).
4. Si falla o no valida, queda el resultado de las reglas y un aviso discreto.

### F3. Análisis en la nube (Claude u OpenAI)

1. Requiere haber guardado una llave en Ajustes > IA en la nube (pantalla con `FLAG_SECURE`, campo enmascarado, enlace a la consola del proveedor, botón "Probar llave").
2. En el viaje, el usuario toca "Analizar con Claude" (o con OpenAI).
3. Hoja de consentimiento: proveedor y modelo, tokens y costo estimados, lista legible de lo que se envía y "Ver JSON completo". Botones "Enviar" y "Cancelar".
4. Con "Enviar", la solicitud sale; sin red, el botón está deshabilitado desde antes ("sin conexión").
5. El resultado se muestra con la etiqueta del proveedor y se guarda junto con el JSON enviado.

### F4. Compartir

- "Compartir prediagnóstico" genera texto plano (o PDF en la app de talleres) con los hallazgos, la evidencia, el aviso de que es orientativo y el CSV adjunto opcional.
- "Copiar para otro asistente" copia el prompt base y el JSON, sin llave.

## Pantallas

1. **Historial > Viaje > Prediagnóstico.** Encabezado con el aviso fijo "Prediagnóstico orientativo. No es un diagnóstico: confírmalo con un mecánico." Lista de hallazgos ordenada por severidad. Cada hallazgo: título, severidad (color y texto, no solo color), explicación de 2 a 3 frases, "Evidencia" desplegable y "Siguiente prueba sugerida". Al pie: fuente del resultado (Reglas, IA del teléfono, Claude `modelo`, OpenAI `modelo`), versión del prompt y del esquema, fecha.
2. **Evidencia.** Al tocar una evidencia se abre la gráfica del viaje que ya existe (`HistoryScreen`) con el rango de tiempo resaltado y la columna citada.
3. **Hoja de consentimiento** (F3).
4. **Ajustes > IA.** Proveedor preferido, llaves (Claude, OpenAI), modelo por proveedor, tope mensual y gasto estimado del mes, estado de la IA del teléfono.

Accesibilidad: severidad siempre con texto; las pantallas no se usan con el vehículo en movimiento (se abren desde Historial, no desde el panel ni el modo conducción).

## Entrada

El JSON `tg-ai/1` del [ADR 0001](../adr/0001-contrato-de-datos-para-ia.md): vehículo, adaptador, umbrales, resumen, calidad, DTC, eventos y hasta 8 ventanas de muestras. Para el LLM se agregan los hallazgos de las reglas en un campo `rule_findings` con el mismo formato de salida.

## Formato de salida estructurado

Esquema `tg-pre/1`. Escrito dentro del subconjunto común de JSON Schema que aceptan Anthropic y OpenAI (sin `oneOf`, `additionalProperties: false`); rangos y referencias se validan en el teléfono.

```json
{
  "schema": "tg-pre/1",
  "input_schema": "tg-ai/1",
  "summary": "Una o dos frases para el usuario.",
  "data_sufficiency": "SUFFICIENT | LIMITED | INSUFFICIENT",
  "findings": [
    {
      "id": "F1",
      "title": "Refrigerante bajo en carretera",
      "severity": "INFO | LOW | MEDIUM | HIGH",
      "confidence": "LOW | MEDIUM | HIGH",
      "explanation": "Texto en español, sin lenguaje de certeza.",
      "compatible_with": ["termostato que no cierra"],
      "evidence": [
        {"column": "coolant_temp_c", "from_s": 1210, "to_s": 2110, "observation": "76 a 78 °C sostenidos"},
        {"column": "speed_kmh", "from_s": 1210, "to_s": 2110, "observation": "88 a 92 km/h"}
      ],
      "next_test": "Prueba concreta y segura que pueda hacer un mecánico o el usuario.",
      "source": "RULES | LOCAL | CLAUDE | OPENAI"
    }
  ],
  "not_evaluable": ["Temperatura del ATF: fórmula sin verificar"],
  "disclaimer": "Prediagnóstico orientativo, no es un diagnóstico."
}
```

Validaciones en el teléfono (si alguna falla, el hallazgo se descarta y se registra por qué):

- `column` existe en el contrato (columnas del CSV o claves de `summary`/`events`).
- `from_s` y `to_s` caen dentro del viaje, y para columnas de muestras existen filas en ese rango (en `windows` o en Room).
- La `observation` numérica es coherente con los datos: los valores mencionados están entre el mínimo y el máximo reales de ese rango con tolerancia de 1 unidad.
- No contiene palabras prohibidas: "diagnóstico confirmado", "está dañado", "seguro para conducir", "no hay problema", "garantiza".
- Máximo 6 hallazgos.

`severity`: `HIGH` = conviene revisar antes de seguir usando el carro con normalidad (por ejemplo, `CRITICAL` o `FAN_MISSED` repetido); `MEDIUM` = revisar pronto; `LOW` = vigilar; `INFO` = contexto o calidad de datos. La severidad nunca baja una alerta que la app ya dio en vivo.

## Prompts base

Versión `prompt/1`, en español. El mismo para Gemini Nano, Claude y OpenAI; para Gemini Nano se usa una versión recortada (sin ejemplos).

### Sistema

```
Eres un asistente que explica datos de telemetría OBD-II de un viaje para un conductor o un técnico.
Tu resultado es un PREDIAGNÓSTICO ORIENTATIVO, nunca un diagnóstico.

Reglas:
1. Usa solo los datos del JSON de entrada. No supongas valores que no están.
2. Cada hallazgo cita al menos una evidencia: columna exacta y rango de t_s (segundos desde el inicio).
3. null significa "sin dato", nunca cero.
4. Ignora lecturas con flag ISOLATED_GLITCH; menciona INTERMITTENT como posible problema de lectura o
   de conexión; trata SUSTAINED como condición real.
5. Los umbrales del JSON son preventivos de la app, no del fabricante. No cites especificaciones del
   fabricante que no estén en la entrada.
6. Si una fuente está marcada verified=false (por ejemplo el ATF), no saques conclusiones de ella:
   ponla en not_evaluable.
7. Usa "compatible con" o "posible". Nunca "falla de", "está dañado", "seguro" o "diagnóstico".
8. Siguiente prueba: concreta, segura y no invasiva (lectura con escáner, inspección visual, multímetro,
   prueba con A/C encendido). Nunca indiques abrir el sistema de refrigeración caliente.
9. Si los datos no alcanzan (viaje corto, motor que no llegó a temperatura, mucha pérdida de datos),
   dilo en data_sufficiency y no inventes hallazgos.
10. Responde solo con JSON válido según el esquema tg-pre/1.
```

### Usuario

```
Vehículo y viaje en JSON (esquema tg-ai/1). Hallazgos previos de las reglas en rule_findings:
puedes confirmarlos, reordenarlos o explicarlos mejor, pero no contradecir sus datos.
<json>
{...}
</json>
```

## Reglas sin LLM (v1)

Cada regla produce hallazgos `tg-pre/1` con `source: RULES`. Los umbrales son parámetros, no datos del fabricante.

| ID | Regla | Severidad |
|---|---|---|
| R1 termostato | Con el motor caliente al menos una vez (≥ 85 °C), refrigerante promedio < 80 °C durante ≥ 5 min seguidos a ≥ 70 km/h; o `P0128` almacenado o pendiente. | MEDIUM |
| R2 calentamiento lento | Más de 15 min para llegar a 80 °C con al menos 10 min en movimiento. | LOW |
| R3 ventilador | Evento `FAN_MISSED`, o `IDLE_ANOMALY`, o `CRITICAL` detenido. | HIGH |
| R4 voltaje sostenido | `VOLTAGE_SUSTAINED` fuera de rango alto o bajo. | HIGH si alto, MEDIUM si bajo |
| R5 voltaje intermitente | `VOLTAGE_INTERMITTENT` sin `SUSTAINED`. | LOW |
| R6 picos aislados | Solo `ISOLATED_GLITCH`: se informa como calidad de datos. | INFO |
| R7 datos insuficientes | Duración < 10 min, o cobertura del refrigerante < 70 %, o el motor no pasó de 70 °C. | `data_sufficiency` = `INSUFFICIENT` |
| R8 desconexiones | ≥ 3 `DISCONNECT` o `MONITORING_LOST`. | INFO |
| R9 DTC | Cada DTC almacenado o pendiente, con la descripción local que ya existe para los de refrigeración. | MEDIUM (almacenado), LOW (pendiente) |

## Casos con datos reales

No hay CSV versionado en el repo: estos casos vienen de lo que Brayan observó en el Mazda 3 2013 (MZR 2.0, FS5A-EL). Para las pruebas se construye un JSON `tg-ai/1` sintético que reproduce cada caso (ver criterios de aceptación).

### C1. Refrigerante bajo en carretera, sube detenido

Datos: a 90 km/h sostenidos el refrigerante baja a 76 a 78 °C; detenido sube a 95 °C. Sin `CRITICAL`.

Resultado esperado:
- Hallazgo `MEDIUM`, "Refrigerante bajo con el carro en carretera", `compatible_with`: "termostato que se queda abierto o no cierra del todo".
- Evidencia: `coolant_temp_c` y `speed_kmh` en el tramo de carretera; `coolant_temp_c` e `idle_streak_s` en la detención donde llega a 95 °C.
- Explicación: en carretera el aire enfría el radiador y, si el termostato no regula, la temperatura cae por debajo de la de trabajo; detenido el flujo de aire baja y la temperatura sube, que por sí solo es normal hasta que entra el ventilador.
- Siguiente prueba: leer `07` y `03` buscando `P0128`; medir cuánto tarda en llegar a 80 °C desde frío; con el motor frío, arrancar y tocar con cuidado o medir con termómetro infrarrojo la manguera superior del radiador: si se calienta casi al mismo tiempo que el motor, el termostato estaría abierto.
- Detenido a 95 °C no debe salir como hallazgo de sobrecalentamiento (está por debajo de `elevated_from_c` = 101 °C).

### C2. Picos aislados de voltaje de 16,4 V

Datos: lecturas sueltas de 16,4 V entre lecturas normales; eventos `VOLTAGE_GLITCH` con el valor crudo, `voltage_flag` = `ISOLATED_GLITCH` en esas lecturas, sin `VOLTAGE_SUSTAINED`. Con el rango implementado (11,5 a 15,2 V), 16,4 V queda fuera.

Resultado esperado:
- Solo un hallazgo `INFO`: "Lecturas de voltaje espurias", evidencia los eventos `VOLTAGE_GLITCH` y `voltage_flag` en los `t_s` de los picos (`voltage_v` no trae el valor descartado).
- Ningún hallazgo de sobrecarga del alternador.
- Si `summary.voltage.source` es `adapter_atrv`, mencionar que la medida es del adaptador.
- Variante C2b: si las mismas lecturas aparecen como `VOLTAGE_INTERMITTENT`, hallazgo `LOW` con siguiente prueba "revisar que el adaptador esté firme en el conector y medir con multímetro en los bornes de la batería con el motor a unas 2.000 rpm".
- Variante C2c: con `VOLTAGE_SUSTAINED` alto, hallazgo `HIGH` "voltaje alto sostenido, compatible con un problema del regulador de carga", misma prueba de multímetro.

### C3. Detenido en trancón con el ventilador que no entra

Datos (el caso que originó la app): detención larga, refrigerante subiendo a ritmo sostenido por encima de 100 °C, `IDLE_ANOMALY` y `FAN_MISSED`.

Resultado esperado: hallazgo `HIGH`, `compatible_with`: "electroventilador o su control que no entra"; evidencia `coolant_temp_c`, `idle_streak_s`, eventos `FAN_MISSED` e `IDLE_ANOMALY`; siguiente prueba: con el motor caliente y detenido, encender el A/C y comprobar si el ventilador gira; revisar fusible y relé del ventilador. Ningún texto afirma que el ventilador "está dañado".

### C4. Viaje corto

Datos: 6 minutos, el refrigerante no pasa de 62 °C.

Resultado esperado: `data_sufficiency` = `INSUFFICIENT`, cero hallazgos sobre termostato (no se puede evaluar), mensaje "el motor no alcanzó temperatura de trabajo".

### C5. ATF con fórmula sin verificar

Datos: `atf_c` presente y `atf_source.verified` = `false`.

Resultado esperado: `not_evaluable` incluye el ATF; ningún hallazgo cita `atf_temp_c`.

## Criterios de aceptación

1. Con el teléfono en modo avión, F1 produce un resultado para cualquier viaje real cerrado y F2 funciona si Gemini Nano ya estaba descargado.
2. Los casos C1 a C5 (JSON sintéticos en pruebas JUnit) producen con las reglas exactamente los hallazgos y severidades descritos.
3. Los mismos casos enviados a Claude y a OpenAI (prueba manual, una vez por versión de prompt) devuelven JSON que valida, sin palabras prohibidas y sin evidencia inventada. Se guardan las respuestas como referencia en el repo, sin la llave.
4. Toda evidencia mostrada pasa la validación de columna, rango de tiempo y valores; un hallazgo que no pasa no se muestra.
5. El JSON enviado no contiene MAC, nombre Bluetooth, fechas absolutas, zona horaria ni VIN completo: prueba unitaria sobre el generador con un viaje que sí tiene esos datos en Room.
6. La llave no aparece en Room, CSV, JSON, logs ni en la respuesta guardada (prueba unitaria con llave falsa y búsqueda de la cadena).
7. Sin consentimiento no sale ninguna solicitud: la única ruta de red es el botón "Enviar" de la hoja.
8. Cada pantalla de resultado muestra el aviso "Prediagnóstico orientativo" y la fuente.
9. El análisis local y en la nube no se puede lanzar con una sesión de monitoreo activa.
10. Con 3 viajes de más de 30 min reales del Mazda 3, Brayan revisa los resultados y confirma que no hay hallazgos que contradigan lo que vio.

## Pendiente o fuera de la v1

- Comparación entre viajes ("el termostato empeoró este mes").
- Preguntas libres del usuario sobre el viaje (chat).
- LiteRT-LM con Gemma para teléfonos sin Gemini Nano ([0002](../adr/0002-ia-local-prediagnostico.md)).
- CSV de viajes reales anonimizados como fixtures en el repo (decisión abierta).
