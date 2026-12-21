# Preparación de Tasklane 4.0.1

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
  2026.3.1 instalado, sin descargar ningún IDE: build correcto; 1.214 pruebas, 0 fallos, 21 omitidas.
- El descriptor del ZIP indica `4.0.1`, `since-build 261.27258.48` y las notas de esta versión.
- Los métodos de la plataforma que estrenan las clases nuevas no están marcados como internos ni
  obsoletos en la 2026.3.1.
- La tarjeta, el contador, el estado y las guías se revisaron pintados fuera del IDE a 300 y 520 px.

## Pendiente antes de publicar

- Probar en el IDE: `⌘⇧N`, *Make Subtask Of…*, completar y reabrir con la casilla, borrar una
  principal con hijas y deshacerlo, el campo *Subtask of* (se abre
  con las tarjetas, elige con un clic, y `Escape` cierra la lista sin cerrar el diálogo), y lo mismo en el tablero.
- Volver a mirar el Plugin Verifier del Marketplace al subir el ZIP. El de la 4.0.0 encontró 8
  incompatibilidades con la 2026.1 y la 2026.2, corregidas en la 4.0.1. Quedan a propósito los 3
  avisos de `SearchEverywhereContributor`: su sustituto (`SeItemsProvider`) es experimental.
- El ZIP no lleva el índice de opciones de búsqueda: sólo se genera al compilar contra la
  plataforma mínima, que ya no está en la caché de Gradle. Sin él, la búsqueda de *Settings* no
  encuentra las opciones de Tasklane por su texto; el resto funciona igual.
- Subir a mano al carrusel las diapositivas nuevas: `11-break-tasks-into-subtasks.png` y
  `12-notes-next-to-your-tasks.png`. Las diez anteriores siguen valiendo.

## Artefacto

- `build/distributions/tasklane-4.0.1.zip`
- SHA-256: `d4287091c21eb29219c155723c63fa46799bf6aa3f3338d89032ef645cc2d5c8`
