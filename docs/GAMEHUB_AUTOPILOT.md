# GameHub Ultra — PR/CAR autopilot: estado de seguridad

## Estado actual

**La autofusión Mergify está deshabilitada deliberadamente** (`pull_request_rules: []`). La configuración original del PR #195 tenía tres problemas confirmados por Codex: no autenticaba la procedencia de cada CAR y sesión Copilot contra el HEAD, podía fusionar mientras checks aplicables seguían pendientes y omitía la aprobación humana requerida para PR draft/workflows de Copilot. No se deben describir esos riesgos como resueltos por tener cuatro checks verdes.

Las pruebas `tests/automerge_policy.test.cjs` bloquean de manera fail-closed las vías conocidas de activación de autofusión: `pull_request_rules[].actions.merge`, `actions.queue`, `merge_protections_settings.auto_merge_conditions`, variantes heredadas `auto_merge`, `queue_rules[].autoqueue` y `extends` (que puede importar reglas de otro repositorio). Se comprueba la **presencia** de cada clave, incluso con YAML `null` o `false`, y se prueban configuraciones adversariales: las pruebas no dependen solo de que la configuración actual esté vacía. Esto es una barrera de regresión; **no** es una autorización para reactivar la autofusión.

Por decisión del propietario, **Codex no se utiliza en las nuevas revisiones de este proyecto hasta nueva orden**. Esta instrucción del repositorio no revoca por sí sola la GitHub App ni su configuración de revisiones en ChatGPT; esa desconexión debe efectuarse en los paneles de administración correspondientes. No desactivar ni suplantar otros revisores para simular auditorías independientes.

Mergify instalado **no significa** que exista una política segura de autofusión. Los PR se revisan y fusionan explícitamente por el propietario una vez verificado el HEAD, la CI completa, las revisiones y las protecciones de `main`. Ningún label persistente autoriza un merge.

## Condiciones antes de reactivar cualquier autofusión

1. Demostrar mediante un verificador independiente, con credenciales limitadas, que el PR fue generado para el issue CAR autorizado por la sesión Copilot delegada y que la autorización corresponde al **SHA actual**; identidad del bot, título, rama y etiquetas no son prueba suficiente.
2. Enumerar y esperar **todos** los checks y workflows aplicables a los archivos modificados, incluyendo los que aún están `queued`, `pending` o `in_progress`; bloquear si falta evidencia, hay conflictos, hilos abiertos o revisiones P1/P2 sin corregir.
3. Respetar el paso humano de GitHub para sacar de draft y aprobar ejecución de workflows de Copilot. No afirmar que esta etapa está completamente desatendida.
4. Excluir archivos privilegiados (`.github/`, `.mergify.yml`, `supabase/`, Gradle, manifest, configuración de seguridad, scripts de despliegue) y PR del propietario. Mantener las protecciones de `main` sin bypass.
5. Crear pruebas negativas para falsificación de procedencia, nuevos commits tras aprobación, checks pendientes/faltantes, archivos mixtos, PR draft y ejecución sin aprobación humana. Exigir CI verde y revisión independiente del HEAD antes de habilitar una nueva regla.

## Secuencia acordada

PR #195 (configuración segura sin autofusión) → PR #196 (webhook CAR, tras correcciones y pruebas) → despliegue controlado Supabase → verificación Copilot/Mergify → prueba integral Family Hunter PR #194, **con fusión manual para cambios privilegiados** → CAR restantes. Hasta probar el flujo de extremo a extremo, no declarar que los CAR avanzan autónomamente.

La Edge Function `car-autopilot` está desplegada ACTIVE v7 (`verify_jwt=false`) y coincide byte por byte con `main`; la migración `car_autopilot_dispatch` figura aplicada y su tabla/RPC tiene RLS y grants restringidos a `service_role`. No se han verificado la presencia de secretos ni la configuración del webhook GitHub, y no hay prueba E2E de asignación Copilot. La tarea programada diaria de ChatGPT no es un worker continuo.


## Estado operativo verificado — 17/12/2026

- PR #195 (agente CAR), PR #196 (webhook CAR) y PR #194 (Family Hunter) están fusionados en `main`.
- Para el SHA de integración `f940cbaec9825e86bc2b6d026d74c137602bb8f8`, `CAR Autopilot Webhook Tests` (run `38473206391`) y `Supabase Edge Tests` (run `38473206119`) pasaron. Esto valida las pruebas del código, no el despliegue ni la configuración externa.
- Supabase: `car-autopilot` está ACTIVE v7 (`verify_jwt=false`) y sus dos archivos desplegados coinciden byte por byte con `main`. La migración `car_autopilot_dispatch` figura aplicada como versión `20261013220339`; RLS y permisos se verificaron en solo lectura. La presencia de secretos y la configuración de GitHub Webhooks no pudieron verificarse; no hay prueba E2E de asignación Copilot.
- En GitHub aún no existen `car:ready`, `car:active` y `car:blocked`; no hay una cola CAR individual. El issue #281 es el issue individual actual de CAR-59, pero aún no tiene etiquetas de flujo.
- La automatización programada diaria de ChatGPT «Avanzar GameHub hasta CAR-68» está habilitada en `America/Santiago`; no es un worker continuo ni reemplaza el webhook de GitHub.
- Mergify sigue con `pull_request_rules: []`. No reactivar autofusión hasta demostrar procedencia autenticada del CAR y sesión enlazada al SHA exacto, controles para checks pendientes, y handoff humano de Copilot. Branch protection sigue siendo autoridad.

## Activación pendiente — requiere intervención del propietario

1. En Supabase, confirmar mediante una comprobación de existencia (sin leer valores) que `CAR_GITHUB_WEBHOOK_SECRET` y `CAR_GITHUB_COPILOT_USER_TOKEN` están configurados para `car-autopilot` y no vencidos. No exponerlos.
2. En GitHub Settings → Webhooks, confirmar que existe el webhook con URL de `car-autopilot`, JSON, SSL verification y evento Issues únicamente; revisar las entregas recientes.
3. Crear las etiquetas `car:active`, `car:ready` y `car:blocked` en Settings → Labels. Iniciar el primer CAR manualmente como `car:active`, asignar Copilot y preparar el sucesor como `car:ready` solo cuando sus dependencias estén fusionadas.
4. Ejecutar prueba end-to-end controlada: cierre manual sin merge no despacha; CAR fusionado despacha exactamente el sucesor correcto; entregas paralelas no duplican asignaciones; secretos ausentes/incorrectos fallan cerrados.

Sin esos pasos, la secuencia CAR-59..68 puede trabajarse por PR con la automatización diaria existente, pero no se debe afirmar que el despacho GitHub→Supabase→Copilot funciona autónomamente.