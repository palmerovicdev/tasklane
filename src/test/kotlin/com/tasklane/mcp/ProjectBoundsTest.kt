package com.tasklane.mcp

import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Qué ficheros puede anclar y leer un agente. Ver [ProjectBounds]. */
class ProjectBoundsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var project: Path
    private lateinit var outside: Path
    private lateinit var bounds: ProjectBounds

    @Before
    fun setUp() {
        project = folder.newFolder("project").toPath()
        outside = folder.newFolder("project-secrets").toPath()
        Files.createDirectories(project.resolve("src"))
        Files.writeString(project.resolve("src/Auth.kt"), "fun login() = Unit\n")
        Files.writeString(outside.resolve("key"), "secret\n")
        bounds = ProjectBounds(project)
    }

    @Test
    fun `lo del proyecto es de dentro, tambien lo que aun no existe`() {
        assertTrue(bounds.contains("src/Auth.kt"))
        assertTrue(bounds.contains("src/../src/Auth.kt"))
        assertTrue(bounds.contains("$project/src/Auth.kt"))
        assertTrue(bounds.contains("src/nuevo/Otro.kt"))
        for (path in listOf("src/Auth.kt", "$project/src/Auth.kt", "src/nuevo/Otro.kt")) assertTrue(path, bounds.accepts(path))
    }

    @Test
    fun `una ruta absoluta que tambien esta en el proyecto es la de fuera`() {
        val key = "$outside/key"
        val same = project.resolve(key.trimStart('/'))
        Files.createDirectories(same.parent)
        Files.writeString(same, "mine\n")
        // Anclarla abriría la de fuera. De un ancla que ya estaba se lee la del proyecto.
        assertFalse(bounds.accepts(key))
        assertTrue(bounds.contains(key))
        Files.delete(same)
        assertFalse(bounds.contains(key))
    }

    @Test
    fun `una ruta absoluta o con puntos no sale del proyecto`() {
        assertFalse(bounds.contains("$outside/key"))
        assertFalse(bounds.contains("../project-secrets/key"))
        assertFalse(bounds.contains("src/../../project-secrets/key"))
        assertFalse(bounds.contains("$project/../project-secrets/key"))
        // Que no exista no se dice de otra manera.
        assertFalse(bounds.contains("$outside/no-esta"))
        assertFalse(bounds.contains("../project-secrets/no/esta"))
        for (path in listOf("$outside/key", "../project-secrets/key", "/src/Auth.kt", "$outside/no-esta")) {
            assertFalse(path, bounds.accepts(path))
        }
    }

    @Test
    fun `un enlace que lleva fuera es de fuera`() {
        val linked = runCatching {
            Files.createSymbolicLink(project.resolve("link"), outside)
            Files.createSymbolicLink(project.resolve("key.kt"), outside.resolve("key"))
        }
        assumeTrue(linked.isSuccess)
        assertFalse(bounds.contains("link/key"))
        assertFalse(bounds.contains("link/no-esta"))
        assertFalse(bounds.contains("key.kt"))
    }

    @Test
    fun `el proyecto abierto por un enlace sigue siendo el proyecto`() {
        val link = folder.root.toPath().resolve("abierto")
        assumeTrue(runCatching { Files.createSymbolicLink(link, project) }.isSuccess)
        val linked = ProjectBounds(link)
        assertTrue(linked.contains("src/Auth.kt"))
        assertTrue(linked.contains("$link/src/Auth.kt"))
        assertTrue(linked.contains("$project/src/Auth.kt"))
        assertFalse(linked.contains("$outside/key"))
    }

    @Test
    fun `un modulo en otra carpeta tambien es del proyecto`() {
        assertTrue(ProjectBounds(project, listOf(outside)).contains("$outside/key"))
        assertTrue(ProjectBounds(project, listOf(outside)).contains("../project-secrets/key"))
        assertFalse(ProjectBounds(null).contains("src/Auth.kt"))
    }
}
