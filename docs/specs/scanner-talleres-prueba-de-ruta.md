# Spec: escáner para talleres y prueba de ruta guiada

- Estado: borrador para revisión
- Fecha: 2026-12-05
- Decisiones de base: [0005 app nueva con módulo compartido](../adr/0005-producto-talleres-app-o-modo.md), [0006 solo lectura en v1](../adr/0006-solo-lectura-vs-borrado-dtc.md), [0007 adaptadores y protocolos](../adr/0007-adaptadores-y-protocolos.md), [0004 calidad de lectura](../adr/0004-calidad-de-lectura-por-pid.md), [0001 contrato de datos](../adr/0001-contrato-de-datos-para-ia.md), [spec de prediagnóstico](ia-prediagnostico.md)

## Problema

Un técnico que sale a probar un carro con un escáner genérico ve números en vivo pero no deja registro estructurado: no sabe en qué momento exacto apareció el ruido que el cliente describe, no compara antes y después de la reparación, y el cliente recibe un "ya quedó" sin evidencia. Las pruebas de ruta varían según quién las haga.

## Objetivo

Una app Android (`:app-taller`, ver [0005](../adr/0005-producto-talleres-app-o-modo.md)) que, con un adaptador ELM327 o compatible, guíe una prueba de ruta repetible por fases, registre varios PID con marcadores del técnico, compare antes y después, y entregue un informe PDF para el cliente y un prediagnóstico orientativo. **Funciona sin conexión**; la red solo se usa, si el técnico quiere, para el análisis en la nube con su propia llave ([0003](../adr/0003-proveedor-nube-api-key.md)).

## Usuarios

- **Técnico:** hace la recepción, la prueba y el informe.
- **Cliente del taller:** recibe el PDF. No usa la app.
- **Jefe de taller:** consulta órdenes anteriores en el mismo teléfono (multiusuario y nube fuera de la v1).

## Flujo general

1. Orden de trabajo y perfil del vehículo.
2. Escaneo previo.
3. Prueba de ruta guiada por fases, con registro multi-PID y marcadores.
4. Escaneo posterior.
5. (Opcional, tras la reparación) segunda prueba de ruta y comparación antes y después.
6. Informe PDF y prediagnóstico.

## 1. Orden de trabajo y perfil del vehículo

