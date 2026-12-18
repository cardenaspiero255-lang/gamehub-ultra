# CAR-59 — Biblioteca unificada cross-store

**Base:** CAR-57 y CAR-58 integrados en main. CAR-58 proporciona vinculación segura de identidad Epic; no implica que Epic exponga una API pública autorizada para enumerar toda la biblioteca del usuario.

## Alcance implementado

- Proyección de aplicaciones Android instaladas y metadatos Steam/Epic ya persistidos localmente.
- Identidad independiente por proveedor, cuenta y game ID; las aplicaciones locales usan su package name.
- Agrupación de títulos normalizados solo para presentación. La coincidencia de nombre no prueba equivalencia, compra, licencia ni propiedad.
- Filtros de origen, búsqueda por título o ID de proveedor y reutilización de favoritos/recientes locales.
- Navegación offline sobre los metadatos almacenados sin iniciar sesiones remotas.
- Las listas Steam/Epic continúan limitadas por los datos disponibles en la caché existente y por la política de cuenta activa de Steam.
- Estado de conexión por proveedor: Steam reutiliza `SteamAccountVisibilityPolicy` para la cuenta activa y su caché/antigüedad; Epic reutiliza `EpicConnectionHealth` por cuenta vinculada y metadatos locales. Se distinguen ausencia de cuenta, caché ausente/antigua y sesión no verificada.
- Los estados se muestran sin IDs de cuenta, tokens ni afirmaciones de autenticación live. Si no hay una cuenta Steam activa, se indica que hay cuentas vinculadas pero que debe activarse una para exponer su caché.

## Límites de integración

- No se añaden endpoints no documentados ni scraping de servicios Epic.
- La autenticación Epic de CAR-58 no se representa como sincronización de biblioteca. La lista Epic solo muestra entradas si un adaptador autorizado y soportado las persiste; no se fabrican títulos ni estado de licencia.
- Los datos en caché no verifican sesión activa, compra actual ni derecho de lanzamiento.
- El carrusel de aplicaciones instaladas y su launcher permanecen independientes de la proyección de tiendas.

## Verificación requerida

- Unit tests de deduplicación por identidad, títulos/versiones distintas, aislamiento multi-cuenta, filtros, búsqueda por IDs, favoritos/recientes locales, filas corruptas y acceso offline.
- Compose tests de agrupación por proveedor, filtros por tienda y caché sin aplicaciones instaladas.
- JaCoCo de parche medido sobre el HEAD exacto: mínimo 90 %.
- Android build, pruebas, lint, workflows requeridos, revisión independiente, cero hilos sin resolver y protecciones main satisfechas.
- Las pruebas físicas CAR-51..69 siguen diferidas a la campaña acordada tras CAR-69; este estado no certifica compatibilidad física.

## Relación con PR #260

PR #260 conserva la implementación y la discusión histórica, pero su rama se había desviado del main y mezclaba código CAR-58 ya sustituido. La recuperación actual traslada solo la proyección, UI, pruebas y esta documentación; no copia OAuth, cambios Gradle ni llamadas remotas de Epic.
