package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.command.TaskReducer
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskFilter
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.paging.PageQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Las notas (3.0.0) son filas de `task` en el estado reservado [TasklaneConfig.NOTE]. Lo
 * que se prueba aquí es lo que hace que eso sea seguro: la renormalización no las aparca,
 * lo que una versión anterior aparcó vuelve a ser nota, y se paginan como cualquier estado.
 */
class NoteStoreTest {

    private fun TaskStore.put(vararg tasks: Task) = apply(CONFIG, listOf(Mutation.Upsert(tasks.toList())))

    private fun assertCountersMatch(db: TaskDb) {
        val real = db.writer.rows(
            "SELECT repo, state, count(*), sum(completed_at = ${TaskSchema.NO_DATE}), sum(bookmarked) " +
                "FROM task GROUP BY repo, state",
        ) { listOf(it.getString(0), it.getString(1), it.getInt(2), it.getInt(3), it.getInt(4)) }
        val kept = db.writer.rows("SELECT repo, state, n, n_open, n_marked FROM counter WHERE n > 0") {
            listOf(it.getString(0), it.getString(1), it.getInt(2), it.getInt(3), it.getInt(4))
        }
        assertEquals(real.sortedBy { it.toString() }, kept.sortedBy { it.toString() })
    }

    @Test
    fun `cambiar los ajustes no aparca las notas`() = withStore { store, db ->
        store.put(task("n", state = TasklaneConfig.NOTE), task("d", state = TasklaneConfig.DOING))

        val without = CONFIG.copy(states = CONFIG.states.filterNot { it.id == TasklaneConfig.DOING }).normalized()
        val applied = store.apply(without, listOf(Mutation.Renormalize(CONFIG)))

        assertEquals("sólo se aparca la de Doing", setOf(TaskId("d")), applied.parked.ids)
        val note = store.task(TaskId("n"))!!
        assertEquals(TasklaneConfig.NOTE, note.stateId)
        assertTrue(note.extra.isEmpty())
        assertCountersMatch(db)
    }

    /**
     * Una versión anterior no conoce `n-note`: en el primer paso por los ajustes manda las
     * notas al estado por defecto con `origStateId`. Al volver a esta versión tienen que
     * volver a ser notas, también al arrancar —sin esperar a que alguien toque los ajustes—.
     */
    @Test
    fun `una nota aparcada por una version anterior vuelve a ser nota`() = withStore { store, db ->
        val parkedByOldVersion = task(
            "n",
            state = TasklaneConfig.TODO,
            dueDate = Instant.parse("2026-12-01T00:00:00Z"),
            extra = mapOf(TaskReducer.ORIG_STATE to TasklaneConfig.NOTE.value),
        )
        val parkedTask = task("d", state = TasklaneConfig.TODO, extra = mapOf(TaskReducer.ORIG_STATE to "s-gone"))
        store.put(parkedByOldVersion, parkedTask)

        store.apply(CONFIG, listOf(Mutation.Unpark))

        val note = store.task(TaskId("n"))!!
        assertEquals(TasklaneConfig.NOTE, note.stateId)
        assertTrue("la marca se va al volver", note.extra.isEmpty())
        assertNull("una nota no vence, aunque se le pusiera fecha siendo tarea", note.dueDate)
        assertNull(note.completedAt)

        val still = store.task(TaskId("d"))!!
        assertEquals("lo que apunta a un estado que no existe sigue aparcado", TasklaneConfig.TODO, still.stateId)
        assertEquals("s-gone", still.extra[TaskReducer.ORIG_STATE])
        assertCountersMatch(db)
    }

    @Test
    fun `devolver lo aparcado sin nada aparcado no escribe`() = withStore { store, _ ->
        store.put(task("a"), task("n", state = TasklaneConfig.NOTE))
        assertEquals(0, store.apply(CONFIG, listOf(Mutation.Unpark)).rows)
    }

    @Test
    fun `las notas se paginan en su orden manual y se cuentan aparte`() = withStore { store, db ->
        store.put(
            task("a", state = TasklaneConfig.NOTE, order = 3000),
            task("b", state = TasklaneConfig.NOTE, order = 1000),
            task("c", state = TasklaneConfig.NOTE, order = 2000),
            task("t", state = TasklaneConfig.TODO),
        )
        val pager = SqlitePager(
            sql = db.reader,
            repo = REPO,
            config = CONFIG,
            filter = TaskFilter.ALL,
            now = Instant.parse("2026-11-10T10:00:00Z"),
            zone = ZoneOffset.UTC,
            today = LocalDate.parse("2026-11-10"),
        )

        assertEquals(3, pager.counts()[TasklaneConfig.NOTE])
        assertEquals(1, pager.counts()[TasklaneConfig.TODO])
        val page = pager.page(PageQuery(TasklaneConfig.NOTE, null, 10), null)
        // El orden manual va de `ord` mayor a menor: lo nuevo, arriba. Ver `task_manual`.
        assertEquals(listOf("a", "c", "b"), page.items.map { it.id.value })
    }
}
