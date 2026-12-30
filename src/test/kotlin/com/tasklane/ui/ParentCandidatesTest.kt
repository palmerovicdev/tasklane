package com.tasklane.ui

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.ui.editor.Candidate
import com.tasklane.ui.editor.ParentCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What *Subtask of* and *Make Subtask Of…* offer as a parent. */
class ParentCandidatesTest {
    private fun child(id: String, parent: String, closed: Boolean = false) =
        task(id, state = if (closed) TasklaneConfig.DONE else TasklaneConfig.TODO).copy(parentId = TaskId(parent))

    private val roots = listOf(task("a"), task("b"))
    private val below = listOf(child("a1", "a"), child("a2", "a", closed = true), child("a11", "a1"), child("b1", "b", closed = true))

    private fun ids(cards: List<Candidate>): List<String> = cards.flatMap { listOf(it.task.id.value) + ids(it.children) }

    private fun tree(completed: Boolean = false, vararg exclude: String) =
        ParentCandidates.tree(CONFIG, roots, below, completed, exclude.mapTo(HashSet(), ::TaskId))

    @Test
    fun `subtasks hang from their parent and completed ones wait to be asked for`() {
        assertEquals(listOf("a", "a1", "a11", "b"), ids(tree()))
        assertEquals(listOf("a", "a1", "a11", "a2", "b", "b1"), ids(tree(completed = true)))
    }

    @Test
    fun `the counter tells the truth about hidden ones but does not appear without rows to open`() {
        val (a, b) = tree()
        assertEquals(1, a.progress?.done)
        assertEquals(2, a.progress?.total)
        assertNull(b.progress)
    }

    @Test
    fun `a task being moved is not offered nor anything below it`() {
        assertEquals(listOf("a", "b"), ids(tree(exclude = arrayOf("a1"))))
        assertEquals(listOf("b"), ids(tree(exclude = arrayOf("a"))))
    }

    @Test
    fun `a subtask in another state is offered once, inside its parent`() {
        val doing = child("a1", "a").copy(stateId = TasklaneConfig.DOING)
        val cards = ParentCandidates.tree(CONFIG, listOf(task("a"), doing), listOf(doing), false, emptySet())
        assertEquals(listOf("a", "a1"), ids(cards))
    }

    @Test
    fun `a subtask whose parent is not shown keeps its own card`() {
        val closed = child("a1", "a", closed = true)
        val open = child("a11", "a1")
        val cards = ParentCandidates.tree(CONFIG, listOf(task("a"), open), listOf(closed, open), false, emptySet())
        assertEquals(listOf("a", "a11"), ids(cards))
    }
}
