package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Change
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.command.TaskReducer
import com.tasklane.domain.model.CodeAnchor
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Optional

/**
 * Deshacer y rehacer contra una base de verdad (2.16.0): lo mismo que hace
 * `TaskService.applyLocked` con un gesto —leer, planificar, apuntar lo que cambia y
 * escribir, en una transacción—, sin el IDE. Lo que se prueba aquí es que lo que vuelve
 * del almacén es **la misma tarea**, con sus etiquetas y sus anclas, y que el orden
 * manual vuelve a su sitio.
 */
class UndoRoundTripTest {

    private val reducer = TaskReducer(Clock.fixed(Instant.parse("2026-09-25T12:00:00Z"), ZoneOffset.UTC))
    private val todo = TasklaneConfig.TODO
    private val manual = CONFIG.copy(
        states = CONFIG.states.map { if (it.id == todo) it.copy(manualOrder = true) else it },
    ).normalized()

    private fun TaskStore.recorded(command: TaskCommand, config: TasklaneConfig = CONFIG): Change = write {
        val subject = TaskReducer.Subject(config, tasks(reducer.targetsOf(command))) { nextOrder(REPO) }
        val plan = reducer.plan(subject, command)
        val moves = plan.mutations.filterIsInstance<Mutation.Place>().mapNotNull { place ->
            neighbours(place.id)?.let { (above, below) -> TaskCommand.Move(place.repo, place.id, above, below) }
        }
        Change.of(subject.tasks, plan.mutations, moves).also { apply(config, plan.mutations) }
    }

    private fun order(db: TaskDb, state: StateId = todo): List<String> =
        db.reader.rows("SELECT id FROM task WHERE repo = ? AND state = ? ORDER BY bookmarked DESC, ord DESC, id DESC", REPO.value, state.value) {
            it.getString(0).orEmpty()
        }

