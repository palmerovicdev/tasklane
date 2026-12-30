package com.tasklane.paging

import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import java.util.ArrayDeque

/** Streams a hierarchy in preorder without loading an entire sibling list or using the call stack. */
internal object HierarchyTraversal {
    private class Frame(val id: TaskId, val depth: Int) {
        var cursor: Cursor? = null
        var items: List<Task> = emptyList()
        var parents: Set<TaskId> = emptySet()
        var index = 0
        var finished = false
    }

    fun visit(root: Task, pager: TaskPager, pageSize: Int = TaskPager.PAGE, emit: (Task, Int) -> Unit) {
        require(pageSize > 0)
        emit(root, 0)
        if (root.id !in pager.parentsWithChildren(listOf(root.id))) return
        val active = hashSetOf(root.id)
        val stack = ArrayDeque<Frame>()
        stack.addLast(Frame(root.id, 1))
        while (stack.isNotEmpty()) {
            val frame = stack.last()
            if (frame.index == frame.items.size) {
                if (frame.finished) {
                    active.remove(frame.id)
                    stack.removeLast()
                    continue
                }
                val page = pager.childPage(frame.id, pageSize, frame.cursor)
                check(page.items.isNotEmpty() || page.next == null) { "An empty child page cannot have a continuation." }
                frame.items = page.items
                frame.parents = pager.parentsWithChildren(page.items.map { it.id })
                frame.index = 0
                frame.cursor = page.next
                frame.finished = page.next == null
                continue
            }
            val child = frame.items[frame.index++]
            if (child.id in frame.parents) check(active.add(child.id)) { "A task hierarchy contains a cycle." }
            emit(child, frame.depth)
            if (child.id in frame.parents) {
                stack.addLast(Frame(child.id, frame.depth + 1))
            }
        }
    }
}
