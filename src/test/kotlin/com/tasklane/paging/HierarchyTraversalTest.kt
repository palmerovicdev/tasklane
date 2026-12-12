package com.tasklane.paging

import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskFilter
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.service.SearchResults
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class HierarchyTraversalTest {
    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private fun task(id: String, parent: TaskId? = null) = Task(
        id = TaskId(id), repo = RepoKey.ROOT, body = id, stateId = TasklaneConfig.TODO,
        priorityId = TasklaneConfig.NORMAL, createdAt = now, updatedAt = now, parentId = parent,
    )

    @Test
    fun `export visits descendants in bounded pages and preserves their depth`() {
        val root = task("root")
        val children = (1..7).map { task("child-$it", root.id) }
        val grandchild = task("grandchild", children[0].id)
        val pager = MemoryPager(listOf(root) + children + grandchild, TasklaneConfig.DEFAULT,
            SearchResults.NONE, TaskFilter.ALL, now, hierarchical = true)
        val seen = mutableListOf<Pair<TaskId, Int>>()

        HierarchyTraversal.visit(root, pager, pageSize = 2) { item, depth -> seen += item.id to depth }

        assertEquals(9, seen.size)
        assertEquals(root.id to 0, seen.first())
        assertEquals(7, seen.count { it.second == 1 })
        assertEquals(grandchild.id to 2, seen.single { it.second == 2 })
        assertEquals(seen.indexOf(children[0].id to 1) + 1, seen.indexOf(grandchild.id to 2))
    }

    @Test
    fun `deep hierarchies are exported without recursive calls`() {
        val tasks = mutableListOf(task("root"))
        repeat(1_500) { index -> tasks += task("child-$index", tasks.last().id) }
        val pager = MemoryPager(tasks, TasklaneConfig.DEFAULT, SearchResults.NONE, TaskFilter.ALL, now, hierarchical = true)
        var count = 0
        var deepest = 0

        HierarchyTraversal.visit(tasks.first(), pager) { _, depth -> count++; deepest = depth }

        assertEquals(1_501, count)
        assertEquals(1_500, deepest)
    }

    @Test
    fun `export does not query every leaf for nonexistent children`() {
        val root = task("root")
        val tasks = listOf(root) + (1..100).map { task("child-$it", root.id) }
        val base = MemoryPager(tasks, TasklaneConfig.DEFAULT, SearchResults.NONE, TaskFilter.ALL, now, hierarchical = true)
        var childQueries = 0
        val pager = object : TaskPager by base {
            override fun childPage(parent: TaskId, limit: Int, after: Cursor?): ChildPage {
                childQueries++
                return base.childPage(parent, limit, after)
            }
        }

        var written = 0
        HierarchyTraversal.visit(root, pager, pageSize = 20) { _, _ -> written++ }

        assertEquals(101, written)
        assertEquals(5, childQueries)
    }
}
