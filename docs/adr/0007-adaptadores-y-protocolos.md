# 0007. Soporte de adaptadores y protocolos

- Estado: propuesto
- Fecha: 2026-12-05
- Decisores: Brayan Villalobos
- Relacionados: [0004](0004-calidad-de-lectura-por-pid.md), [0005](0005-producto-talleres-app-o-modo.md), [0006](0006-solo-lectura-vs-borrado-dtc.md), [roadmap](../specs/roadmap.md)

## Contexto y problema

Lo que hay hoy:

- **Transporte:** solo Bluetooth clásico SPP con dispositivos ya emparejados (`BluetoothObdTransport`, UUID `00001101-...`). El README avisa que los adaptadores BLE no son compatibles. `ObdTransport` (abrir, escribir, leer con timeout, cerrar) ya abstrae el canal: el simulador lo implementa.
- **Protocolo:** `Elm327Client.initialize` manda `ATZ, ATE0, ATL0, ATS0, ATH0, ATSP0, 0100` y luego `ATDPN`. Con `ATDPN` decide `isCan` (protocolos 6 a 9) e `is11BitCan` (6 y 8). `ATSP0` obliga a una búsqueda automática en cada conexión; con el motor encendido esa búsqueda a veces falla (pendiente del [roadmap](../specs/roadmap.md)).
- **No CAN:** `DtcDecoder.parse` ya maneja el formato de protocolos antiguos (tres pares por línea, relleno `0000`); el resto del parser también acepta respuestas sin cabeceras. Nunca se ha probado con un carro no CAN.
- **Clones:** el cliente ya tolera bytes nulos, prompts duplicados (`discardPending`), respuestas tardías (`resync`) y varios módulos contestando el mismo PID (`0131`).
- **PID de marca:** un solo DID (`1E1C`, Mazda/Ford, modo 22) metido directamente en `Metric.ATF_TEMP`, `Elm327Client.ATF_HEADERS` y la lista blanca.

El escáner para talleres ([spec](../specs/scanner-talleres-prueba-de-ruta.md)) va a ver muchos carros, adaptadores y protocolos.

## Factores de decisión

- Mantener funcionando el ELM327 clon que Brayan ya tiene.
- Cubrir los adaptadores que usan los talleres (OBDLink, vLinker) y los BLE, que dominan en iPhone y algunos Android.
- No meter lógica de marca en el núcleo; los DID de marca deben ser datos revisables, no código.
- Seguir con la garantía de solo lectura ([0006](0006-solo-lectura-vs-borrado-dtc.md)).

## Decisión

### 1. Familias de adaptador

