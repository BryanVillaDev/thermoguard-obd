# 0006. Solo lectura o borrado de códigos (modo 04) en el producto para talleres

- Estado: propuesto
- Fecha: 2026-12-05
- Decisores: Brayan Villalobos
- Relacionados: [0005](0005-producto-talleres-app-o-modo.md), [spec de talleres](../specs/scanner-talleres-prueba-de-ruta.md)

## Contexto y problema

`Elm327Client.isReadOnly` es una lista blanca: configuración AT de lectura, modo 01 de 4 caracteres, modos 03 y 07, y un único DID de modo 22 (`221E1C`) con las cabeceras `7DF`, `7E0` y `7E1`. El comentario dice "Nada de 04 (borrar), 2F ni 31". `exec` lanza `IllegalArgumentException` ante cualquier otro comando. El README lo promete: "no borra códigos, no ejecuta actuadores y no modifica la ECU".

Un taller espera poder borrar códigos después de reparar. El modo 04 de OBD-II no solo borra los DTC: también borra el freeze frame, los resultados de los monitores (vuelven a "no completado") y los datos de modo 06, y reinicia contadores como el `0131` que ThermoGuard usa para los km ([Wikipedia, OBD-II PIDs, modo 04](https://en.wikipedia.org/wiki/OBD-II_PIDs); fuente secundaria, la norma SAE J1979 no es de libre acceso).

Riesgos concretos del borrado:

- Se pierde la evidencia antes de que el técnico la guarde (freeze frame y modo 06).
- Los monitores de readiness quedan incompletos: en lugares con inspección de emisiones, el carro puede no pasar hasta completar ciclos de manejo (**sin verificar** para la normativa colombiana).
- Borrar un código no repara nada; el testigo puede volver y el cliente percibe que "lo arreglaron".
- Algunos fabricantes recomiendan borrar con el motor apagado y el contacto en ON (**sin verificar** por marca).

## Factores de decisión

- Seguridad del vehículo y del cliente del taller.
- Valor real de la v1: la spec se centra en la prueba de ruta y la comparación antes y después.
- Riesgo legal y reputacional de una app nueva que modifica el estado de la ECU.
- Simplicidad: mantener una sola regla de seguridad en `:core-obd`.

## Opciones consideradas

1. Solo lectura en la v1, borrado evaluado para la v2 (elegida).
2. Borrado en la v1 con salvaguardas.
3. Nunca borrar.

## Decisión

**Opción 1. La v1 del producto para talleres es de solo lectura.** Amplía la lista blanca con modos de lectura y nada más:

| Comando | Para qué | Riesgo |
|---|---|---|
| `0100` a `01C0` y cualquier PID `01xx` | Datos en vivo | Lectura |
| `02xx00` | Freeze frame del primer registro | Lectura |
| `03`, `07`, `0A` | DTC almacenados, pendientes y permanentes | Lectura |
| `0600`, `06xx` | Resultados de monitores (modo 06) | Lectura |
| `0902`, `0904`, `090A` | VIN, CALID, nombre de la ECU | Lectura |
| `ATSPn`, `ATDPN`, `ATI`, `AT@1`, `ATRV` | Protocolo e identificación del adaptador | Configuración del adaptador |
| `22xxxx` por perfil ([0007](0007-adaptadores-y-protocolos.md)) | DID de lectura por marca | Lectura, siempre que el DID esté en un perfil revisado |

Siguen prohibidos `04`, `08` (control de sistemas), `14` y `31` (borrado y rutinas UDS), `2E` (escritura por identificador), `2F` (control de entradas y salidas), `27` (acceso de seguridad) y `10` (sesión de diagnóstico), y cualquier comando AT que escriba en el adaptador de forma persistente (`ATPP`, `ATSD`).

La lista blanca vive en `:core-obd` como `ReadOnlyPolicy` ([0005](0005-producto-talleres-app-o-modo.md)) con una prueba por cada comando prohibido.

### Condiciones para reconsiderar el borrado (v2)

Solo si se cumplen todas y como ADR nuevo que reemplace este:

1. El escaneo previo (DTC, freeze frame, readiness y modo 06) quedó guardado y exportado en el informe antes de habilitar el botón.
2. Confirmación explícita en dos pasos con el texto de lo que se pierde (freeze frame, readiness, modo 06, contador `0131`).
3. Motor apagado (RPM igual a 0 o no disponible) y contacto en ON comprobado.
4. Se registra en la orden de trabajo quién borró, cuándo y qué códigos había.
5. La política que permite `04` vive solo en `:app-taller`, nunca en `:core-obd` ni en ThermoGuard.
6. Después del borrado se lee `03`, `07` y `0101` para dejar constancia del estado.

## Consecuencias

Positivas:
- ThermoGuard y la v1 de talleres comparten la misma garantía y la misma política.
- La comparación antes y después de la spec no corre el riesgo de borrar su propia evidencia.

Negativas:
- El taller tendrá que borrar con otra herramienta en la v1; puede ser una objeción comercial.
- Hay que ampliar la lista blanca y sus pruebas para los modos 02, 06, 09 y 0A.

## Decisiones abiertas

- ¿Es aceptable comercialmente una v1 sin borrado para los talleres a los que se apunta?