    @Test
    fun `borrar, deshacer y rehacer, con etiquetas y anclas`() = withStore { store, _ ->
        val original = task(
            "t1",
            body = "Arreglar el login\n![](tasklane:${"a".repeat(64)})",
            tags = listOf("api", "urgente"),
            anchors = listOf(CodeAnchor("src/Login.kt", 42, 0, "fun login()", span = 3)),
            order = 7000,
        )
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(original))))

        val deleted = store.recorded(TaskCommand.Delete(REPO, listOf(original.id)))
        assertNull(store.task(original.id))

        val redo = store.recorded(TaskCommand.Revert(deleted))
        assertEquals(original, store.task(original.id))

        store.recorded(TaskCommand.Revert(redo))
        assertNull(store.task(original.id))
    }

    @Test
    fun `mover una seleccion a Done y deshacerlo devuelve las fechas`() = withStore { store, _ ->
        val tasks = (1..3).map { task("t$it", updatedAt = Instant.parse("2026-09-0${it}T10:00:00Z")) }
        store.apply(CONFIG, listOf(Mutation.Upsert(tasks)))

        val moved = store.recorded(TaskCommand.Batch(tasks.map { TaskCommand.ChangeState(REPO, it.id, TasklaneConfig.DONE) }))
        assertEquals(3, moved.rows.size)
        assertEquals(0, store.countOpen())

        val redo = store.recorded(TaskCommand.Revert(moved))
        assertEquals(tasks, store.tasks(tasks.map { it.id }).sortedBy { it.id.value })
        assertEquals(3, store.countOpen())

        store.recorded(TaskCommand.Revert(redo))
        assertEquals(0, store.countOpen())
    }

    @Test
    fun `reordenar, deshacer y rehacer, aunque haya que reespaciar`() = withStore { store, db ->
        store.apply(manual, listOf(Mutation.Upsert(listOf(task("a", order = 11), task("b", order = 10), task("c", order = 9)))))

        val moved = store.recorded(TaskCommand.Move(REPO, TaskId("c"), TaskId("a"), TaskId("b")), manual)
        assertEquals(listOf("a", "c", "b"), order(db))

        val redo = store.recorded(TaskCommand.Revert(moved), manual)
        assertEquals(listOf("a", "b", "c"), order(db))

        store.recorded(TaskCommand.Revert(redo), manual)
        assertEquals(listOf("a", "c", "b"), order(db))
    }

    /**
     * Soltar dos tarjetas en otra columna del tablero, a mano, entre dos de allí (2.17.0): lo
     * que manda `TasklanePanel.receive`. Un `⌘Z` las devuelve a su columna **y a su sitio**,
     * porque las vecinas que se guardan son las de antes de cambiar de estado.
     */
    @Test
    fun `soltar en otra columna a mano, deshacer y rehacer`() = withStore { store, db ->
        val doing = TasklaneConfig.DOING
        val board = CONFIG.copy(
            states = CONFIG.states.map { if (it.id == todo || it.id == doing) it.copy(manualOrder = true) else it },
        ).normalized()
        store.apply(
            board,
            listOf(
                Mutation.Upsert(
                    listOf(
                        task("a", order = 40),
                        task("b", order = 30),
                        task("c", order = 20),
                        task("d", order = 10),
                        task("x", state = doing, order = 20),
                        task("y", state = doing, order = 10),
                    ),
                ),
            ),
        )
        val b = TaskId("b")
        val c = TaskId("c")
        val drop = TaskCommand.Batch(
            listOf(
                TaskCommand.ChangeState(REPO, b, doing),
                TaskCommand.ChangeState(REPO, c, doing),
                TaskCommand.Move(REPO, b, TaskId("x"), TaskId("y")),
                TaskCommand.Move(REPO, c, b, TaskId("y")),
            ),
        )

        val dropped = store.recorded(drop, board)
        assertEquals(listOf("x", "b", "c", "y"), order(db, doing))
        assertEquals(listOf("a", "d"), order(db))

        val redo = store.recorded(TaskCommand.Revert(dropped), board)
        assertEquals(listOf("a", "b", "c", "d"), order(db))
        assertEquals(listOf("x", "y"), order(db, doing))

        store.recorded(TaskCommand.Revert(redo), board)
        assertEquals(listOf("x", "b", "c", "y"), order(db, doing))
        assertEquals(listOf("a", "d"), order(db))
    }

    @Test
    fun `crear y deshacer no deja rastro, y rehacer la devuelve igual`() = withStore { store, _ ->
        val created = store.recorded(TaskCommand.Create(REPO, "Nueva", tags = listOf("x"), id = TaskId("n")))
        val task = store.task(TaskId("n"))!!

        val redo = store.recorded(TaskCommand.Revert(created))
        assertNull(store.task(TaskId("n")))
        assertEquals(0, store.countOf(REPO))

        store.recorded(TaskCommand.Revert(redo))
        assertEquals(task, store.task(TaskId("n")))
    }

    private fun TaskStore.countOpen(): Int = tasks(listOf("t1", "t2", "t3").map(::TaskId)).count { it.completedAt == null }

    // ------------------------------------------- lo que otro programa hizo entretanto

    /** Dos programas con la misma base: ver `SharedWritersTest`. */
    private fun withOther(block: (ide: TaskStore, other: TaskStore) -> Unit) = withStore { store, db ->
        TaskDb.open(db.file.parent)!!.use { block(store, TaskStore(it)) }
    }

    @Test
    fun `deshacer un cambio de una tarea que el otro borro no hace nada`() = withOther { ide, other ->
        ide.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("a", order = 3), task("b", order = 2), task("c", order = 1)))))
        val edited = ide.recorded(TaskCommand.UpdateBody(REPO, TaskId("a"), "Otra cosa"))
        val moved = ide.recorded(TaskCommand.Move(REPO, TaskId("c"), null, TaskId("b")), manual)
        val created = ide.recorded(TaskCommand.Create(REPO, "Nueva", id = TaskId("d")))
        other.apply(CONFIG, listOf(Mutation.Delete(listOf("a", "b", "c", "d").map(::TaskId))))

        for (change in listOf(edited, moved, created)) ide.recorded(TaskCommand.Revert(change), manual)

        assertEquals(0, ide.countOf(REPO))
    }

    @Test
    fun `deshacer devuelve lo propio y respeta lo que cambio el otro`() = withOther { ide, other ->
        ide.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("a", tags = listOf("api"))))))
        val change = ide.recorded(TaskCommand.UpdateTask(REPO, TaskId("a"), body = "Mío", priorityId = TasklaneConfig.HIGH))
        other.recorded(TaskCommand.UpdateTask(REPO, TaskId("a"), body = "Suyo", tags = listOf("ui")))

        ide.recorded(TaskCommand.Revert(change))

        val now = ide.task(TaskId("a"))!!
        assertEquals("Suyo", now.body)
        assertEquals(listOf("ui"), now.tags)
        assertEquals(TasklaneConfig.NORMAL, now.priorityId)
    }

    /**
     * La principal que ya no está no puede impedir que vuelva su secundaria: el almacén
     * rechazaría el deshacer entero, una y otra vez, y lo borrado no volvería nunca. Vuelve
     * suelta, que es como habría quedado si se hubiera borrado la principal con ella delante.
     */
    @Test
    fun `una secundaria borrada vuelve suelta si el otro borro su principal`() = withOther { ide, other ->
        val child = task("hija").copy(parentId = TaskId("madre"))
        ide.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("madre"), child))))
        val deleted = ide.recorded(TaskCommand.Delete(REPO, listOf(child.id)))
        other.apply(CONFIG, listOf(Mutation.Delete(listOf(TaskId("madre")))))

        ide.recorded(TaskCommand.Revert(deleted))

        assertEquals(child.copy(parentId = null), ide.task(child.id))
    }

    @Test
    fun `una secundaria sacada se queda suelta si el otro borro su principal`() = withOther { ide, other ->
        val child = task("hija").copy(parentId = TaskId("madre"))
        ide.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("madre"), child))))
        val detached = ide.recorded(TaskCommand.UpdateTask(REPO, child.id, parentId = Optional.empty()))
        other.apply(CONFIG, listOf(Mutation.Delete(listOf(TaskId("madre")))))

        ide.recorded(TaskCommand.Revert(detached))

        assertNull(ide.task(child.id)!!.parentId)
    }

    @Test
    fun `borrar la principal con su secundaria y deshacerlo las devuelve juntas`() = withStore { store, _ ->
        val child = task("hija").copy(parentId = TaskId("madre"))
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("madre"), child))))
        val deleted = store.recorded(TaskCommand.Delete(REPO, listOf(TaskId("madre"), child.id)))

        store.recorded(TaskCommand.Revert(deleted))

        assertEquals(child, store.task(child.id))
    }
}
