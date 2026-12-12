package com.tasklane.paging

import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskFilter
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.domain.query.TaskQuery
import com.tasklane.service.HierarchyContext
import com.tasklane.service.SearchResults
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class HierarchyContextTest {
    private val now = Instant.parse("2026-09-15T10:00:00Z")

    private fun task(id: String) = Task(
        id = TaskId(id), repo = RepoKey.ROOT, body = id,
        stateId = TasklaneConfig.TODO, priorityId = TasklaneConfig.NORMAL,
        createdAt = now, updatedAt = now,
    )

    @Test
    fun `overdue child keeps its non overdue ancestors as expanded context`() {
        val root = task("root")
        val intermediate = task("intermediate").copy(parentId = root.id)
        val child = task("child").copy(parentId = intermediate.id, dueDate = now.minusSeconds(60))
        val all = listOf(root, intermediate, child).associateBy { it.id }
        val (context, expanded) = HierarchyContext.overdue(listOf(child)) { ids -> ids.mapNotNull(all::get) }
        val pager = MemoryPager(context.tasks, TasklaneConfig.DEFAULT, context, TaskFilter.ALL, now,
            hierarchical = true, openOnSearch = expanded)

        assertEquals(listOf(root.id), pager.page(PageQuery(TasklaneConfig.TODO)).items.map { it.id })
        assertEquals(setOf(root.id, intermediate.id), pager.suggestedExpansion())
        assertEquals(listOf(intermediate.id), pager.children(root.id, 50).items.map { it.id })
        assertEquals(listOf(child.id), pager.children(intermediate.id, 50).items.map { it.id })
    }

    @Test
    fun `search filter keeps a matching child's unmarked parent as context`() {
        val root = task("root")
        val child = task("child").copy(parentId = root.id, bookmarked = true)
        val found = SearchResults("child", TaskQuery.EMPTY, mapOf(child.id to 10), listOf(child))
        val all = listOf(root, child).associateBy { it.id }
        val (context, expanded) = HierarchyContext.filtered(found, TaskFilter.BOOKMARKED, now) { ids ->
            ids.mapNotNull(all::get)
        }
        val pager = MemoryPager(context.tasks, TasklaneConfig.DEFAULT, context, TaskFilter.ALL, now,
            hierarchical = true, openOnSearch = expanded)

        assertEquals(listOf(root.id), pager.page(PageQuery(TasklaneConfig.TODO)).items.map { it.id })
        assertEquals(listOf(child.id), pager.children(root.id, 50).items.map { it.id })
    }
}
