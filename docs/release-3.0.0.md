# Preparación de Tasklane 3.0.0

**Estado: paquete listo; pendiente la prueba en el IDE y el Plugin Verifier antes de publicar.**
Esta preparación no publica ni firma el plugin.

## Contenido

- **Notas**: tareas sin estado, prioridad ni vencimiento, en su propia vista de la ventana
  (botón *Notes* a la derecha de la barra de herramientas), con diálogo de nota, *Quick Add Note*,
  Search Everywhere, anclas en gris en el editor y herramientas MCP
  `tasklane_list_notes` y `tasklane_create_note`.
- Sin cambio de esquema: las notas son filas del estado reservado `n-note`. `tasklane.xml`
  gana dos atributos opcionales (`noteGrouping`, `noteManualOrder`) que sólo se escriben si se
  cambian.
- Versión y notas sincronizadas en `gradle.properties`, `CHANGELOG.md`, `changeNotes`, la
  descripción del Marketplace (`plugin.xml`), `README.md` y `docs/manual.md`.

## Comprobaciones observadas

- `clean test verifyPluginProjectConfiguration buildPlugin -PlocalIdePath= --offline --no-configuration-cache --no-build-cache`: correcto.
- Suite: 1.136 pruebas, 0 fallos, 21 omitidas.
- ZIP generado contra la plataforma mínima 2026.1.5 (desde la caché, sin descargas), con el
  índice de opciones de búsqueda (`tasklane-3.0.0-searchableOptions.jar`). El descriptor del
  ZIP declara `3.0.0`, `since-build 261.27258.48`, las notas de la 3.0.0, la sección *Notes*
  de la descripción, `Tasklane.ToggleNotes`, `Tasklane.QuickAddNote` y el icono de notas.
- Verificación independiente de toda la funcionalidad sobre una copia: datos guardados
  correctos (lo aparcado vuelve al arrancar igual que al pasar por los ajustes; las notas
  aparcadas por una versión anterior vuelven a ser notas; auditoría de la base limpia).
  Encontró dos fallos —*Apply* en los ajustes reseteaba cómo se listan las notas, y los
  triggers seguían activos en el diálogo de nota— que se corrigieron y tienen prueba o
  comprobación. Esto no sustituye una prueba de la interfaz.

## Pendiente antes de publicar

- Probar en el IDE (`./gradlew runIde`): el interruptor de la cabecera a 300 px, crear,
  editar, marcar, arrastrar y borrar notas, el diálogo de nota (*Add Note*, sin estado ni
  triggers), `⌘⌥R` creando siempre tareas, *Quick Add Note* con `⌃⌥⌘R`, revelar una nota desde `⇧⇧` y la marca gris
  de un ancla de nota en el editor.
- Ejecutar `verifyPlugin` contra los IDE configurados: no están en la caché local y bajarlos
  queda a decisión del usuario.
- La firma y la subida a Marketplace siguen siendo acciones separadas.

## Avisos conocidos (no bloquean)

- Anterior a esta versión: al aparcar, una tarea que ya llevaba algo en `extra` se cuenta dos
  veces en los contadores de su estado.
- Si la base se está recuperando al arrancar, las notas aparcadas por una versión anterior
  vuelven en el siguiente arranque.

## Artefacto

- `build/distributions/tasklane-3.0.0.zip`
- SHA-256: `8187efe74484d15b64cb81eb182da074b7340c1bda1d9a1b15ac7b71b087602c`
