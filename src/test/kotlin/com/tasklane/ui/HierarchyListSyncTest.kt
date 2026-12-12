package com.tasklane.ui

import com.intellij.ui.CheckedTreeNode
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskFilter
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.paging.MemoryPager
import com.tasklane.service.SearchResults
import com.tasklane.ui.toolwindow.ListSync
import com.tasklane.ui.toolwindow.TaskNode
import com.tasklane.ui.toolwindow.TaskTreeModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import javax.swing.JTree

class HierarchyListSyncTest {
    private val now = Instant.parse("2026-09-15T10:00:00Z")
    private val config = TasklaneConfig.DEFAULT.normalized()

    private fun task(id: String) = Task(
        id = TaskId(id), repo = RepoKey.ROOT, body = id,
        stateId = TasklaneConfig.TODO, priorityId = TasklaneConfig.NORMAL,
        createdAt = now, updatedAt = now,
    )

    @Test
    fun `children appear only under their parent including done tasks and recursive children`() {
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id, stateId = TasklaneConfig.DONE, completedAt = now)
        val grandchild = task("grandchild").copy(parentId = child.id, stateId = TasklaneConfig.DONE, completedAt = now)
        val root = CheckedTreeNode("root")
        val tree = JTree(TaskTreeModel(root)).apply { isRootVisible = false }
        val pager = MemoryPager(listOf(parent, child, grandchild), config, SearchResults.NONE, TaskFilter.ALL, now, hierarchical = true)
        val list = ListSync(tree, TasklaneConfig.TODO).apply { this.pager = pager }

        list.sync()
        assertEquals(1, tree.rowCount)
        val parentNode = tree.getPathForRow(0).lastPathComponent as TaskNode
        assertTrue(parentNode.hasChildren)

        list.toggledTask(parent.id, true)
        list.sync()
        assertEquals(2, tree.rowCount)
        val childNode = tree.getPathForRow(1).lastPathComponent as TaskNode
        assertEquals(child.id, childNode.task.id)
        assertTrue(childNode.isChecked)
        assertTrue(childNode.hasChildren)

        list.toggledTask(child.id, true)
        list.sync()
        assertEquals(grandchild.id, (tree.getPathForRow(2).lastPathComponent as TaskNode).task.id)
        list.toggledTask(parent.id, false)
        list.sync()
        assertEquals(1, tree.rowCount)
        assertFalse(tree.isExpanded(0))
    }
}
