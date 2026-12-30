package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.model.PriorityId
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/**
 * Lo que se cuenta y se ordena después de mover muchas tareas de golpe. Las que llevan algo en
 * `extra` van una a una y las demás en una sentencia: cada una se cuenta una vez.
 */
class ParkedCountersTest {

    private val low = PriorityId("p-low")
    private val awkward = mapOf("otra" to "x")

    @Test
    fun `aparcar un estado cuenta una vez las tareas que ya llevaban algo`() = withStore { store, db ->
        val tasks = listOf(task("a", state = TasklaneConfig.DOING), task("b", state = TasklaneConfig.DOING, extra = awkward))
        store.write { store.apply(CONFIG, listOf(Mutation.Upsert(tasks))) }

        val without = CONFIG.copy(states = CONFIG.states.filter { it.id != TasklaneConfig.DOING }).normalized()
        store.write { store.apply(without, listOf(Mutation.Renormalize(CONFIG))) }

        assertEquals(emptyList<String>(), StoreAudit.check(db.writer))
        assertEquals(2, store.countOf(REPO))
    }

    @Test
    fun `aparcar una prioridad cuenta una vez las tareas que ya llevaban algo`() = withStore { store, db ->
        val tasks = listOf(task("a", priority = low), task("b", priority = low, extra = awkward))
        store.write { store.apply(CONFIG, listOf(Mutation.Upsert(tasks))) }

        val without = CONFIG.copy(priorities = CONFIG.priorities.filter { it.id != low }).normalized()
        store.write { store.apply(without, listOf(Mutation.Renormalize(CONFIG))) }

        assertEquals(emptyList<String>(), StoreAudit.check(db.writer))
    }

    @Test
    fun `reasignar una prioridad pone al dia las que van por fecha de completado y no la tienen`() = withStore { store, db ->
        store.write { store.apply(CONFIG, listOf(Mutation.Upsert(listOf(task("a", state = TasklaneConfig.DONE, priority = low))))) }
        val at = Instant.parse("2026-09-01T00:00:00Z")

        store.write { store.apply(CONFIG, listOf(Mutation.Reprioritize(low, PriorityId("p-high"), at))) }

        val dates = db.reader.rows("SELECT sort_date, updated_at FROM task") { it.getLong(0) to it.getLong(1) }
        assertEquals(listOf(at.toEpochMilli() to at.toEpochMilli()), dates)
    }
}