| Familia | Qué se hace | Fuente |
|---|---|---|
| ELM327 clon (v1.5, v2.1 falsos) | Sigue siendo la base. Se detecta con `ATI` y se guarda la cadena en la sesión ([0001](0001-contrato-de-datos-para-ia.md)). No se confía en la versión que reporta. Se mantienen las tolerancias actuales y se agrega una lista de "comandos que el clon no soporta" aprendida en ejecución (respuesta `?`). | Comportamiento observado en el código actual. |
| OBDLink (chip STN, compatible ELM327) | Funciona con el mismo cliente. Se detecta por `ATI`/`STI` y, si es STN, se puede subir la velocidad de sondeo (el `PollingScheduler` ya se adapta a la latencia medida). `STI` se agrega a la lista blanca como comando de identificación. Los comandos ST de escritura persistente quedan fuera. | MX+, MX y LX usan Bluetooth clásico 3.0; el CX usa BLE 5.1 ([OBDLink FAQ](https://www.obdlink.com/faq/), [notas del CX](https://support.obdlink.com/support/solutions/articles/43000746707-obdlink-cx-adapter-notes)). Que el MX+ use el chip STN2255 lo dice un revendedor, **sin verificar** con el fabricante. |
| vLinker (Vgate) | Mismo cliente ELM327. El MC+ es de modo dual: en Android se empareja por SPP como "vLinker MC" o "vLinker MC-Android"; su nombre BLE aparece como "vLinker MC-IOS". | [Página del vLinker MC+](https://vgatemall.com/products-detail/i-5/) (oficial), [foro de Vgate](https://forum.vgatemall.com/printthread.php?tid=6643) (foro del fabricante, contenido de usuarios). Que el MC+ sea BT 3.0 + BLE 4.0 lo dice un listado de Newegg, **sin verificar**. |
| Wi-Fi ELM327 | Fuera de la v1. | |
| J2534 / USB | Fuera de alcance (Android). | |

### 2. BLE además de Bluetooth clásico

- Nuevo `BleObdTransport : ObdTransport` en `:core-bluetooth` ([0005](0005-producto-talleres-app-o-modo.md)). `Elm327Client` no cambia: el contrato de bytes y prompt `>` es el mismo.
- Descubre el servicio y las características de escritura y notificación por el GATT del dispositivo. No hay un UUID estándar de "serie BLE": cada fabricante usa el suyo (FFF0/FFE0 son comunes en clones, **sin verificar**). Se guarda el par servicio y característica que funcionó por dispositivo.
- Escritura en trozos de tamaño MTU menos la cabecera y sin "queued writes", como pide OBDLink para el CX ([notas del CX](https://support.obdlink.com/support/solutions/articles/43000746707-obdlink-cx-adapter-notes)).
- Requiere `BLUETOOTH_SCAN` (Android 12+) para descubrir; hoy la app no lo pide a propósito (README). Se pide solo al elegir "Agregar adaptador BLE", con `neverForLocation`. Ojo: el commit `844c5f9` ya tuvo que quitar un `cancelDiscovery` que exigía `BLUETOOTH_SCAN`; el transporte clásico debe seguir sin pedirlo.
- El inicio automático de ThermoGuard (disparado por el Bluetooth del carro) no cambia.

### 3. Protocolos y recuerdo del protocolo

Protocolos del ELM327 para `ATSPn` (según la [hoja de datos del ELM327](https://www.elmelectronics.com/wp-content/uploads/2016/07/ELM327DS.pdf); no se pudo extraer el texto del PDF al redactar, así que la tabla es **sin verificar** contra esa versión): 1 SAE J1850 PWM, 2 SAE J1850 VPW, 3 ISO 9141-2, 4 ISO 14230-4 KWP (inicio de 5 baudios), 5 ISO 14230-4 KWP (inicio rápido), 6 ISO 15765-4 CAN 11 bits 500 kbaud, 7 CAN 29 bits 500 kbaud, 8 CAN 11 bits 250 kbaud, 9 CAN 29 bits 250 kbaud, A SAE J1939, B y C configurables.

Decisión:

- Tras la primera conexión exitosa se guarda el número que devuelve `ATDPN` (sin la `A` de automático) **por adaptador y por vehículo**.
- En la siguiente conexión se usa `ATSPAn` (automático empezando por `n`), no `ATSP0`. Si `0100` falla, se cae a `ATSP0` y se actualiza lo guardado. `ATSPAn` se prefiere a `ATSPn` fijo porque, si el usuario cambia de carro con el mismo adaptador, sigue buscando.
- La lista blanca acepta `ATSP0` a `ATSP9`, `ATSPA0` a `ATSPA9` y `ATDP`. J1939 (`A`) queda fuera (vehículos pesados).
- Los protocolos no CAN (1 a 5) se soportan con lo que ya hace el parser, pero **no hay forma de probarlos hoy**: se agregan casos al simulador (`MockObdTransport`) con respuestas reales de esos protocolos y se marca "no probado en vehículo" en la app hasta tener un carro de prueba.
- Lectura de DID con cabeceras físicas (`readDid`) sigue limitada a CAN de 11 bits, como hoy.

### 4. PID extendidos por marca como perfiles

El ATF del Mazda pasa de código a un **perfil** de datos:

```json
{
  "profile": "mazda-ford-tcm-atf",
  "version": 1,
  "applies_to": {"make": ["Mazda", "Ford"], "protocols": ["6", "8"]},
  "verified": false,
  "source": "comunidad; validar contra FORScan",
  "reads": [
    {"id": "ATF_TEMP", "label": "Temp. ATF", "unit": "°C", "mode": "22", "did": "1E1C",
     "headers": ["7E1", "7E0"], "formula": "(s8(A)*256+B)/16", "valid_range": [-40, 160], "interval_ms": 5000}
  ]
}
```

- Perfiles en `assets/profiles/*.json`, versionados en el repo y revisados por PR. La app no descarga perfiles de internet.
- Las fórmulas se limitan a un evaluador mínimo de expresiones sobre bytes (`A`, `B`, `C`, `D`, `s8()`, `+ - * /`), sin código arbitrario.
- La lista blanca acepta `22` + DID solo si el DID está en un perfil cargado, y solo con las cabeceras de ese perfil.
- Cada perfil declara `verified`. Los no verificados se muestran con la etiqueta "fórmula sin confirmar", como hoy el ATF en el README.
- El usuario elige marca y modelo en el perfil del vehículo; el perfil se prueba al conectar (como hoy `probeAtf`) y se guarda qué lecturas respondieron.

## Consecuencias

Positivas:
- Conexiones más rápidas y más fiables con el motor encendido (resuelve un pendiente del roadmap).
- Agregar un DID de otra marca es un PR de un JSON, sin tocar el cliente.
- BLE abre la puerta a adaptadores que hoy no funcionan, sin tocar `Elm327Client`.

Negativas:
- BLE trae permisos nuevos, descubrimiento de servicios por dispositivo y más superficie de prueba.
- Un evaluador de fórmulas es código nuevo con riesgo; necesita pruebas por cada perfil.
- Sin carros no CAN a mano, ese soporte queda declarado pero no probado.

## Decisiones abiertas

- ¿Qué adaptadores tiene o piensa comprar Brayan para probar (OBDLink MX+, vLinker MC+, algún BLE)?
- ¿Hay un carro no CAN (anterior a 2008) disponible para pruebas?
