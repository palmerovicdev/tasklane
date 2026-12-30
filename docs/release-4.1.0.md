# Preparación de Tasklane 4.1.0

**Estado: ZIP generado; pendiente probarlo a mano en el IDE.** Esta preparación no publica ni firma el plugin.

## Contenido

- Otro programa puede tener la misma base abierta y escribir en ella; lo que cambia por fuera aparece solo.
- El diálogo de una tarea se cierra sólo cuando está guardada, y guarda sólo lo que se tocó.
- Deshacer y rehacer no se atascan por lo que cambió entretanto.
- Deshacer una creación no borra lo que otro escribió después en esa tarea.
- Cuatro fallos anteriores que aparecieron al probarlo con la versión de terminal: deshacer una etiqueta, los
  contadores al aparcar, la fecha al borrar una prioridad y la gracia de una captura pegada otra vez.
- Lleva las capturas de la ficha que sólo estaban en `origin/main`.
- Textos al día en `gradle.properties`, `changeNotes`, `CHANGELOG.md` y el manual. La `<description>` no cambia.

## Aviso para quien actualiza

El esquema sigue en la versión 2: la 4.0.1 abre lo que escribe la 4.1.0.

## Comprobaciones observadas

- `clean test verifyPluginProjectConfiguration buildPlugin --offline --no-build-cache` contra el IntelliJ IDEA
  2026.3.2 instalado, sin descargar ningún IDE: build correcto; 1.265 pruebas, 0 fallos, 21 omitidas.
- El descriptor del ZIP indica `4.1.0`, `since-build 261.27258.48` y las notas de esta versión. Los ficheros son los
  mismos que en la 4.0.1.
- Comparadas las referencias de las clases con las del ZIP de la 4.0.1: la única llamada nueva a la plataforma es
  `ProgressManager.runProcessWithProgressSynchronously(Runnable, String, boolean, Project)`. El resto de lo nuevo es de
  Kotlin y del SQLite que va dentro.
- Dos procesos escribiendo a la vez en la misma base: ninguna fila perdida y la auditoría limpia.

## Pendiente antes de publicar

- Probar en el IDE lo de la guía de desarrollo, y que el diálogo se cierra al guardar.
- **No se pasó el Plugin Verifier**, que descarga IDEs. Mirar el del Marketplace al subir el ZIP. Quedan a propósito los
  3 avisos de `SearchEverywhereContributor`.
- El ZIP no lleva el índice de opciones de búsqueda, como el de la 4.0.1: sólo se genera al compilar contra la
  plataforma mínima. La búsqueda de *Settings* no encuentra las opciones de Tasklane por su texto.

## Artefacto

- `build/distributions/tasklane-4.1.0.zip`
- SHA-256: `3d05f1bc5c5524822a4433b72f82321f3cd1211df10129e39ee66a4643542f97`
