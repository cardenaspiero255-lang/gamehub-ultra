# GameHub Ultra — automatización CAR y política de integración

## Política de autofusión

Mergify puede fusionar mediante squash únicamente PRs ordinarios de código y pruebas Android cuando todos los controles se cumplen en el HEAD actual. La regla exige:

- destino `main`, PR no draft, sin conflictos y sin fork;
- cero hilos sin resolver y cero revisiones con cambios solicitados;
- cero checks fallidos, pendientes, obsoletos, cancelados o agotados por timeout;
- los tres checks nativos de GameHub en éxito: `build`, `coverage` y `quality`.

No se utiliza ningún check, workflow, motor, reviewer ni herramienta de Ultra Sentinel. Tampoco se acepta procedencia basada en etiquetas, identidad del autor, aprobación simulada ni `extends` externo.

## Alcance excluido de la autofusión

Cualquier cambio que incluya uno de estos grupos queda fuera de Mergify y requiere revisión/fusión manual bajo la delegación permanente del propietario:

- `.github/`, `.githooks/`, `.mergify.yml`;
- `supabase/`, `control-center/`, `scripts/`, `tools/`;
- Gradle, wrapper, `baseline-profile/`, manifiesto Android y recursos XML de seguridad;
- `package.json` y `package-lock.json`;
- adaptadores de autenticación, OAuth, cuentas y tiendas;
- `README.md` y `docs/SECURITY.md`.

Los cambios mixtos también quedan excluidos. No se desactivan branch protections, no se saltan checks y no se generan aprobaciones o revisiones artificiales.

## Protección de rama: requisito administrativo pendiente

La protección actual de `main` todavía exige checks de Ultra Sentinel que esta retirada elimina. GitHub rechazó la integración del PR #279 por esos checks requeridos. Un administrador debe actualizar una sola vez los required status checks de `main`: retirar los contextos Sentinel obsoletos y conservar los checks nativos actuales `build`, `coverage` y `quality` (y cualquier revisión humana requerida como regla de aprobación, no como un workflow Sentinel inexistente).

La integración GitHub conectada puede modificar código y PRs, pero no tiene permiso de lectura/escritura para el endpoint de branch protection. No se debe declarar resuelto este requisito hasta verificar el ajuste en GitHub Settings.

## Pruebas y mantenimiento

`tests/automerge_policy.test.cjs` valida la política real, las tres verificaciones requeridas, las condiciones fail-closed, las rutas privilegiadas y configuraciones adversariales. El workflow `Mergify Policy Regression` ejecuta estas pruebas. Toda modificación de `.mergify.yml` debe actualizar y pasar estas pruebas.

## Automatización CAR y certificación

La política de Mergify no demuestra que el despachador CAR funcione de extremo a extremo. Webhook, asignación de agente, ejecución, validación, cierre y despacho del siguiente CAR deben verificarse con evidencia real; no se infieren de que exista una Edge Function o un workflow.

Cada CAR conserva TDD, Android Build, lint/calidad, JaCoCo de parche ≥90 % y revisiones aplicables en el SHA exacto. La integración técnica no equivale a certificación física. La campaña física conjunta continúa después de CAR-69.
