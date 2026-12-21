# Preparación de Tasklane 3.0.1

**Estado: ZIP generado; pendiente verificar la compatibilidad y probarlo en el IDE.**
Esta preparación no publica ni firma el plugin.

## Contenido

- Crear una tarea desde un TODO con `Alt+Enter` conserva el comentario en el código y el
  ancla en su línea. La acción se llama *Create Tasklane task from TODO*.
- Versión y notas actualizadas en `gradle.properties`, `CHANGELOG.md`, `changeNotes` y la
  descripción del plugin.

## Comprobaciones observadas

- `test verifyPluginProjectConfiguration buildPlugin` con IntelliJ IDEA 2026.3.1 local:
  build correcto; 1.136 pruebas, 0 fallos, 21 omitidas.
- El descriptor del ZIP indica `3.0.1`, `since-build 261.27258.48` y las notas de esta versión.
- La comprobación de configuración avisa que el IDE usado es más nuevo que el mínimo declarado
  y que usa Java 25 frente al bytecode 21 del proyecto.
- El build local no incluye el índice de opciones de búsqueda: el proyecto desactiva su
  generación al compilar contra un IDE local.

## Pendiente antes de publicar

- Probar en el IDE la creación de una tarea desde un TODO y comprobar que el comentario queda.
- Verificar compatibilidad con la plataforma mínima 2026.1.5 y los IDE correspondientes, sin
  asumirla por haber compilado contra 2026.3.1.
- Decidir cómo generar el índice de opciones de búsqueda sin descargar otro IntelliJ.
- Confirmar que la versión 3.0.1 esté disponible en Marketplace. La firma y la subida son
  acciones separadas.

## Artefacto

- `build/distributions/tasklane-3.0.1.zip`
- SHA-256: `85a34c0e38fa721268bcae14dfce87f76a819665607194c8c929554c95a2c2f6`
