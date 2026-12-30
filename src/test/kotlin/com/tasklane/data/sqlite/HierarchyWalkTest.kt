package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** What the list asks before closing, reopening or deleting a parent. */
class HierarchyWalkTest {
    private val at = Instant.parse("2026-01-02T00:00:00Z")
    private fun Collection<com.tasklane.domain.model.Task>.names() = map { it.id.value }.toSet()

    @Test
    fun `descendants reach every level and openOnly leaves out what is done`() = withStore { store, _ ->
        val parent = task("parent")
        val open = task("open").copy(parentId = parent.id)
        val deep = task("deep").copy(parentId = open.id)
        val done = task("done", state = TasklaneConfig.DONE, completedAt = at).copy(parentId = parent.id)
        val other = task("other")
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, open, deep, done, other))))

        assertEquals(setOf("open", "deep", "done"), store.descendants(listOf(parent.id), openOnly = false).names())
        assertEquals(setOf("open", "deep"), store.descendants(listOf(parent.id), openOnly = true).names())
        assertEquals(emptySet<String>(), store.descendants(listOf(other.id), openOnly = false).names())
        assertEquals(emptySet<String>(), store.descendants(emptyList(), openOnly = false).names())
    }

    @Test
    fun `the closed lineage is the task itself and the closed ones above it`() = withStore { store, _ ->
        val top = task("top")
        val middle = task("middle", state = TasklaneConfig.DONE, completedAt = at).copy(parentId = top.id)
        val leaf = task("leaf", state = TasklaneConfig.DONE, completedAt = at).copy(parentId = middle.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(top, middle, leaf))))

        assertEquals(setOf("leaf", "middle"), store.closedLineage(listOf(leaf.id)).names())
        assertEquals(emptySet<String>(), store.closedLineage(listOf(top.id)).names())
    }
}
