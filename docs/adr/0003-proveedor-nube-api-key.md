# 0003. Proveedor en la nube con API key del usuario (Claude u OpenAI)

- Estado: propuesto
- Fecha: 2026-12-05
- Decisores: Brayan Villalobos
- Relacionados: [0001](0001-contrato-de-datos-para-ia.md), [0002](0002-ia-local-prediagnostico.md), [spec de prediagnóstico](../specs/ia-prediagnostico.md)

## Contexto y problema

El prediagnóstico local ([0002](0002-ia-local-prediagnostico.md)) no está disponible en todos los teléfonos y un modelo pequeño razona peor sobre series de tiempo. Algunos usuarios (y talleres) querrán usar un modelo grande en la nube con **su propia API key** de Anthropic u OpenAI. ThermoGuard no tiene backend, cuentas ni facturación, y hoy funciona sin internet: el manifiesto no pide `INTERNET` y la app está pensada para no depender de la red.

Dos hechos condicionan el diseño:

- Anthropic y OpenAI desaconsejan poner API keys en apps cliente. OpenAI: "Never deploy your key in client-side environments like browsers or mobile apps" ([OpenAI, buenas prácticas](https://help.openai.com/en/articles/5112595-best-practices-for-api-key-safety)). Anthropic pide mantener las llaves fuera del código del cliente y llamar a la API desde un backend propio ([Anthropic, autenticación](https://platform.claude.com/docs/en/manage-claude/authentication); cita tomada de un resumen de búsqueda, **sin verificar** en la página). Esas recomendaciones apuntan a una llave **del desarrollador** empaquetada en el APK. Aquí la llave es del usuario, la pega él mismo y solo vive en su teléfono. Ninguno de los dos proveedores trata ese caso (BYOK) explícitamente: el riesgo residual es que la llave quede expuesta si el teléfono está comprometido, y el usuario debe saberlo.
- Android recomienda guardar llaves con Android Keystore y cifrar los secretos ([Android, consejos de seguridad: API keys](https://developer.android.com/privacy-and-security/security-tips)). Jetpack Security (`EncryptedSharedPreferences`, `MasterKey`) quedó **deprecado** en `security-crypto` 1.1.0 a favor de las API de la plataforma ([notas de versión de security-crypto](https://developer.android.com/jetpack/androidx/releases/security)).

## Factores de decisión

- La llave nunca debe aparecer en el CSV, en Room, en logs, en `lastRaw` de diagnóstico, en capturas ni en copias de seguridad.
- Consentimiento explícito por envío, mostrando exactamente qué sale.
- Una sola interfaz para reglas, local, Claude y OpenAI.
- Costo acotado y predecible; la app no debe gastar sin que el usuario lo vea.
- Sin red, la app sigue funcionando igual que hoy.

## Opciones consideradas

1. Backend propio de ThermoGuard que guarda una llave del desarrollador y cobra o limita.
2. Llave del usuario guardada en el teléfono, llamada directa al proveedor (elegida).
3. Solo "copiar el prompt": la app arma el texto y el usuario lo pega en la app del proveedor.

La opción 1 contradice el diseño sin cuentas ni servidores y crea un costo operativo. La 3 se mantiene como respaldo sin llave (ver Decisión) pero no da salida estructurada verificable.

## Decisión

Opción 2, con la opción 3 como alternativa siempre disponible.

### Interfaz común de proveedor

```kotlin
interface PrediagnosisProvider {
    val id: ProviderId                    // RULES, LOCAL, CLAUDE, OPENAI
    val needsNetwork: Boolean
    suspend fun availability(): Availability   // READY, NEEDS_KEY, NEEDS_DOWNLOAD, UNSUPPORTED, OFFLINE
    suspend fun estimate(input: TgAiPayload): CostEstimate   // tokens de entrada, tope de salida, costo aproximado
    suspend fun run(input: TgAiPayload, limits: Limits): PrediagnosisResult
}
```

- `TgAiPayload` es el JSON `tg-ai/1` de [0001](0001-contrato-de-datos-para-ia.md). Ningún proveedor recibe otra cosa.
- `PrediagnosisResult` es el formato de salida de la [spec](../specs/ia-prediagnostico.md) (hallazgos, severidad, evidencia, siguiente prueba), validado en el teléfono. Si la respuesta no valida, se reintenta una vez y luego se muestra "respuesta inválida del proveedor", nunca texto sin validar como si fuera un hallazgo.
- Las reglas sin LLM (`RULES`) siempre corren primero y su resultado se muestra aunque el proveedor falle.
- Llamadas HTTP con el cliente que ya traiga el proyecto o `HttpURLConnection`; no se agrega un SDK por proveedor (dos endpoints, un JSON cada uno).

### Modelos vigentes (consultado el 2026-12-05)

| Proveedor | Modelo sugerido por defecto | Precio entrada / salida por 1M tokens | Alternativa | Fuente |
|---|---|---|---|---|
| Anthropic | `claude-haiku-5-5` | US$0,10 / US$0,50 (prompts de hasta 100K tokens) | `claude-sonnet-5-5`, US$2 / US$10 | [Modelos](https://platform.claude.com/docs/en/about-claude/models/overview), [Precios](https://platform.claude.com/docs/en/about-claude/pricing) |
| OpenAI | `gpt-6-luna` | US$0,10 / US$0,50 | `gpt-6.1-terra`, US$1 / US$5; `gpt-6.2-sol`, US$2 / US$10 | [Modelos](https://developers.openai.com/api/docs/models), [Precios](https://developers.openai.com/api/docs/pricing) |

- Salida estructurada: Anthropic con `output_config.format` de tipo `json_schema` ([structured outputs](https://platform.claude.com/docs/en/build-with-claude/structured-outputs)); OpenAI con la Responses API y `text.format` de tipo `json_schema` con `strict: true` ([structured outputs](https://developers.openai.com/api/docs/guides/structured-outputs)). OpenAI recomienda la Responses API para proyectos nuevos ([migración](https://developers.openai.com/api/docs/guides/migrate-to-responses)).
- Ambos aceptan solo un subconjunto de JSON Schema (por ejemplo, Anthropic no admite `oneOf` ni esquemas recursivos y exige `additionalProperties: false`). El esquema de salida de la spec se escribe dentro de ese subconjunto común y los rangos (`minimum`, `maximum`) se validan en el teléfono.
- El usuario puede escribir otro ID de modelo. La lista de la app es solo una sugerencia y se actualiza con cada versión; los precios cambian y se muestran como "aproximado, revisa la página del proveedor".
- Con un viaje típico (6.000 tokens de entrada, 1.500 de salida, ver [0001](0001-contrato-de-datos-para-ia.md)) el costo con los modelos sugeridos es del orden de US$0,0014 por prediagnóstico (cálculo propio con los precios de la tabla).

### Almacenamiento de la llave

- Una clave AES-256 en `AndroidKeyStore` (`KeyGenParameterSpec` con `BLOCK_MODE_GCM`, `ENCRYPTION_PADDING_NONE`, sin exportar), creada al guardar la primera llave ([Android Keystore](https://developer.android.com/privacy-and-security/keystore)). StrongBox se intenta si `FEATURE_STRONGBOX_KEYSTORE` existe y, si falla con `StrongBoxUnavailableException`, se usa el TEE (misma página).
- La API key se cifra con esa clave (IV aleatorio por escritura) y el texto cifrado se guarda en un DataStore aparte (`secrets.preferences_pb`), no en `AppPreferences`. El patrón "clave del Keystore que cifra un valor en DataStore" es JCA estándar; la página del Keystore no lo muestra como ejemplo (**sin verificar** como guía oficial). Android sugiere además Tink para cifrar llaves guardadas ([consejos de seguridad](https://developer.android.com/privacy-and-security/security-tips)); se evalúa en la implementación si vale la dependencia frente a 30 líneas de JCA.
- No se usa `EncryptedSharedPreferences` (deprecado).
- Copias de seguridad: el manifiesto ya tiene `android:allowBackup="false"`. Aun así, se agregan `dataExtractionRules` (Android 12+) y `fullBackupContent` que excluyen el DataStore de secretos, porque en algunos fabricantes `allowBackup="false"` no impide la transferencia entre dispositivos ([Auto Backup](https://developer.android.com/identity/data/autobackup)). Las claves del Keystore no viajan en las copias, así que un texto cifrado restaurado sería inservible (**sin verificar** en un equipo real).
- Acceso a la llave fuera del hilo principal (el Keystore no debe usarse en el hilo principal, misma página del Keystore).
- La llave se muestra enmascarada (`sk-...abcd`), se puede borrar y se borra sola al desinstalar.
- Se recomienda al usuario crear una llave dedicada con límite de gasto en la consola del proveedor; la app enlaza a esa página.

### Dónde nunca aparece la llave

- No en Room, en el CSV ni en el JSON `tg-ai`.
- No en logs: el cliente HTTP no registra cabeceras ni cuerpos; `Log` nunca recibe la llave. Prueba unitaria que construye la solicitud con una llave falsa y verifica que la cadena no aparece en ningún `toString()` de los objetos que se registran.
- No en la pantalla de Diagnóstico ni en reportes de fallos.
- La pantalla donde se pega la llave usa `FLAG_SECURE` para que no salga en capturas ni en recientes.

### Consentimiento antes de cada envío

1. El usuario toca "Analizar con Claude" (u OpenAI) en un viaje.
2. Se muestra una hoja con: proveedor y modelo, tokens estimados y costo aproximado, lista legible de lo que se envía (vehículo, adaptador sin MAC ni nombre, resumen, N ventanas de muestras, DTC) y un botón "Ver JSON completo" con el texto exacto.
3. Solo "Enviar" dispara la solicitud. No hay casilla de "no volver a preguntar" en la v1.
4. El JSON enviado y la respuesta se guardan localmente con el viaje (auditoría), nunca la llave.

Nada se envía en segundo plano, al cerrar el viaje ni desde el servicio de monitoreo.

### Límites de costo y tokens

- Tope de entrada: 6.000 tokens por solicitud (recorte por ventanas, [0001](0001-contrato-de-datos-para-ia.md)). Tope de salida: 1.500 tokens (`max_tokens` o `max_output_tokens`).
- Tope mensual configurable en la app (por defecto US$1), calculado con el uso que devuelve cada respuesta y la tabla de precios de la versión. Al llegar al tope se bloquea el envío hasta que el usuario lo suba. Es una estimación: el límite real está en la consola del proveedor.
- Un intento y un reintento por respuesta inválida; ningún reintento automático por 429 o 5xx (se muestra el error y el usuario decide).

### Sin red

- `availability()` devuelve `OFFLINE` y el botón de nube se muestra deshabilitado con "sin conexión"; reglas y modelo local siguen.
- No hay cola de envíos pendientes en la v1: un envío diferido rompería el consentimiento "en el momento".
- Se agrega el permiso `INTERNET` (normal, sin diálogo). Es el primer uso de red de la app; el README y la ficha de la tienda deben decirlo.
- Respaldo sin llave: "Copiar para otro asistente" copia al portapapeles el prompt base y el JSON (opción 3).

## Consecuencias

Positivas:
- Sin servidores ni costos fijos para ThermoGuard. El usuario controla su gasto y su proveedor.
- Mismo contrato y mismo formato de salida que el modo local; la UI no cambia por proveedor.

Negativas:
- La app pasa a tener permiso `INTERNET`. Hay que cuidar que ningún otro componente lo use.
- La llave en el teléfono es un riesgo que el usuario asume; se explica en la pantalla de configuración.
- La lista de modelos y precios envejece: se revisa en cada versión.

## Decisiones abiertas

- ¿Modelo por defecto el más barato (Haiku 5.5 / `gpt-6-luna`) o el intermedio (Sonnet 5.5 / `gpt-6.2-sol`)? Recomendado: el barato por defecto, con una opción "análisis detallado" que use el intermedio. Hay que medirlo con los casos de la spec.
- ¿Tope mensual por defecto de US$1?
- ¿Tink o JCA directo para el cifrado?
