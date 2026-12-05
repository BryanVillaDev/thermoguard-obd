# 0005. Producto para talleres: app nueva o modo dentro de ThermoGuard

- Estado: propuesto
- Fecha: 2026-12-05
- Decisores: Brayan Villalobos
- Relacionados: [0006](0006-solo-lectura-vs-borrado-dtc.md), [0007](0007-adaptadores-y-protocolos.md), [spec de talleres](../specs/scanner-talleres-prueba-de-ruta.md), [roadmap](../specs/roadmap.md)

## Contexto y problema

Se quiere un escáner generalista para que un taller haga pruebas de ruta guiadas ([spec](../specs/scanner-talleres-prueba-de-ruta.md)). Comparte con ThermoGuard la parte difícil, ya probada con el Mazda 3:

- `core/obd`: `ObdTransport`, `Elm327Client` (un comando a la vez, resincronización, cabeceras para el DID del ATF, lista blanca de solo lectura), `Elm327Parser`, `PidDecoder`, `SupportedPids`, `DtcDecoder`, `ReconnectBackoff`.
- `core/bluetooth/BluetoothObdTransport` (SPP).
- `core/telemetry`: `PollingScheduler`, `TripDistance`, `VehicleOffDetector`.
- `simulation/MockObdTransport`.

Pero los productos son distintos:

| | ThermoGuard | Escáner para talleres |
|---|---|---|
| Usuario | Conductor, su propio carro | Técnico, muchos carros por día |
| Uso | Monitoreo pasivo, servicio en primer plano, overlay, inicio automático | Sesiones guiadas con orden de trabajo, marcadores, informe PDF |
| PID | 8 métricas + 1 DID | 20 o más PID, modos 02, 06, 09, perfiles por marca |
| Promesa | "Estrictamente de lectura" (README) | Lectura en v1; borrado de códigos posible después ([0006](0006-solo-lectura-vs-borrado-dtc.md)) |
| Datos | Viajes personales | Datos de clientes del taller |

Hoy el repo es un solo módulo `:app` ("Un solo módulo, MVVM con repositorios, sin Hilt", README).

## Factores de decisión

- No romper ni complicar ThermoGuard, que ya funciona y tiene pendientes propios ([roadmap](../specs/roadmap.md)).
- Reusar `core/obd` sin copiar y pegar (los arreglos del parser y de los clones deben llegar a los dos).
- Mantener la promesa de solo lectura de ThermoGuard aunque el producto de talleres algún día borre códigos.
- Permisos, ficha de tienda y público distintos.
- Esfuerzo de un solo desarrollador.

## Opciones consideradas

1. **Una sola app con modos** ("Conductor" y "Taller") en el mismo APK.
2. **Dos apps en el mismo repo que comparten un módulo Gradle `:core-obd`** (elegida).
3. **Dos repos**, publicando `core-obd` como librería (Maven local o GitHub Packages).

### 1. Una sola app con modos

- A favor: un APK, un CI, cero trabajo de módulos.
- En contra: el APK de ThermoGuard cargaría pantallas, PID y permisos (almacenamiento para PDF, posiblemente `INTERNET` para la nube) que el conductor no usa. Si el modo taller habilita el modo 04 ([0006](0006-solo-lectura-vs-borrado-dtc.md)), la lista blanca de `Elm327Client.isReadOnly` deja de ser una garantía de todo el APK y pasa a depender de un interruptor en tiempo de ejecución. La UI de `MainActivity` (279 líneas) y el servicio (589 líneas) crecerían con ramas por modo.

### 2. Dos apps, un módulo compartido

- `:core-obd` como módulo **Kotlin/JVM puro** (sin Android): `ObdTransport`, `Elm327Client`, `ElmResponse`, `Pids`, `DtcDecoder`, `ReconnectBackoff`, `PollingScheduler`, y el futuro `ReadingQualityClassifier` ([0004](0004-calidad-de-lectura-por-pid.md)). Hoy esos archivos no importan nada de Android, así que el corte es limpio y sus pruebas JUnit se mueven con ellos.
- `:core-bluetooth` (Android library): `BluetoothObdTransport` y, más adelante, el transporte BLE ([0007](0007-adaptadores-y-protocolos.md)).
- `:app` (ThermoGuard) y `:app-taller` dependen de esos módulos.
- La lista blanca de solo lectura se vuelve una política inyectable (`CommandPolicy`) en `:core-obd`. ThermoGuard usa `ReadOnlyPolicy` fija; `:app-taller` en v1 también. Una política que permita `04` solo existiría en `:app-taller` (nunca en `:core-obd`), así que el APK de ThermoGuard ni siquiera contiene el comando.
- A favor: cada app tiene sus permisos, ícono, nombre y ficha; los arreglos del núcleo llegan a las dos.
- En contra: refactor inicial (mover paquetes, ajustar `settings.gradle.kts`, CI que compila y prueba ambos), y la disciplina de que `:core-obd` no dependa de ninguna app.

### 3. Dos repos

- A favor: separación total.
- En contra: versionar y publicar la librería por cada arreglo del parser, para un solo desarrollador, es fricción sin beneficio hoy.

## Decisión

**Opción 2: dos apps en este repo con módulos compartidos.** Orden:

1. Extraer `:core-obd` sin cambiar comportamiento (paquetes iguales, mismas pruebas, mismo APK de ThermoGuard). PR propio; la CI (`.github/workflows/android.yml`) corre `testDebugUnitTest` y `assembleDebug` de todos los módulos.
2. Extraer `:core-bluetooth`.
3. Crear `:app-taller` con su propio `applicationId` (por ejemplo `com.thermoguard.taller`, nombre comercial abierto).
4. La IA ([0001](0001-contrato-de-datos-para-ia.md) a [0003](0003-proveedor-nube-api-key.md)) vive en un módulo `:core-ai` cuando la usen las dos apps; antes, dentro de `:app`.

No se extraen todavía Room, el motor térmico ni la UI: cada app tiene su base de datos y su pantalla. Se extrae algo más solo cuando la segunda app lo necesite de verdad.

## Consecuencias

Positivas:
- ThermoGuard sigue siendo "estrictamente de lectura" por construcción, aunque el producto de talleres evolucione.
- `:core-obd` en JVM puro compila y prueba más rápido y obliga a mantener el núcleo sin Android.
- La CI del artefacto `thermoguard-obd-debug-apk` no cambia de nombre; se agrega uno para la app de talleres.

Negativas:
- Primer PR de refactor sin valor visible para el usuario.
- Dos APK que firmar y distribuir; `keystore.properties` sirve para ambos o hay que separar alias.
- Hay que vigilar que ThermoGuard no herede dependencias del taller a través de `:core-obd`.

## Decisiones abiertas

- Nombre comercial y `applicationId` de la app para talleres.
- ¿Misma llave de firma para las dos apps?
- ¿Licencia MIT también para la app de talleres o una licencia distinta si se piensa vender?
