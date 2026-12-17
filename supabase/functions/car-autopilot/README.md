# CAR Autopilot — webhook GitHub → Supabase → Copilot (función desplegada; E2E pendiente)

## Contrato de seguridad

- Solo procesa eventos `issues.closed` firmados por GitHub con `X-Hub-Signature-256`, tamaño <=128 KiB, ID inmutable de repositorio y emisor verificables, CAR del propietario con `car:active`, estado `completed` y cierre reciente.
- **No confía en el cierre manual**: consulta a GitHub y exige un PR `CAR-N` realmente fusionado a `main`, mismo número CAR, mismo repositorio, usuario de confianza y `Fixes #<número EXACTO de issue>` en el cuerpo, cerca de la fecha del cierre.
- Solo selecciona un issue `car:ready` creado por el propietario. Relee el issue antes de actuar. Si hay otro CAR activo, datos ambiguos o resultados truncados, falla cerrado.
- **Una reserva transaccional y duradera** en Supabase (tabla/RPC del archivo `supabase/migrations/20261013180000_car_autopilot_dispatch.sql`) se obtiene antes de asignar el CAR. La RPC serializa las entregas con un advisory lock, registra el CAR más recientemente asignado y rechaza eventos duplicados/retrasados. Si faltan migración o credenciales, **NO asigna nada**. No se almacena información privada de los issues.
- Si GitHub confirma la asignación pero falla el etiquetado o viceversa, se conserva la reserva y se detiene para recuperación manual (no se repite ciegamente el despacho).
- **No fusiona PR ni modifica código**. Las reglas independientes de Mergify y la protección de main gobiernan las fusiones.

## Limitación importante de permisos de Copilot

La API de GitHub Copilot para asignar un issue a un agente **requiere un token de usuario** (PAT o GitHub App user-to-server token). GitHub documenta que un PAT de granularidad fina debe tener **Metadata:read y Actions, Contents, Issues y Pull requests:read/write**, incluso aunque este webhook invoque solo el endpoint de asignación. Ver https://docs.github.com/en/copilot/how-tos/use-copilot-agents/cloud-agent/use-cloud-agent-via-the-api.

Por eso **NO ES CORRECTO** decir que un token `Issues:write` basta ni que una credencial para el servicio nunca podría modificar código. Por seguridad, usa una identidad GitHub específica, credencial de corta duración si es posible, limitada a este único repositorio, sin compartirla en chats ni en archivos. La autorización de esos permisos sensibles requiere una decisión consciente del propietario antes de desplegar. Usa el secreto `CAR_GITHUB_COPILOT_USER_TOKEN`.

## Estado de despliegue y verificación operativa

