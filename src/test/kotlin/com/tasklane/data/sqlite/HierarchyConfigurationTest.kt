package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class HierarchyConfigurationTest {
    @Test
    fun `state reassignment is checked without altering tasks`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child", state = TasklaneConfig.DOING).copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))

        val problem = store.hierarchyConfigurationProblem(
            CONFIG, CONFIG, mapOf(TasklaneConfig.TODO to TasklaneConfig.DONE), Instant.EPOCH,
        )

        assertNotNull(problem)
        assertEquals(parent, store.task(parent.id))
        assertEquals(child, store.task(child.id))
    }
    @Test
    fun `configuration that closes a parent but not its child is rejected without writes`() = withStore { store, db ->
        val parent = task("parent")
        val child = task("child", state = TasklaneConfig.DOING).copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))
        val next = CONFIG.copy(states = CONFIG.states.map {
            if (it.id == TasklaneConfig.TODO) it.copy(terminal = true) else it
        })

        assertNotNull(store.hierarchyConfigurationProblem(CONFIG, next, emptyMap(), Instant.EPOCH))
        assertEquals(0, db.writer.count("SELECT state_terminal FROM task WHERE id = 'parent'"))
        assertEquals(parent, store.task(parent.id))
        assertEquals(child, store.task(child.id))
    }

    @Test
    fun `valid configuration can be checked without changing stored tasks`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child", state = TasklaneConfig.DOING).copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))
        val next = CONFIG.copy(states = CONFIG.states.map {
            if (it.id == TasklaneConfig.TODO || it.id == TasklaneConfig.DOING) it.copy(terminal = true) else it
        })

        assertNull(store.hierarchyConfigurationProblem(CONFIG, next, emptyMap(), Instant.EPOCH))
        assertEquals(parent, store.task(parent.id))
        assertEquals(child, store.task(child.id))
    }
}
