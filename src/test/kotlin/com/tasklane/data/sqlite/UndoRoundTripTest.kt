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
import org.junit.Assert.assertTrue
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
        val targets = reducer.targetsOf(command)
        val seen = if (command is TaskCommand.Revert) around(targets) else tasks(targets)
        val subject = TaskReducer.Subject(config, seen) { nextOrder(REPO) }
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

    private fun state(id: String, to: StateId) = TaskCommand.ChangeState(REPO, TaskId(id), to)

    private fun TaskStore.family(vararg closed: String) = apply(
        CONFIG,
        listOf(
            Mutation.Upsert(
                listOf(task("madre"), task("hija").copy(parentId = TaskId("madre"))).map {
                    if (it.id.value in closed) it.copy(stateId = TasklaneConfig.DONE, completedAt = it.updatedAt) else it
                },
            ),
        ),
    )

    /** Rechazarlo lo dejaría en la pila, y con él todo lo anterior, sin poder deshacerse nunca. */
    @Test
    fun `una secundaria abierta vuelve suelta si el otro termino su principal`() = withOther { ide, other ->
        ide.family()
        val deleted = ide.recorded(TaskCommand.Delete(REPO, listOf(TaskId("hija"))))
        other.recorded(state("madre", TasklaneConfig.DONE))

        ide.recorded(TaskCommand.Revert(deleted))

        assertEquals(todo, ide.task(TaskId("hija"))!!.stateId)
        assertNull(ide.task(TaskId("hija"))!!.parentId)
        assertEquals(TasklaneConfig.DONE, ide.task(TaskId("madre"))!!.stateId)
    }

    @Test
    fun `volver bajo su principal la deja suelta si el otro puso la principal debajo de ella`() = withOther { ide, other ->
        ide.family()
        val detached = ide.recorded(TaskCommand.UpdateTask(REPO, TaskId("hija"), parentId = Optional.empty()))
        other.recorded(TaskCommand.UpdateTask(REPO, TaskId("madre"), parentId = Optional.of(TaskId("hija"))))

        ide.recorded(TaskCommand.Revert(detached))

        assertNull(ide.task(TaskId("hija"))!!.parentId)
        assertEquals(TaskId("hija"), ide.task(TaskId("madre"))!!.parentId)
    }

    @Test
    fun `reabrir una secundaria al deshacer la suelta si el otro termino su principal`() = withOther { ide, other ->
        ide.family()
        val done = ide.recorded(state("hija", TasklaneConfig.DONE))
        other.recorded(state("madre", TasklaneConfig.DONE))

        ide.recorded(TaskCommand.Revert(done))

        assertEquals(todo, ide.task(TaskId("hija"))!!.stateId)
        assertNull(ide.task(TaskId("hija"))!!.parentId)
    }

    /** Lo que se rehace es todo menos terminar la que ya no se puede terminar. */
    @Test
    fun `rehacer terminar una rama deja abierta la principal si el otro le puso una secundaria abierta`() = withOther { ide, other ->
        ide.family()
        val done = ide.recorded(TaskCommand.Batch(listOf(state("hija", TasklaneConfig.DONE), state("madre", TasklaneConfig.DONE))))
        val redo = ide.recorded(TaskCommand.Revert(done))
        other.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("otra").copy(parentId = TaskId("madre"))))))

        val again = ide.recorded(TaskCommand.Revert(redo))

        assertEquals(TasklaneConfig.DONE, ide.task(TaskId("hija"))!!.stateId)
        assertEquals(todo, ide.task(TaskId("madre"))!!.stateId)
        assertNull(ide.task(TaskId("madre"))!!.completedAt)
        assertEquals(TaskId("madre"), ide.task(TaskId("otra"))!!.parentId)

        // Y se sigue pudiendo deshacer lo que sí se rehízo.
        ide.recorded(TaskCommand.Revert(again))
        assertEquals(todo, ide.task(TaskId("hija"))!!.stateId)
    }

    @Test
    fun `sin nadie mas, deshacer y rehacer una rama la termina entera`() = withStore { store, _ ->
        store.family()
        val done = store.recorded(TaskCommand.Batch(listOf(state("hija", TasklaneConfig.DONE), state("madre", TasklaneConfig.DONE))))
        val redo = store.recorded(TaskCommand.Revert(done))
        assertEquals(TaskId("madre"), store.task(TaskId("hija"))!!.parentId)
        assertEquals(todo, store.task(TaskId("madre"))!!.stateId)

        store.recorded(TaskCommand.Revert(redo))

        assertEquals(listOf(TasklaneConfig.DONE, TasklaneConfig.DONE), listOf("hija", "madre").map { store.task(TaskId(it))!!.stateId })
        assertEquals(TaskId("madre"), store.task(TaskId("hija"))!!.parentId)
    }

    /** Deshacer un campo no toca de quién cuelga ahora: eso lo cambió otro. */
    @Test
    fun `deshacer una edicion respeta la principal que le puso el otro`() = withOther { ide, other ->
        ide.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("madre"), task("a")))))
        val edited = ide.recorded(TaskCommand.UpdateBody(REPO, TaskId("a"), "Otra cosa"))
        other.recorded(TaskCommand.UpdateTask(REPO, TaskId("a"), parentId = Optional.of(TaskId("madre"))))

        ide.recorded(TaskCommand.Revert(edited))

        assertEquals(task("a").body, ide.task(TaskId("a"))!!.body)
        assertEquals(TaskId("madre"), ide.task(TaskId("a"))!!.parentId)
    }

    /** La base devuelve las etiquetas ordenadas, y no como se añadieron. */
    @Test
    fun `anadir una etiqueta que va antes que las otras se deshace y se rehace`() = withOther { ide, _ ->
        ide.recorded(TaskCommand.Create(REPO, "una", tags = listOf("ui"), id = TaskId("t")))
        val added = ide.recorded(TaskCommand.AddTags(REPO, TaskId("t"), listOf("api")))
        assertEquals(listOf("api", "ui"), ide.task(TaskId("t"))!!.tags)

        val undone = ide.recorded(TaskCommand.Revert(added))
        assertEquals(listOf("ui"), ide.task(TaskId("t"))!!.tags)

        ide.recorded(TaskCommand.Revert(undone))
        assertEquals(listOf("api", "ui"), ide.task(TaskId("t"))!!.tags)
    }

    /** Deshacer lo propio no se lleva lo que escribió otro: ni el texto ni lo que colgó de ella. */
    @Test
    fun `deshacer una creacion no borra lo que otro escribio despues`() = withOther { ide, other ->
        val edited = ide.recorded(TaskCommand.Create(REPO, "Idea", id = TaskId("editada")))
        val filled = ide.recorded(TaskCommand.Create(REPO, "Plan", id = TaskId("con-hija")))
        other.recorded(TaskCommand.UpdateBody(REPO, TaskId("editada"), "Idea, con lo que se averiguó"))
        other.recorded(TaskCommand.Create(REPO, "Un paso", stateId = TasklaneConfig.DONE, id = TaskId("paso"), parentId = TaskId("con-hija")))

        assertTrue(ide.recorded(TaskCommand.Revert(edited)).isEmpty)
        assertTrue(ide.recorded(TaskCommand.Revert(filled)).isEmpty)

        assertEquals("Idea, con lo que se averiguó", ide.task(TaskId("editada"))!!.body)
        assertEquals(TaskId("con-hija"), ide.task(TaskId("paso"))!!.parentId)
    }

    @Test
    fun `deshacer varias creadas a la vez quita las que nadie toco y rehacer las devuelve`() = withOther { ide, other ->
        val many = ide.recorded(
            TaskCommand.CreateMany(
                REPO,
                listOf(
                    TaskCommand.Create(REPO, "una", tags = listOf("ui", "api"), id = TaskId("una")),
                    TaskCommand.Create(REPO, "suya", id = TaskId("suya"), parentId = TaskId("una")),
                    TaskCommand.Create(REPO, "dos", id = TaskId("dos")),
                ),
            ),
        )
        other.recorded(TaskCommand.UpdateBody(REPO, TaskId("dos"), "dos, cambiada"))

        val undone = ide.recorded(TaskCommand.Revert(many))
        assertNull(ide.task(TaskId("una")))
        assertNull(ide.task(TaskId("suya")))
        assertEquals("dos, cambiada", ide.task(TaskId("dos"))!!.body)

        ide.recorded(TaskCommand.Revert(undone))
        assertEquals(TaskId("una"), ide.task(TaskId("suya"))!!.parentId)
        assertEquals("dos, cambiada", ide.task(TaskId("dos"))!!.body)
    }
}