- Campos: número de orden (libre), fecha, técnico (nombre o iniciales), queja del cliente (texto), kilometraje del tablero (manual), placa (opcional).
- Vehículo: **VIN leído con `0902`** (modo 09, PID 02; [OBD-II PIDs, modo 09](https://en.wikipedia.org/wiki/OBD-II_PIDs), fuente secundaria). Si el carro no lo entrega (común antes de 2005, **sin verificar**), se escribe a mano o se toma de la tarjeta.
- Se decodifican del VIN el fabricante (WMI, posiciones 1 a 3) y el año de modelo (posición 10). Marca, modelo, motor y caja se confirman a mano: la decodificación completa del VDS depende de cada fabricante y queda fuera de la v1.
- También se leen `0904` (CALID) y `090A` (nombre de la ECU) si están soportados, para el informe.
- Con marca y modelo se cargan los perfiles de PID extendidos aplicables ([0007](../adr/0007-adaptadores-y-protocolos.md)).
- Privacidad: la placa, el VIN completo y los datos del cliente se quedan en el teléfono. El prediagnóstico en la nube recibe solo `vin_prefix` ([0001](../adr/0001-contrato-de-datos-para-ia.md)).

## 2. Escaneo previo

Todo de lectura, con la lista blanca ampliada de [0006](../adr/0006-solo-lectura-vs-borrado-dtc.md):

| Qué | Comando | Notas |
|---|---|---|
| Protocolo y adaptador | `ATI`, `ATDPN`, `0100`... | Se guarda el protocolo para la reconexión con `ATSPAn` ([0007](../adr/0007-adaptadores-y-protocolos.md)). |
| PID soportados | Bitmaps `0100`, `0120`, ... | Ya existe (`detectSupportedPids`). |
| DTC almacenados | `03` | Ya existe (`DtcDecoder`). |
| DTC pendientes | `07` | Ya existe. |
| DTC permanentes | `0A` | Nuevo. Mismo formato que `03` y `07` (**sin verificar** en el parser con un carro real). |
| Freeze frame | `0202` (DTC que lo causó) y `02xx00` para cada PID soportado del cuadro | Nuevo. Se leen solo los PID soportados por el bitmap del modo 02 (`020000`). |
| Readiness | `0101` | Nuevo: estado de la MIL, cantidad de DTC y monitores completos o incompletos (continuos y no continuos, distintos para encendido por chispa y por compresión). |
| Modo 06 | `0600`, `0620`... y cada MID soportado | Nuevo. Resultados de pruebas de monitores con valor, mínimo y máximo. En CAN los identificadores de prueba y unidades vienen de SAE J1979 (tablas de MID, TID y UASID: **sin verificar**, la norma no es de libre acceso). Se muestran crudos con escala estándar y se marca "fuera de límite" si el valor no está entre mínimo y máximo. |

Pantalla de resumen: MIL encendida o apagada, códigos con descripción (genérica SAE para P0xxx; la base local de descripciones crece desde la que ya existe para refrigeración), monitores incompletos y pruebas de modo 06 fuera de límite.

## 3. Prueba de ruta guiada

### Fases

El técnico puede saltar fases o cambiar el orden. Cada fase tiene objetivo, instrucción, condición de avance automático y PID principales. Las instrucciones se leen en voz (TextToSpeech, ya usado por ThermoGuard) para no mirar la pantalla manejando.

| Fase | Instrucción | Avanza cuando | Qué se observa |
|---|---|---|---|
| 1. Arranque en frío | Arrancar con el motor frío (refrigerante cerca de IAT). | RPM > 300 durante 10 s. | RPM de ralentí alto, trims en lazo abierto, voltaje al arrancar. |
| 2. Calentamiento | Ralentí o manejo suave. | Refrigerante ≥ 80 °C o 15 min. | Curva de calentamiento (termostato), estado del sistema de combustible (`0103`), sondas O2 activas. |
| 3. Ralentí | Detenido, sin cargas, 2 min. | 120 s con velocidad 0. | Estabilidad de RPM, STFT y LTFT, MAP, avance. |
| 4. Aceleraciones | 2 o 3 aceleraciones firmes de 0 a 60 km/h donde sea seguro. | 3 eventos de TPS > 70 %. | Respuesta de MAF, MAP, carga, avance, O2 rica. |
| 5. Carretera | Velocidad constante ≥ 80 km/h, 5 min. | 300 s sobre 80 km/h. | Trims en crucero, refrigerante estable, temperatura del catalizador. |
| 6. Desaceleración | Soltar el acelerador desde ≥ 60 km/h. | 2 eventos. | Corte de combustible (O2 pobre, STFT), caída de MAP. |
| 7. Ralentí caliente | Detenido, motor caliente, 3 min. | 180 s con velocidad 0. | Ralentí caliente vs. frío, trims, voltaje con cargas (luces, A/C si el técnico lo pide). |
| 8. Ciclo de ventilador | Detenido hasta que el ventilador entre y salga (o 10 min). | Un ciclo inferido por `FanCycleDetector` o timeout. | Pico y bajada del refrigerante, voltaje al entrar el ventilador. |

### Registro multi-PID

Lista por defecto, solo si el bitmap dice que el PID está soportado:

| Métrica | PID | Intervalo base |
|---|---|---|
| Refrigerante | `0105` | 1 s |
| RPM | `010C` | 0,5 s |
| Velocidad | `010D` | 0,5 s |
| Carga calculada | `0104` | 1 s |
| TPS | `0111` | 0,5 s |
| STFT y LTFT banco 1 (y banco 2) | `0106`, `0107` (`0108`, `0109`) | 1 s / 5 s |
| Sondas O2 (voltaje o lambda) | `0114` a `011B`, o `0124` a `012B` / `0134` a `013B` en sensores de banda ancha | 1 s |
| MAF | `0110` | 0,5 s |
| MAP | `010B` | 0,5 s |
| Avance de encendido | `010E` | 1 s |
| IAT | `010F` | 5 s |
| Temperatura del catalizador | `013C` a `013F` | 5 s |
| Voltaje ECU | `0142` | 5 s |
| Estado del sistema de combustible | `0103` | 5 s |

- El `PollingScheduler` existente se generaliza: prioridades por fase (en aceleraciones, TPS, MAF, MAP y RPM ganan), y se estira según la latencia medida. Con un clon ELM327 a unos 150 ms por comando no caben 15 PID a 0,5 s; la app muestra la frecuencia real lograda por PID.
- Sin soporte de varios PID por solicitud en la v1 (el ELM327 lo permite en CAN, **sin verificar** en clones).
- Cada lectura pasa por el clasificador de calidad ([0004](../adr/0004-calidad-de-lectura-por-pid.md)) y se guarda en formato largo `readings(sessionId, t_ms, metric, value, flag)`.
- Los PID de marca vienen de perfiles ([0007](../adr/0007-adaptadores-y-protocolos.md)).

### Marcadores del técnico

- Botón grande en pantalla, siempre visible, que crea un marcador con el tiempo actual; luego se elige el tipo ("ruido", "tirón", "vibración", "jaloneo", "testigo encendido", "olor", "otro") o se deja sin tipo y se completa al terminar.
- Para no tocar el teléfono manejando: también por botón de volumen o control Bluetooth (botón multimedia) mientras la prueba está activa, y por voz con la frase "marca" si el reconocimiento sin conexión está disponible (**sin verificar** en español en todos los equipos). Recomendación en la app: que un acompañante maneje el teléfono.
- Cada marcador guarda `t_ms`, fase, tipo, nota opcional y las lecturas de ±10 s alrededor para el informe.

### Seguridad durante la prueba

- La app no pide interacción obligatoria con el carro en movimiento: las fases avanzan solas.
- Aviso al iniciar: cumplir las normas de tránsito; las aceleraciones solo en lugar seguro.
- El servicio en primer plano y las alertas térmicas de ThermoGuard (motor `ThermalAnalysisEngine`) se reusan: si el refrigerante pasa a crítico durante la prueba, se alerta igual.

## 4. Escaneo posterior

Repite el escaneo previo (DTC, pendientes, permanentes, readiness, modo 06) al final de la ruta. Muestra lo que cambió: códigos nuevos, pendientes que aparecieron, monitores que se completaron.

## 5. Comparación antes y después

- Una orden puede tener dos pruebas de ruta: "antes" y "después" de la reparación.
- Comparación por fase: promedios y rangos de cada PID en la misma fase (por ejemplo, LTFT en ralentí caliente antes −2 % y después −1 %), DTC y readiness, y conteo de marcadores por tipo.
- Gráficas superpuestas por fase, alineadas al inicio de la fase (no por tiempo absoluto).

## 6. Informe y prediagnóstico

### Informe PDF para el cliente

Generado en el teléfono con `android.graphics.pdf.PdfDocument` (plataforma, sin dependencias):

1. Encabezado: taller (nombre y logo configurables), orden, fecha, técnico, vehículo (marca, modelo, año, VIN, km).
2. Queja del cliente.
3. Escaneo previo y posterior: MIL, DTC con descripción, readiness.
4. Resumen de la ruta por fase, con gráficas de los PID principales y marcadores.
5. Comparación antes y después (si la hay).
6. Prediagnóstico orientativo (si se generó), con su aviso.
7. Notas del técnico y pie: "Este informe registra datos leídos del vehículo; no certifica su estado. Las conclusiones son responsabilidad del técnico."

Se comparte por la Sharesheet como ya hace el CSV de ThermoGuard. También se exporta el CSV largo y el JSON `tg-ai`.

### Prediagnóstico con IA

Mismo diseño que la [spec de prediagnóstico](ia-prediagnostico.md) con un contrato extendido `tg-ai/1` + bloque `workshop`: fases con sus estadísticas, marcadores (tipo y `t_s`), escaneos previo y posterior, modo 06 fuera de límite. Reglas iniciales específicas del taller:

- LTFT sostenido fuera de ±10 % en ralentí caliente y carretera (posible entrada de aire o problema de combustible).
- Sonda O2 aguas arriba que no cruza en lazo cerrado (respuesta lenta).
- Marcador "tirón" con caída de RPM o de carga en ±2 s.
- Calentamiento lento (fase 2 a timeout).
- Monitores incompletos o pruebas de modo 06 fuera de límite.

Los umbrales son parámetros iniciales a calibrar, no especificaciones del fabricante.

## Sin conexión primero

- Orden, escaneos, ruta, registro, informe PDF, reglas y Gemini Nano (si está) funcionan en modo avión.
- Nada se sube a ningún servidor de ThermoGuard (no hay).
- La nube es opcional, con consentimiento por envío ([0003](../adr/0003-proveedor-nube-api-key.md)).
- Respaldo: exportar una orden completa como ZIP (JSON, CSV, PDF) por la Sharesheet.

## Criterios de aceptación

1. Con un ELM327 clon y el Mazda 3 2013 (CAN 11 bits), la app completa: orden con VIN leído por `0902`, escaneo previo, las 8 fases (o las que el técnico elija), escaneo posterior y PDF, sin conexión a internet.
2. Ningún comando fuera de la lista blanca de [0006](../adr/0006-solo-lectura-vs-borrado-dtc.md) sale hacia el adaptador: prueba unitaria por cada comando prohibido y revisión del registro crudo de una sesión real.
3. El PDF se genera en menos de 10 s para una ruta de 45 min con 15 PID y se abre en el visor de PDF del teléfono.
4. Cada marcador aparece en el PDF y en el CSV con su fase y su tiempo; crear un marcador con el botón de volumen funciona con la pantalla apagada.
5. La comparación antes y después muestra, por fase, al menos promedio y rango de cada PID común a las dos rutas.
6. Una reconexión durante la ruta (corte de Bluetooth) no pierde la sesión: se registra `DISCONNECT`/`RECONNECT` y la fase continúa.
7. Las lecturas `ISOLATED_GLITCH` aparecen en el CSV con su flag y no entran a las estadísticas por fase.
8. Freeze frame, readiness y modo 06 se muestran como "no soportado" (no como error ni como 0) si el vehículo no responde.
9. Con un adaptador BLE (cuando exista el transporte de [0007](../adr/0007-adaptadores-y-protocolos.md)) el flujo es el mismo.

## Fuera de la v1

- Borrado de códigos (modo 04) ([0006](../adr/0006-solo-lectura-vs-borrado-dtc.md)).
- Pruebas de actuadores, rutinas de servicio, codificación (modos 08, 2F, 31).
- Multiusuario, sincronización en la nube, base de clientes.
- Decodificación completa del VIN por fabricante.
- Wi-Fi, USB y J1939 (pesados).
- Video o audio sincronizado con el registro.
- GPS o mapa de la ruta (además de la decisión de privacidad de [0001](../adr/0001-contrato-de-datos-para-ia.md)).
- Lectura de módulos que no sean motor y caja (ABS, airbag, carrocería).
