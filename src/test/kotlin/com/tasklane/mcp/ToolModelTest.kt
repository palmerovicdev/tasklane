package com.tasklane.mcp

import com.tasklane.domain.model.AttachmentId
import com.tasklane.domain.model.CodeAnchor
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.RepositoryRef
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.domain.text.ImageRefParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ToolModelTest {

    private val config = TasklaneConfig.DEFAULT
    private val zone: ZoneId = ZoneOffset.UTC
    private val now = Instant.parse("2026-09-25T10:00:00Z")
    private val today = LocalDate.parse("2026-09-25")

    private fun task(body: String, vararg anchors: CodeAnchor, due: Instant? = null) = Task(
        id = TaskId("t1"),
        repo = RepoKey.ROOT,
        body = body,
        stateId = TasklaneConfig.TODO,
        priorityId = TasklaneConfig.HIGH,
        createdAt = now,
        updatedAt = now,
        anchors = anchors.toList(),
        dueDate = due,
    )

    private fun error(block: () -> Unit): String {
        try {
            block()
        } catch (e: ToolError) {
            return e.message.orEmpty()
        }
        fail("se esperaba ToolError")
        error("unreachable")
    }

    // ------------------------------------------------------------------ nombres

    @Test
    fun `los estados se encuentran sin mayusculas, por id y por prefijo unico`() {
        assertEquals(TasklaneConfig.DOING, ToolNames.state(config, "doing").id)
        assertEquals(TasklaneConfig.DONE, ToolNames.state(config, "s-done").id)
        assertEquals(TasklaneConfig.TODO, ToolNames.state(config, "to").id)
    }

    @Test
    fun `un nombre que no existe falla diciendo cuales hay`() {
        val message = error { ToolNames.state(config, "Review") }
        assertTrue(message, message.contains("ToDo, Doing, Done"))
    }

    @Test
    fun `un prefijo que encaja con dos no elige ninguno`() {
        // «Do» es el principio de Doing y de Done.
        error { ToolNames.state(config, "do") }
    }

    @Test
    fun `las prioridades igual`() {
        assertEquals(TasklaneConfig.HIGH, ToolNames.priority(config, "HIGH").id)
        error { ToolNames.priority(config, "urgent") }
    }

    @Test
    fun `el repositorio se encuentra por nombre, clave o ruta, y sin nombre es el activo`() {
        val api = RepositoryRef(RepoKey("api-1"), "api", "/p/backend/api", RepositoryRef.Kind.GIT)
        val web = RepositoryRef(RepoKey("web-2"), "web", "/p/web", RepositoryRef.Kind.GIT)
        val repos = listOf(api, web)
        assertEquals(web, ToolNames.repository(repos, web.key, null))
        assertEquals(api, ToolNames.repository(repos, web.key, "API"))
        assertEquals(api, ToolNames.repository(repos, web.key, "api-1"))
        assertEquals(api, ToolNames.repository(repos, web.key, "/p/backend/api/"))
        assertEquals(api, ToolNames.repository(repos, web.key, "backend/api"))
        error { ToolNames.repository(repos, web.key, "mobile") }
    }

    @Test
    fun `el vencimiento es el final del dia, y none lo quita`() {
        assertEquals(Instant.parse("2026-09-30T23:59:59.999999999Z"), ToolNames.due("2026-09-30", today, zone))
        assertEquals(Instant.parse("2026-09-26T23:59:59.999999999Z"), ToolNames.due("tomorrow", today, zone))
        assertNull(ToolNames.due("none", today, zone))
        error { ToolNames.due("next friday", today, zone) }
    }

    // ------------------------------------------------------------------ casillas

    @Test
    fun `las casillas se numeran en orden de lectura, titulo incluido, y fuera del codigo`() {
        val body = "- [ ] Arreglar el login\n\n- [x] Reproducir\n```\n- [ ] no cuenta\n```\n- [ ] Test"
        val items = checkItems(task(body))
        assertEquals(listOf(1, 2, 3), items.map { it.index })
        assertEquals(listOf("Arreglar el login", "Reproducir", "Test"), items.map { it.text })
        assertEquals(listOf(false, true, false), items.map { it.checked })
        // El offset es el de la marca: es lo que escribe ToggleCheck.
        items.forEach { assertTrue(body[it.offset] == ' ' || body[it.offset] == 'x') }
    }

    // ------------------------------------------------------------------ vistas

    @Test
    fun `el resumen lleva lo de la tarjeta y el detalle el cuerpo y el ancla en su linea de hoy`() {
        val anchor = CodeAnchor.of("src/Auth.kt", 41, text = "fun login()")
        val t = task("Login roto\n- [ ] paso", anchor, due = Instant.parse("2026-09-20T23:59:59Z"))
        val views = TaskViews(config, { "root" }, now, zone)

        val summary = views.summary(t)
        assertEquals("Login roto", summary["title"])
        assertEquals("High", summary["priority"])
        assertEquals("2026-09-20", summary["due"])
        assertEquals(true, summary["overdue"])
        assertEquals("0/1", summary["checklist"])
        assertEquals(listOf("src/Auth.kt:42"), summary["code"])

        val detail = views.detail(t) { 56 }
        assertEquals(t.body, detail["body"])
        val code = (detail["code"] as List<*>).single() as Map<*, *>
        assertEquals(57, code["line"])
        assertEquals(42, code["anchoredAtLine"])

        val gone = views.detail(t) { null }
        assertEquals(true, ((gone["code"] as List<*>).single() as Map<*, *>)["missing"])
    }

    /**
     * Un bloque (2.15.0): el resumen lo nombra como se escribe, y el detalle da su última
     * línea contada desde donde está hoy la primera.
     */
    @Test
    fun `un bloque anclado dice hasta que linea llega`() {
        val anchor = CodeAnchor.of("src/Auth.kt", 41, text = "fun login() {", span = 5)
        val t = task("Login roto", anchor)
        val views = TaskViews(config, { "root" }, now, zone)

        assertEquals(listOf("src/Auth.kt:42-47"), views.summary(t)["code"])
        val code = (views.detail(t) { 56 }["code"] as List<*>).single() as Map<*, *>
        assertEquals(57, code["line"])
        assertEquals(62, code["endLine"])

        val single = (views.detail(task("Otra", CodeAnchor.of("a.kt", 3))) { 3 }["code"] as List<*>).single() as Map<*, *>
        assertFalse("endLine" in single)
    }

    // ------------------------------------------------------------------ capturas (2.18.0)

    private val shot = AttachmentId("a".repeat(64))
    private val other = AttachmentId("b".repeat(64))

    @Test
    fun `el detalle da la ruta de cada captura, una vez aunque salga dos, y dice cual ya no esta`() {
        val body = "Login roto\n${ImageRefParser.reference(shot)}\notra vez ${ImageRefParser.reference(shot)}\n${ImageRefParser.reference(other)}"
        val t = task(body).copy(attachments = ImageRefParser.parse(body))
        val files = mapOf(shot to Path.of("/p/.idea/tasklane/attachments/aa/aa/${shot.value}.png"))
        val views = TaskViews(config, { "root" }, now, zone) { _, id -> files[id] }

        assertEquals(2, views.summary(t)["images"])
        val images = views.detail(t) { null }["images"] as List<*>
        assertEquals(
            listOf(
                mapOf("ref" to "tasklane:${shot.value}", "path" to "/p/.idea/tasklane/attachments/aa/aa/${shot.value}.png"),
                mapOf("ref" to "tasklane:${other.value}", "missing" to true),
            ),
            images,
        )
    }

    @Test
    fun `sin capturas no hay clave images`() {
        val views = TaskViews(config, { "root" }, now, zone)
        assertFalse("images" in views.summary(task("Nada")))
        assertFalse("images" in views.detail(task("Nada")) { null })
    }

    @Test
    fun `las capturas van al final, una por linea, sin repetir las que el cuerpo ya nombra`() {
        val body = "Login roto\n- [ ] paso\n${ImageRefParser.reference(shot)}\n\n"
        assertEquals(
            "Login roto\n- [ ] paso\n${ImageRefParser.reference(shot)}\n${ImageRefParser.reference(other)}",
            ToolImages.append(body, listOf(other, shot, other)),
        )
        // Lo que ya está, o nada que añadir, deja el cuerpo como estaba.
        assertEquals(body, ToolImages.append(body, listOf(shot)))
        assertEquals(body, ToolImages.append(body, emptyList()))
    }

    @Test
    fun `una ruta relativa es desde la raiz del proyecto y una absoluta se queda como esta`() {
        assertEquals(Path.of("/p/build/shot.png"), ToolImages.resolve(" build/../build/shot.png ", "/p"))
        assertEquals(Path.of("/tmp/shot.png"), ToolImages.resolve("/tmp/shot.png", "/p"))
        val message = error { ToolImages.resolve("shot.png", null) }
        assertTrue(message, message.contains("absolute path"))
    }

    @Test
    fun `el json escapa lo que tiene que escapar`() {
        assertEquals(
            """{"a":"x\"y\\z\n","b":[1,true,null],"c":{}}""",
            ToolJson.write(mapOf("a" to "x\"y\\z\n", "b" to listOf(1, true, null), "c" to emptyMap<String, Any>())),
        )
        assertEquals("\"\\u0001\"", ToolJson.write("\u0001"))
    }

    @Test
    fun `una nota se resume sin estado ni prioridad`() {
        val views = TaskViews(config, { "root" }, now, zone)
        val note = task("Por qué el login va por aquí").copy(stateId = TasklaneConfig.NOTE)

        val summary = views.summary(note)

        assertEquals("note", summary["kind"])
        assertFalse("state" in summary)
        assertFalse("priority" in summary)
        assertEquals("los de una tarea siguen ahí", "ToDo", views.summary(task("Tarea"))["state"])
    }
}
