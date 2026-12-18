# GameHub Ultra — automatización CAR y política de integración

## Política de autofusión

Mergify usa Merge Protections y Auto-Merge modernos, no la antigua automatización de acciones de merge:

1. **PRs ordinarios no CAR:** pueden autofusionarse mediante squash si están actualizados, no son JARVIS/roadmap legado y no tocan rutas protegidas.
2. **PRs CAR:** solo pueden autofusionarse si el título comienza por `CAR-`, el PR tiene `car:active`, no tiene `car:blocked` y no toca rutas protegidas.

Los cambios privilegiados y los PR fuera de esas categorías pueden fusionarse manualmente después de la revisión y de los gates comunes; no se autofusionan.

El gate común de todos los PR que apuntan a `main` exige:
- rama actualizada sin commits detrás (`#commits-behind = 0`), PR no draft, sin conflictos y sin fork;
- cero hilos sin resolver y cero revisiones con cambios solicitados;
- cero checks fallidos, obsoletos, cancelados o agotados por timeout;
- los tres checks nativos de GameHub en éxito: `build`, `coverage` y `quality`.

Los cambios de `.mergify.yml`, su test y su workflow exigen además el check `Mergify Policy Regression`.

La elegibilidad de Auto-Merge excluye cualquier título que contenga `CAR-`, títulos `JAR-`, ramas JARVIS/EVO/roadmap legado y cualquier ruta protegida del flujo ordinario. La rama CAR exige título que comience por `CAR-`, etiqueta `car:active` y rechaza `car:blocked`. Así, un CAR futuro no se auto-fusiona solo por pasar CI si todavía no le corresponde su turno. El propietario mantiene un único CAR activo y bloquea los sucesores hasta que el anterior esté integrado en `main`. El agente copia `car:active` del issue al PR; si no puede hacerlo, deja el PR en draft. La etiqueta de secuencia no sustituye la verificación de los gates.

No se utiliza ningún reviewer legado ni componente externo de control. No se acepta `extends` externo, identidad del autor como autorización ni aprobaciones simuladas. La etiqueta CAR no sustituye los gates ni las protecciones de rama.

## Alcance excluido de la autofusión

Cualquier cambio que incluya uno de estos grupos queda fuera de Mergify y requiere revisión/fusión manual bajo la delegación del propietario:

- `.github/`, `.githooks/`, `.mergify.yml`;
- `supabase/`, `control-center/`, `scripts/`, `tools/`;
- Gradle, wrapper, `baseline-profile/`, manifiesto Android y recursos XML de seguridad;
- `package.json` y `package-lock.json`;
- adaptadores de autenticación, OAuth, cuentas y tiendas;
- almacenes de aislamiento por cuenta: `ConnectedGameAccountsStore.kt`, `SteamAccountVisibilityPolicy.kt` y `StoreLibraryStore.kt`;
- `README.md` y `docs/SECURITY.md`.

Los cambios mixtos también quedan excluidos. No se desactivan branch protections, no se saltan checks y no se generan aprobaciones o revisiones artificiales. CAR-60 toca almacenamiento de cuentas y biblioteca por cuenta, por lo que permanece en revisión/fusión manual.

## Activación necesaria en Mergify y GitHub

Mergify debe tener instalado su GitHub App y habilitado el producto **Merge Protections** para este repositorio. Después de fusionar esta política, el propietario debe añadir el check **Mergify Merge Protections** como required status check de `main`, seleccionando como fuente la GitHub App de Mergify. Sin ese check requerido, la política gobierna los merges hechos por Mergify, pero no bloquea un merge manual que la evite.

La integración GitHub conectada no puede leer la configuración de branch protection (403). PR #279 ya está integrado; por tanto, la antigua afirmación de que main sigue bloqueado por checks Sentinel no está verificada como estado actual. Conservar los checks nativos requeridos `build`, `coverage` y `quality`, mantener las demás protecciones y no hacer bypass. No declarar la configuración comprobada hasta verla en GitHub Settings.

## Pruebas y mantenimiento

`tests/automerge_policy.test.cjs` valida ambas reglas, los tres gates nativos, las condiciones fail-closed, las rutas privilegiadas, la exclusión de CAR del flujo ordinario, el requisito `car:active` y el bloqueo `car:blocked`, además de configuraciones adversariales. El workflow `Mergify Policy Regression` ejecuta estas pruebas. Toda modificación de `.mergify.yml` debe actualizar y pasar estas pruebas.

## Estado de la cola CAR — 18/12/2026

- CAR-60 (#283) está activo.
- CAR-61 a CAR-68 (#284–#291) están marcados `car:blocked`; solo el siguiente CAR se moverá a `car:ready` cuando su predecesor esté integrado.
- Las etiquetas `car:active`, `car:ready` y `car:blocked` existen en el repositorio.
- El webhook, la presencia/validez de los secretos y la asignación real de Copilot no se han verificado mediante una prueba end-to-end. Hasta completar esa prueba, los cambios de etiquetas y el avance de la cola deben hacerse de forma controlada; no afirmar que el despachador es autónomo.

## Automatización CAR y certificación

La política Mergify no demuestra que el despachador CAR funcione de extremo a extremo. Webhook, asignación de agente, ejecución, validación, cierre y despacho del siguiente CAR deben verificarse con evidencia real; no se infieren de que exista una Edge Function o un workflow.

Cada CAR conserva TDD, Android Build, lint/calidad, JaCoCo de parche ≥90 % y revisiones aplicables en el SHA exacto. La integración técnica no equivale a certificación física. La campaña física conjunta continúa después de CAR-69.
