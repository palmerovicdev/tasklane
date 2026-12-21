# Preparación de Tasklane 4.0.0

**Estado: ZIP generado; pendiente probarlo a mano en el IDE y pasar el Plugin Verifier.**
Esta preparación no publica ni firma el plugin.

## Contenido

- Tareas secundarias: crear, colgar de otra, sacar, contador en la tarjeta, líneas guía y
  preguntas al completar, reabrir o borrar una principal.
- Incluye también el arreglo de la 3.0.1: crear una tarea desde un TODO conserva el comentario.
- Versión y textos al día en `gradle.properties`, `changeNotes`, la descripción del plugin,
  `CHANGELOG.md`, `README.md`, el manual y el texto de Reddit.

## Aviso para quien actualiza

El esquema de la base pasa a la versión 2. Se migra solo al abrir el proyecto; a partir de ahí,
una versión anterior del plugin abre esa base **en sólo lectura**. Está avisado en las notas.

## Comprobaciones observadas

- `test verifyPluginProjectConfiguration buildPlugin --no-build-cache` contra el IntelliJ IDEA
  2026.3.1 instalado, sin descargar ningún IDE: build correcto; 1.213 pruebas, 0 fallos, 21 omitidas.
- El descriptor del ZIP indica `4.0.0`, `since-build 261.27258.48` y las notas de esta versión.
- Los métodos de la plataforma que estrenan las clases nuevas no están marcados como internos ni
  obsoletos en la 2026.3.1.
- La tarjeta, el contador, el estado y las guías se revisaron pintados fuera del IDE a 300 y 520 px.

## Pendiente antes de publicar

- Probar en el IDE: `⌘⇧N`, *Make Subtask Of…*, completar y reabrir con la casilla, borrar una
  principal con hijas y deshacerlo, el campo *Subtask of* (se abre
  con las tarjetas, elige con un clic, y `Escape` cierra la lista sin cerrar el diálogo), y lo mismo en el tablero.
- Pasar el Plugin Verifier contra la 2026.1.5: descarga IDEs completos, así que no se ha hecho. El
  Marketplace lo ejecuta al subir el ZIP.
- El ZIP no lleva el índice de opciones de búsqueda: sólo se genera al compilar contra la
  plataforma mínima, que ya no está en la caché de Gradle. Sin él, la búsqueda de *Settings* no
  encuentra las opciones de Tasklane por su texto; el resto funciona igual.
- Subir a mano al carrusel las diapositivas nuevas: `11-break-tasks-into-subtasks.png` y
  `12-notes-next-to-your-tasks.png`. Las diez anteriores siguen valiendo.
- Llevar a `main` las cinco capturas rehechas de `docs/screenshots/` (`context-menu`, `edit-task`,
  `expanded-card`, `new-task`, `tool-window`): la ficha las carga desde ahí, y mientras tanto
  enseña las antiguas.

## Artefacto

- `build/distributions/tasklane-4.0.0.zip`
- SHA-256: `e2f11a120f9659709e0defba986ec88dc8e10f253cfcd9d5da5b868e621b5c12`
