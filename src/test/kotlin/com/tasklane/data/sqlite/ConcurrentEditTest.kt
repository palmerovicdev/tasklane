package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.command.TaskFields
import com.tasklane.domain.command.TaskReducer
import com.tasklane.domain.model.CodeAnchor
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.util.Optional

/**
 * El diálogo de edición abierto en el IDE mientras otro programa cambia la misma tarea: se
 * guarda lo que tocó la persona y nada más.
 */
class ConcurrentEditTest {

    private val due = Instant.parse("2026-10-01T21:59:59Z")
    private val original = task("a", body = "Título", tags = listOf("api"), dueDate = due, anchors = listOf(CodeAnchor.of("src/A.kt", 1)))
    private val reducer = TaskReducer()

    private fun fieldsOf(task: Task) =
        TaskFields(task.body, task.stateId, task.priorityId, task.tags, task.dueDate, task.anchors, task.parentId)

    private fun TaskStore.run(command: TaskCommand) = write {
        apply(CONFIG, reducer.plan(TaskReducer.Subject(CONFIG, tasks(reducer.targetsOf(command))), command).mutations)
    }

    /** Se abre el diálogo, el otro programa hace [theirs], y se acepta con [mine]. */
    private fun editing(theirs: TaskCommand, mine: (TaskFields) -> TaskFields): Task? {
        var result: Task? = null
        withStore { ide, db ->
            ide.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("madre"), original))))
            val opened = fieldsOf(ide.task(original.id)!!)
            TaskDb.open(db.file.parent)!!.use { TaskStore(it).run(theirs) }
            ide.run(mine(opened).changesSince(opened, REPO, original.id))
            result = ide.task(original.id)
        }
        return result
    }

    private val everything = TaskCommand.UpdateTask(
        REPO,
        original.id,
        body = "Suyo",
        stateId = TasklaneConfig.DONE,
        priorityId = TasklaneConfig.HIGH,
        tags = listOf("ui"),
        dueDate = Optional.empty(),
        anchors = emptyList(),
        parentId = Optional.of(TaskId("madre")),
    )

    @Test
    fun `guardar no devuelve a como estaba lo que cambio el otro`() {
        // Una principal abierta con una hija terminada es válida.
        val now = editing(everything) { it.copy(body = "Mío") }!!
        assertEquals("si los dos cambiaron el cuerpo gana lo que se acaba de escribir", "Mío", now.body)
        assertEquals(TasklaneConfig.DONE, now.stateId)
        assertEquals(TasklaneConfig.HIGH, now.priorityId)
        assertEquals(listOf("ui"), now.tags)
        assertNull(now.dueDate)
        assertEquals(emptyList<CodeAnchor>(), now.anchors)
        assertEquals(TaskId("madre"), now.parentId)
    }

    @Test
    fun `aceptar sin tocar nada no escribe`() {
        val now = editing(TaskCommand.UpdateBody(REPO, original.id, "Suyo")) { it }!!
        assertEquals("Suyo", now.body)
    }

    @Test
    fun `cada campo tocado se guarda, tambien vaciarlo`() {
        val now = editing(TaskCommand.UpdateBody(REPO, original.id, "Suyo")) {
            it.copy(
                stateId = TasklaneConfig.DOING, priorityId = TasklaneConfig.HIGH, tags = emptyList(),
                dueDate = null, anchors = emptyList(), parentId = TaskId("madre"),
            )
        }!!
        assertEquals("Suyo", now.body)
        assertEquals(TasklaneConfig.DOING, now.stateId)
        assertEquals(TasklaneConfig.HIGH, now.priorityId)
        assertEquals(emptyList<String>(), now.tags)
        assertNull(now.dueDate)
        assertEquals(emptyList<CodeAnchor>(), now.anchors)
        assertEquals(TaskId("madre"), now.parentId)
    }

    /** Lo que pasa hoy, y por qué el diálogo pregunta antes de cerrarse: ver `TaskEditDialog`. */
    @Test
    fun `editar lo que el otro borro no lo resucita`() {
        assertNull(editing(TaskCommand.Delete(REPO, listOf(original.id))) { it.copy(body = "Mío") })
    }

    @Test
    fun `volver a crearla lleva todo lo del dialogo`() = withStore { store, _ ->
        store.run(fieldsOf(original).copy(body = "Mío").create(REPO))
        val again = store.tasks(store.idsOf()).single()
        assertEquals(fieldsOf(original).copy(body = "Mío"), fieldsOf(again))
    }

    private fun TaskStore.idsOf(): List<TaskId> = overdue(REPO, Instant.parse("2027-01-01T00:00:00Z")).map { it.id }
}
