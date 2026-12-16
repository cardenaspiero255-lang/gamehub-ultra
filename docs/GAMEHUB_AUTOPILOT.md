# GameHub Ultra — PR/CAR autopilot: política de autofusión y salvaguardas

## Estado actual

Por decisión del propietario único (16-dic-2026), la autofusión mediante Mergify está **habilitada de forma acotada** en `.mergify.yml` con una única regla fail-closed. Ya **no** se exige una confirmación manual del propietario para fusionar PRs que cumplan todas las condiciones; tampoco existe autorización por etiquetas persistentes, identidad del autor o antigüedad del PR.

La habilitación **no** desactiva ni rebaja ningún gate. La protección de rama de `main` y sus cuatro checks requeridos siguen siendo la autoridad final, y la regla solo puede fusionar (squash) cuando **todas** estas condiciones son verdaderas en el SHA actual:

- `base = main`, PR no draft, sin conflictos y sin fork (`-from-fork`).
- `#review-threads-unresolved = 0` y `#changes-requested-reviews-by = 0`.
- `#check-failure = 0`, `#check-pending = 0`, `#check-stale = 0`, `#check-cancelled = 0`, `#check-timed-out = 0`.
- Los cuatro checks requeridos en estado `success`: `build`, `coverage`, `Ultra Sentinel Core — own reviewer` y `read-only-review`, cualificados como `@github-actions/<nombre>`.
- Solo archivos ordinarios de código y tests Android. Quedan excluidos por regex, entre otros: `.github/`, `.githooks/`, `.mergify.yml`, `supabase/`, `control-center/`, `scripts/`, `tools/`, Gradle (`gradle*`, `build.gradle*`, `settings.gradle*`), `baseline-profile/`, `package.json`/`package-lock.json`, `AndroidManifest.xml`, `app/src/main/res/xml/`, todo `app/src/main/java/com/gamehubultra/store/` (autenticación, OAuth, cuentas y límites de seguridad), `docs/SECURITY.md` y `README.md`. Un cambio mixto con cualquier archivo excluido nunca se fusiona automáticamente.

Las pruebas adversariales de `tests/automerge_policy.test.cjs` (workflow `Mergify Policy Regression`) validan la regla real y rechazan configuraciones inseguras: `extends`, `merge_protections_settings`/`merge_protection_settings` con auto-merge, `actions.queue`, `queue_rules[].autoqueue`, `merge` nulo/vacío o con método distinto de `squash`, condiciones faltantes, etiquetas de aprobación persistentes, condiciones de identidad de autor, ausencia de exclusiones de archivos privilegiados y cambios mixtos. No se debe editar la política sin actualizar estas pruebas y la documentación.

## Límites reales y bloqueo externo vigente

1. **Procedencia:** la regla no pretende autenticar criptográficamente que un PR provenga de una sesión Copilot concreta; esa afirmación queda retirada y no se usa como sustituto de verificación. La salvaguarda efectiva es el alcance estricto de archivos, los checks obligatorios verdes y la protección de rama.
2. **Archivos privilegiados:** los PRs que tocan workflows, scripts Sentinel, configuración de Supabase, Gradle, manifest, `app/src/main/java/com/gamehubultra/store/`, seguridad o documentación raíz no se autofusionan mediante Mergify. El propietario ha delegado de forma permanente en el coordinador de ingeniería la fusión de esos PRs sin confirmación por PR, pero solo después de que todos los checks técnicos y revisiones protegidas exigidos por el repositorio pasen sobre el SHA exacto. Esta delegación no autoriza auto-aprobaciones, reviews simuladas, bypass de branch protection, ni ignorar checks faltantes, fallidos, stale, omitidos o pendientes.
3. **Bloqueo de GitHub Actions (requiere acción del propietario):** desde el 2-dic-2026 GitHub bloquea `pull_request_target` por defecto en repositorios públicos afectados. Los workflows Sentinel que usan ese evento (`ultra-sentinel-auto-review.yml` y otros) terminan en `startup_failure`, por lo que el check requerido `Ultra Sentinel Core — own reviewer` no llega a ejecutarse. El PAT fine-grained disponible no tiene permisos de `Administration`/`Actions` para cambiar la política. El propietario debe permitir explícitamente `pull_request_target` para los workflows Sentinel en `Settings → Actions → Policies` (o aportar un PAT con `Administration: write` y `Actions: write`). Hasta entonces la autofusión permanece inoperante por falta de ese check, aunque la regla esté correctamente configurada.
4. **Revisión independiente:** `read-only-review` se ejecuta con eventos `pull_request_review` además de `pull_request_target`; un PR que modifica workflows con YAML opaco puede quedar `INCOMPLETE` y fallar cerrado por diseño. No se debe forzar su verde ni saltar el gate.
5. **Codex** sigue excluido de las revisiones del proyecto hasta nueva orden del propietario. No desactivar ni suplantar otros revisores.

## Aceptación de CAR y certificación física

- Cada CAR debe mantener TDD, pruebas unitarias/de integración, Android Build, cobertura de parche ≥90 % (objetivo ≥95 %), lint, calidad y revisiones protegidas en el SHA exacto. No se inventan métricas ni capacidades.
- Por autorización expresa del propietario (issue #250), los CAR-51 a CAR-69 técnicamente aprobados pueden fusionarse como `INTEGRADO_PENDIENTE_CERTIFICACION_FISICA`. La certificación física única se realizará tras CAR-69; ningún merge automático equivale a certificación física.
- Si un gate falta, está pendiente, en cola, omitido o falla, o si hay conflictos, hilos abiertos o cambios solicitados, no hay fusión. Los PRs no privilegiados pueden autofusionarse por Mergify cuando cumplen todas las condiciones; los privilegiados requieren una fusión manual del coordinador bajo la delegación permanente, después de las mismas comprobaciones y de cualquier revisión independiente exigida. Nunca usar etiquetas, `extends`, colas automáticas ni cambios de protección para eludir esta política. El umbral JaCoCo de cobertura de parche sigue siendo ≥90 % (objetivo ≥95 %) y no puede reducirse ni sustituirse por otra métrica.
