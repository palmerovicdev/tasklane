package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

class TaskHierarchyRulesTest {
    @Test
    fun `parent and child may complete together in one transaction`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))
        val closedAt = Instant.parse("2026-01-02T00:00:00Z")

        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(
            parent.copy(stateId = TasklaneConfig.DONE, completedAt = closedAt),
            child.copy(stateId = TasklaneConfig.DONE, completedAt = closedAt),
        ))))

        assertEquals(TasklaneConfig.DONE, store.task(parent.id)?.stateId)
        assertEquals(TasklaneConfig.DONE, store.task(child.id)?.stateId)
    }

    @Test
    fun `a grandchild prevents closing its ancestors and rolls back the batch`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        val grandchild = task("grandchild").copy(parentId = child.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child, grandchild))))

        assertThrows(IllegalArgumentException::class.java) {
            store.apply(CONFIG, listOf(Mutation.Upsert(listOf(
                parent.copy(stateId = TasklaneConfig.DONE), child.copy(stateId = TasklaneConfig.DONE),
            ))))
        }
        assertEquals(TasklaneConfig.TODO, store.task(parent.id)?.stateId)
        assertEquals(TasklaneConfig.TODO, store.task(child.id)?.stateId)
        assertEquals(TasklaneConfig.TODO, store.task(grandchild.id)?.stateId)
    }

    @Test
    fun `a parent in another repository is rejected`() = withStore { store, _ ->
        val parent = task("parent", repo = com.tasklane.domain.model.RepoKey("other"))
        val child = task("child").copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent))))
        assertThrows(IllegalArgumentException::class.java) {
            store.apply(CONFIG, listOf(Mutation.Upsert(listOf(child))))
        }
        assertEquals(null, store.task(child.id))
    }
    @Test
    fun `a parent cannot complete while its child is open`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))

        assertThrows(IllegalArgumentException::class.java) {
            store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent.copy(stateId = TasklaneConfig.DONE)))))
        }
        assertEquals(parent.stateId, store.task(parent.id)?.stateId)
        assertEquals(child.stateId, store.task(child.id)?.stateId)
    }

    @Test
    fun `a child cannot reopen while its parent is completed`() = withStore { store, _ ->
        val now = Instant.parse("2026-01-02T00:00:00Z")
        val parent = task("parent", state = TasklaneConfig.DONE, completedAt = now)
        val child = task("child", state = TasklaneConfig.DONE, completedAt = now).copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))

        assertThrows(IllegalArgumentException::class.java) {
            store.apply(CONFIG, listOf(Mutation.Upsert(listOf(child.copy(stateId = TasklaneConfig.TODO, completedAt = null)))))
        }
        assertEquals(TasklaneConfig.DONE, store.task(child.id)?.stateId)
        assertEquals(TasklaneConfig.DONE, store.task(parent.id)?.stateId)
    }
    @Test
    fun `a task cannot become a descendant of itself`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))

        assertThrows(IllegalArgumentException::class.java) {
            store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent.copy(parentId = child.id)))))
        }
        assertEquals(null, store.task(parent.id)?.parentId)
        assertEquals(parent.id, store.task(child.id)?.parentId)
    }

    @Test
    fun `a task cannot refer to a missing parent`() = withStore { store, _ ->
        val child = task("child").copy(parentId = com.tasklane.domain.model.TaskId("missing"))
        assertThrows(IllegalArgumentException::class.java) {
            store.apply(CONFIG, listOf(Mutation.Upsert(listOf(child))))
        }
        assertEquals(null, store.task(child.id))
    }
    @Test
    fun `bulk state reassignment cannot close a parent with an open child`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child", state = TasklaneConfig.DOING).copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))

        assertThrows(IllegalArgumentException::class.java) {
            store.apply(
                CONFIG,
                listOf(Mutation.Reassign(TasklaneConfig.TODO, TasklaneConfig.DONE, Instant.parse("2026-01-02T00:00:00Z"))),
            )
        }
        assertEquals(TasklaneConfig.TODO, store.task(parent.id)?.stateId)
        assertEquals(TasklaneConfig.DOING, store.task(child.id)?.stateId)
    }
    @Test
    fun `deleting a parent keeps its children as roots without detaching grandchildren`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        val grandchild = task("grandchild").copy(parentId = child.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child, grandchild))))

        store.apply(CONFIG, listOf(Mutation.Delete(listOf(parent.id))))

        assertEquals(null, store.task(parent.id))
        assertEquals(null, store.task(child.id)?.parentId)
        assertEquals(child.id, store.task(grandchild.id)?.parentId)
    }
}
