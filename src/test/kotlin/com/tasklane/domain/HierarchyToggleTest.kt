package com.tasklane.domain

import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.domain.command.HierarchyToggle
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class HierarchyToggleTest {
    private fun child(id: String, parent: String?, closed: Boolean = false) =
        task(id, state = if (closed) TasklaneConfig.DONE else TasklaneConfig.TODO).copy(parentId = parent?.let(::TaskId))

    private fun flipped(all: List<Task>, vararg selected: String): List<String> {
        val byId = all.associateBy { it.id }
        fun path(id: TaskId) = generateSequence(byId[id]) { task -> task.parentId?.let(byId::get) }.map { it.id }.toList().reversed()
        return HierarchyToggle.of(
            selected.map { byId.getValue(TaskId(it)) },
            isTerminal = { it.stateId == TasklaneConfig.DONE },
            path = ::path,
        ).map { it.id.value }
    }

    @Test
    fun `a closed subtask stays closed when its parent is being closed`() {
        assertEquals(listOf("p"), flipped(listOf(child("p", null), child("x", "p", closed = true)), "p", "x"))
    }

    @Test
    fun `also with levels in between`() {
        val tree = listOf(child("a", null), child("b", "a"), child("c", "b"), child("d", "c", closed = true))
        assertEquals(listOf("a"), flipped(tree, "a", "d"))
    }

    @Test
    fun `a task selected from two tag groups flips once`() {
        assertEquals(listOf("p"), flipped(listOf(child("p", null)), "p", "p"))
    }

    @Test
    fun `unrelated open and closed tasks still flip each one`() {
        assertEquals(listOf("a", "b"), flipped(listOf(child("a", null), child("b", null, closed = true)), "a", "b"))
    }

    @Test
    fun `reopening a whole closed branch keeps every task`() {
        val tree = listOf(child("p", null, closed = true), child("x", "p", closed = true))
        assertEquals(listOf("p", "x"), flipped(tree, "p", "x"))
    }
}
