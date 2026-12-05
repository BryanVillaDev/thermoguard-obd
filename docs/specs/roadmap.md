# Roadmap

- Fecha: 2026-12-05
- Estado: propuesta para revisión

Orden recomendado de trabajo para ThermoGuard y el producto para talleres. Cada fase deja algo usable y no depende de fases posteriores. Los ADR están en [`docs/adr/`](../adr/README.md).

## Fase 0. Pendientes actuales de ThermoGuard

Lo que hay que cerrar antes de agregar IA o una segunda app, porque todo lo demás se apoya en lecturas confiables del Mazda 3.

1. **Conexión con el motor encendido.** Hoy `Elm327Client.initialize` manda `ATSP0` en cada conexión y la búsqueda automática a veces falla con el motor en marcha. Guardar el protocolo que devuelve `ATDPN` tras la primera conexión buena (por adaptador y vehículo) y usar `ATSPAn` en las siguientes, con caída a `ATSP0` si `0100` falla. Implica ampliar la lista blanca de `isReadOnly`. Detalle en [0007](../adr/0007-adaptadores-y-protocolos.md#3-protocolos-y-recuerdo-del-protocolo).
2. **Validar la fórmula del ATF (DID `1E1C`) contra FORScan.** Grabar un viaje con ThermoGuard y FORScan (u otro escáner con la TFT del TCM) al mismo tiempo, o lecturas puntuales en frío, en caliente y tras carretera. El CSV guarda `atf_temp_c` con 2 decimales (crudo = valor × 16), así que se puede recalibrar sin volver a grabar. Si coincide, marcar el perfil como `verified: true`; si no, corregir la fórmula. Hasta entonces la IA lo trata como no evaluable ([0001](../adr/0001-contrato-de-datos-para-ia.md)).
3. **Termostato.** Convertir la observación de Brayan (76 a 78 °C a 90 km/h, 95 °C detenido) en un detector determinista: regla R1 y R2 de la [spec de prediagnóstico](ia-prediagnostico.md#reglas-sin-llm-v1), con evento propio (`THERMOSTAT_SUSPECT`) y tiempo de calentamiento a 80 °C en el resumen del viaje. Es la primera regla que se puede probar con datos reales del Mazda.
4. **Inicio automático en el carro real.** El código está en `main` (`autostart/`), pero falta confirmarlo con el receptor Bluetooth del carro, la asociación de dispositivo acompañante y los ajustes de batería de Samsung: arranque al encender, gracia de 2 min al apagar, y que no abra viajes duplicados con la parada automática por vehículo apagado.
5. **Calidad de lectura del voltaje:** hecho en `main` (`e6c4574`): `ReadingClassifier`, `voltage_flag` y eventos `VOLTAGE_GLITCH`, `VOLTAGE_INTERMITTENT` y `VOLTAGE_SUSTAINED`. Falta calibrar el rango 11,5 a 15,2 V con viajes reales.
6. **Actualizar el README:** la sección "Estado de las pruebas" todavía dice que la conexión real no está verificada, pero los commits `844c5f9` y `bc56207` ya corrigen problemas encontrados con el carro real.

## Fase 1. Datos listos para análisis

- Contrato `tg-ai/1` ([0001](../adr/0001-contrato-de-datos-para-ia.md)): separar la fuente del voltaje (ECU o adaptador), columna `t_s`, guardar `ATI`, protocolo y PID soportados en la sesión, perfil del vehículo editable. Migración de Room v6.
- Clasificador de calidad para el resto de métricas ([0004](../adr/0004-calidad-de-lectura-por-pid.md)): `coolant_flag`, `rpm_flag`, `speed_flag`, `atf_flag`.
- Fixtures: 2 o 3 viajes reales del Mazda exportados y anonimizados para pruebas (decisión abierta).

## Fase 2. Prediagnóstico sin red

- Reglas R1 a R9 y pantalla de prediagnóstico en Historial ([spec](ia-prediagnostico.md)).
- Gemini Nano opcional si el teléfono está en la lista ([0002](../adr/0002-ia-local-prediagnostico.md)). Requiere subir Kotlin de 2.1.0 a 2.3 o más.

## Fase 3. Nube con llave del usuario

- Interfaz de proveedor, llave en Android Keystore, consentimiento por envío, topes de costo, Claude y OpenAI ([0003](../adr/0003-proveedor-nube-api-key.md)).
- Primer uso del permiso `INTERNET`: actualizar README y ficha de distribución.

## Fase 4. Núcleo compartido

- Extraer `:core-obd` (JVM puro) y `:core-bluetooth` sin cambiar el comportamiento de ThermoGuard ([0005](../adr/0005-producto-talleres-app-o-modo.md)).
- Lista blanca como `ReadOnlyPolicy` ampliada con modos 02, 06, 09 y 0A ([0006](../adr/0006-solo-lectura-vs-borrado-dtc.md)).
- Perfiles de PID de marca en JSON; el ATF pasa a ser el primer perfil ([0007](../adr/0007-adaptadores-y-protocolos.md)).

## Fase 5. App para talleres v1

En este orden, cada paso usable por sí solo ([spec](scanner-talleres-prueba-de-ruta.md)):

1. Orden de trabajo, VIN por `0902`, escaneo previo y posterior (DTC, permanentes, freeze frame, readiness, modo 06).
2. Registro multi-PID en formato largo con clasificación de calidad.
3. Prueba de ruta por fases con marcadores.
4. Informe PDF.
5. Comparación antes y después.
6. Prediagnóstico de taller (reglas, luego IA con el contrato extendido).

## Fase 6. Adaptadores

- Identificación de OBDLink (STN) y vLinker; transporte BLE ([0007](../adr/0007-adaptadores-y-protocolos.md)).
- Casos de protocolos no CAN en el simulador; prueba con un carro no CAN si aparece uno.

## Después (sin fecha)

- Borrado de códigos en la app de talleres con las condiciones de [0006](../adr/0006-solo-lectura-vs-borrado-dtc.md#condiciones-para-reconsiderar-el-borrado-v2), como ADR nuevo.
- LiteRT-LM con Gemma para teléfonos sin Gemini Nano.
- Comparación entre viajes y tendencias de largo plazo en ThermoGuard.
