package com.tasklane.mcp

import com.tasklane.code.CodeAnchors
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Hasta dónde llega un agente con una ruta de código: a los ficheros del proyecto, y a ninguno
 * más (4.1.0).
 *
 * Un ancla guarda el texto de su línea y `tasklane_get_task` lo devuelve, así que una ruta
 * absoluta o con `..` le daría a un agente una línea de cualquier fichero que el IDE pueda leer,
 * también al que sólo tiene permiso para usar estas herramientas. La persona sí puede anclar lo
 * de fuera, desde el diálogo o el editor: por eso el límite está aquí y no en `CodeAnchors`.
 *
 * Se mira la ruta **real**, con los enlaces resueltos: uno que está dentro y lleva fuera es de
 * fuera. Y de lo que no existe, la de la carpeta más cercana que sí: decir «no hay ningún
 * fichero ahí» de una ruta de fuera ya sería contar lo que hay.
 *
 * @param base la raíz del proyecto, contra la que se leen las rutas relativas.
 * @param others las demás carpetas del proyecto: las raíces de sus módulos y de sus repositorios,
 *   que pueden estar en otro sitio.
 */
internal class ProjectBounds(private val base: Path?, others: List<Path> = emptyList()) {

    private val roots: List<Path> = (listOfNotNull(base) + others).mapNotNull(::real).distinct()

    /** Si se puede anclar [path], buscada como `CodeAnchors.fromReference`: una absoluta, tal cual. */
    fun accepts(path: String): Boolean =
        contains { if (CodeAnchors.isAbsolute(path)) Path.of(path) else base?.resolve(path) }

    /**
     * Si se puede leer el fichero de un ancla, buscado como `CodeAnchors.currentLine`: contra el
     * proyecto y, si ahí no hay nada, una absoluta tal cual.
     */
    fun contains(path: String): Boolean = contains {
        val inside = base?.resolve(path.trimStart('/'))
        if (CodeAnchors.isAbsolute(path) && (inside == null || !Files.exists(inside))) Path.of(path) else inside
    }

    private fun contains(locate: () -> Path?): Boolean {
        val file = try {
            locate()
        } catch (_: InvalidPathException) {
            null
        } ?: return false
        val real = generateSequence(file) { it.parent }.firstNotNullOfOrNull(::real) ?: return false
        return roots.any(real::startsWith)
    }

    private fun real(path: Path): Path? = runCatching { path.toRealPath() }.getOrNull()
}