- **PR #195 ya está fusionado** por squash a `main` (`887cc487d7b8e82b133dc4e4701ac4fff185b5df`). Su agente `gamehub-car-engineer` está en `main`. Mergify sigue desactivado y no se omiten las protecciones.
2. **La migración de reserva durable ya aparece aplicada** en el proyecto `upkmszocqiqslrxuxevx`: Supabase registra la versión `20261013220339` con nombre `car_autopilot_dispatch`. En solo lectura se verificó `car_autopilot_dispatch_state` con RLS habilitado; `anon` y `authenticated` no tienen privilegios de tabla ni EXECUTE en la RPC; `service_role` tiene SELECT/INSERT/UPDATE y EXECUTE. `car_autopilot_reserve` existe como `SECURITY INVOKER`, no `SECURITY DEFINER`. El archivo del repositorio usa versión `20261013180000`; conserva esta diferencia en el registro y no reapliques ni dupliques la migración.
3. **La Edge Function ya está desplegada**: `car-autopilot` está `ACTIVE`, versión 7, `verify_jwt=false`. Los contenidos de `index.mjs` y `handler.mjs` recuperados del proyecto son idénticos a los de `main`. No es necesario volver a desplegarla para corregir este estado documental.
4. **Verificar presencia, no revelar valores**, de `CAR_GITHUB_WEBHOOK_SECRET` y `CAR_GITHUB_COPILOT_USER_TOKEN` en Edge Function secrets. La API de solo lectura usada en esta auditoría no expone una comprobación segura de existencia; por tanto, no se afirma que estén presentes. `SUPABASE_URL` y `SUPABASE_SERVICE_ROLE_KEY` se consumen solo en backend. Nunca copiar secretos a issues, PRs, logs o chat.
5. **Verificar el webhook de GitHub en Settings → Webhooks**: URL `https://<ref-del-proyecto>.supabase.co/functions/v1/car-autopilot`, content type JSON, SSL verification habilitado y evento **Issues** únicamente. La interfaz GitHub disponible no permitió leer la colección de webhooks, por lo que su existencia/configuración y las entregas recientes siguen sin verificar.
6. **Crear las etiquetas de cola** `car:active`, `car:ready` y `car:blocked` en GitHub Settings → Labels. No existen en el repositorio al momento de esta auditoría. #281 es el issue individual CAR-59, pero solo tiene la etiqueta genérica `enhancement`.
7. Verificar que Copilot cloud coding agent está habilitado y que el token de usuario `CAR_GITHUB_COPILOT_USER_TOKEN` tiene los permisos documentados y alcance restringido a este repositorio. El token requiere Metadata:read y Actions, Contents, Issues y Pull requests read/write; no compartirlo en chat. El propietario debe preparar manualmente el primer CAR activo y asignar el agente; solo entonces el webhook puede despachar el siguiente `car:ready`.
8. Ejecutar una prueba end-to-end controlada: cierre manual sin merge no activa el sucesor; CAR fusionado activa exactamente uno; dos webhooks paralelos no duplican; secretos incorrectos fallan cerrado. No se ha ejecutado una entrega real ni una asignación Copilot durante esta auditoría.

## Tests y límites

Pruebas unitarias: `node --test supabase/functions/car-autopilot/handler.test.mjs supabase/functions/car-autopilot/index.test.mjs`; workflow GitHub Actions `CAR Autopilot Webhook Tests`. Ese workflow también verifica el entrypoint, analiza `supabase/config.toml` con Python `tomllib` y ejecuta el SQL de migración y el contrato `ledger.test.sql` sobre PostgreSQL efímero local, comprobando RLS, permisos y resistencia a replays. Los títulos CAR malformados se rechazan mediante pruebas adversariales. Estas pruebas **no equivalen** a un despliegue ni a validar un token real de Copilot. La función no corrige PR fallidos por sí sola: esa labor queda para el agente Copilot y el seguimiento horario. Si la migración no existe o GitHub rechaza el token, no hay despacho, que es el comportamiento seguro.

## Estado operativo verificado — 17/12/2026

- PR #195 (agente CAR), PR #196 (webhook CAR) y PR #194 (Family Hunter) están fusionados en `main`.
- En el SHA de integración `f940cbaec9825e86bc2b6d0264b0d2030308e9369`, **CAR Autopilot Webhook Tests** (run `38473206391`) y **Supabase Edge Tests** (run `38473206119`) terminaron en éxito. Esos tests validan código, no un evento real de GitHub.
- En Supabase, `car-autopilot` está ACTIVE v7 con `verify_jwt=false`; `index.mjs` y `handler.mjs` coinciden byte por byte con `main`.
- La migración `car_autopilot_dispatch` figura aplicada en la versión `20261013220339`. La tabla tiene RLS y se verificaron los permisos/RPC descritos arriba.
- La presencia de `CAR_GITHUB_WEBHOOK_SECRET` y `CAR_GITHUB_COPILOT_USER_TOKEN` no fue verificada; sus valores no fueron consultados. La configuración del webhook GitHub tampoco fue verificable con la interfaz disponible.
- Las etiquetas `car:active`, `car:ready` y `car:blocked` no existen; no hay una cola individual CAR lista. #281 es CAR-59, solo con `enhancement`.
- La automatización diaria de ChatGPT «Avanzar GameHub hasta CAR-68» está habilitada en `America/Santiago`; no es un worker continuo y no sustituye el webhook.

**Conclusión:** código, despliegue básico y migración/RPC están presentes; la activación E2E aún no está demostrada. No afirmar despacho automático hasta verificar secretos, webhook, etiquetas, asignabilidad Copilot y una prueba real de extremo a extremo.
