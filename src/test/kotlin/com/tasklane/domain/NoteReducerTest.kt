package com.tasklane.domain

import com.tasklane.domain.command.Mutation
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.command.TaskReducer
import com.tasklane.domain.model.CodeAnchor
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Optional

/**
 * Las notas (3.0.0): tareas sin estado. Viven en el estado reservado [TasklaneConfig.NOTE],
 * que no es de la configuración, y nada que cambie estado, prioridad, vencimiento o
 * completado las toca.
 */
class NoteReducerTest {

    private val t0 = Instant.parse("2026-11-10T10:00:00Z")
    private val reducer = TaskReducer(Clock.fixed(t0, ZoneOffset.UTC))
    private val repo = RepoKey.ROOT
    private val due = Instant.parse("2026-12-01T21:59:59Z")

    private fun note(body: String = "Idea suelta #api"): Pair<Model, Task> {
        val model = reducer.step(
            Model(),
            TaskCommand.Create(
                repo,
                body,
                stateId = TasklaneConfig.NOTE,
                priorityId = TasklaneConfig.HIGH,
                tags = listOf("api"),
                dueDate = due,
                anchors = listOf(CodeAnchor("src/Auth.kt", 42)),
            ),
        )
        return model to model.activeTasks.single()
    }

    @Test
    fun `el estado de las notas es conocido pero no es de la configuracion`() {
        val config = TasklaneConfig.DEFAULT.normalized()
        val state = config.state(TasklaneConfig.NOTE)
        assertNotNull("si no fuera conocido, la renormalización aparcaría las notas", state)
        assertFalse(state!!.terminal)
        assertTrue("las notas se ordenan a mano", state.manualOrder)
        assertFalse("no puede salir como pestaña ni en los ajustes", config.states.any { it.id == TasklaneConfig.NOTE })
        assertEquals(TasklaneConfig.TODO, config.defaultState.id)
    }

    @Test
    fun `crear una nota la deja sin vencimiento ni completar y con lo demas`() {
        val (_, n) = note()
        assertEquals(TasklaneConfig.NOTE, n.stateId)
        assertTrue(n.isNote)
        assertNull("una nota no vence", n.dueDate)
        assertNull("una nota no se completa", n.completedAt)
        assertEquals("una nota no tiene prioridad: lleva la de por defecto", TasklaneConfig.NORMAL, n.priorityId)
        assertEquals(listOf("api"), n.tags)
        assertEquals(listOf(CodeAnchor("src/Auth.kt", 42)), n.anchors)
    }

    @Test
    fun `una tarea normal no es una nota`() {
        val task = reducer.step(Model(), TaskCommand.Create(repo, "Tarea")).activeTasks.single()
        assertFalse(task.isNote)
    }

    @Test
    fun `cambiar el estado de una nota no hace nada`() {
        val (model, n) = note()
        assertSame(model, reducer.step(model, TaskCommand.ChangeState(repo, n.id, TasklaneConfig.DONE)))
    }

    @Test
    fun `completar una nota no hace nada`() {
        val (model, n) = note()
        assertSame(model, reducer.step(model, TaskCommand.ToggleComplete(repo, n.id)))
    }

    @Test
    fun `una nota no acepta vencimiento ni prioridad`() {
        val (model, n) = note()
        assertSame(model, reducer.step(model, TaskCommand.SetDueDate(repo, n.id, due)))
        assertSame(model, reducer.step(model, TaskCommand.ChangePriority(repo, n.id, TasklaneConfig.HIGH)))
    }

    @Test
    fun `una tarea no se convierte en nota cambiando de estado`() {
        val model = reducer.step(Model(), TaskCommand.Create(repo, "Tarea"))
        val task = model.activeTasks.single()
        assertSame(model, reducer.step(model, TaskCommand.ChangeState(repo, task.id, TasklaneConfig.NOTE)))
    }

    @Test
    fun `editar una nota cambia el texto y las etiquetas pero no estado prioridad ni vencimiento`() {
        val (model, n) = note()
        val edited = reducer.step(
            model,
            TaskCommand.UpdateTask(
                repo,
                n.id,
                body = "Idea pulida",
                stateId = TasklaneConfig.DONE,
                priorityId = TasklaneConfig.HIGH,
                tags = listOf("api", "auth"),
                dueDate = Optional.of(due),
            ),
        ).activeTasks.single()

        assertEquals("Idea pulida", edited.body)
        assertEquals(listOf("api", "auth"), edited.tags)
        assertEquals(TasklaneConfig.NOTE, edited.stateId)
        assertEquals(TasklaneConfig.NORMAL, edited.priorityId)
        assertNull(edited.dueDate)
        assertNull(edited.completedAt)
        assertEquals(t0, edited.updatedAt)
    }

    @Test
    fun `marcar y casillas siguen funcionando en una nota`() {
        val (model, n) = note("Lista\n- [ ] uno")
        val marked = reducer.step(model, TaskCommand.ToggleBookmark(repo, n.id))
        assertTrue(marked.activeTasks.single().bookmarked)
        val checked = reducer.step(model, TaskCommand.ToggleCheck(repo, n.id, n.body.indexOf("[ ]") + 1))
        assertTrue(checked.activeTasks.single().body.contains("[x]"))
    }

    @Test
    fun `reasignar un estado desde o hacia las notas no hace nada`() {
        val subject = TaskReducer.Subject(TasklaneConfig.DEFAULT.normalized(), emptyList()) { 0L }
        assertTrue(reducer.plan(subject, TaskCommand.ReassignState(TasklaneConfig.NOTE, TasklaneConfig.TODO)).isEmpty)
        assertTrue(reducer.plan(subject, TaskCommand.ReassignState(TasklaneConfig.TODO, TasklaneConfig.NOTE)).isEmpty)
    }

    @Test
    fun `devolver lo aparcado es una mutacion de alcance de proyecto`() {
        val subject = TaskReducer.Subject(TasklaneConfig.DEFAULT.normalized(), emptyList()) { 0L }
        assertEquals(listOf(Mutation.Unpark), reducer.plan(subject, TaskCommand.Unpark).mutations)
    }
}
