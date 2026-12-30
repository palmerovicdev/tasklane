package com.tasklane.ui

import com.intellij.ui.CheckedTreeNode
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.paging.ChildProgress
import com.tasklane.ui.toolwindow.SubtaskGuides
import com.tasklane.ui.toolwindow.TaskNode
import com.tasklane.ui.toolwindow.TaskTreeModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import javax.swing.JTree

class SubtaskGuidesTest {
    private fun node(id: String, children: Int = 0) = TaskNode(
        Task(
            id = TaskId(id), repo = RepoKey.ROOT, body = id, stateId = TasklaneConfig.TODO,
            priorityId = TasklaneConfig.NORMAL, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH,
        ),
        false,
        if (children > 0) ChildProgress(0, children) else null,
    )

    /** parent > (first > deep, last), then a sibling of the parent. */
    @Test
    fun `each subtask gets an elbow and open branches keep their trunk`() {
        val root = CheckedTreeNode("root")
        val parent = node("parent", 2)
        val first = node("first", 1)
        first.add(node("deep"))
        parent.add(first)
        parent.add(node("last"))
        root.add(parent)
        root.add(node("sibling"))
        val tree = JTree(TaskTreeModel(root)).apply {
            isRootVisible = false
            setSize(300, 400)
            var row = 0
            while (row < rowCount) expandRow(row++)
        }
        assertEquals(5, tree.rowCount)

        assertTrue("top-level cards have no guide", SubtaskGuides.linesOf(tree, 0).isEmpty())
        assertTrue(SubtaskGuides.linesOf(tree, 4).isEmpty())

        fun bottom(row: Int) = tree.getRowBounds(row).let { it.y + it.height }
        val (trunk, elbow) = SubtaskGuides.linesOf(tree, 1)
        assertEquals("first goes on down to its sibling", bottom(1), trunk.y2)
        assertTrue("the elbow stays outside the card", elbow.x2 < tree.getRowBounds(1).x)

        val deep = SubtaskGuides.linesOf(tree, 2)
        assertEquals("its own two strokes, and the trunk that passes by", 3, deep.size)
        assertEquals(trunk.x1, deep.last().x1)

        assertTrue("the last one stops at its elbow", SubtaskGuides.linesOf(tree, 3).first().y2 < bottom(3))
    }
}
