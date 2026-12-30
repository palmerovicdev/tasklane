package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.domain.command.Change
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.command.RowChange
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.command.TaskReducer
import com.tasklane.domain.model.Task
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Optional

class TaskHierarchyCommandTest {
    private val reducer = TaskReducer()

    private fun upsert(subject: TaskReducer.Subject, command: TaskCommand): Task =
        (reducer.plan(subject, command).mutations.single() as Mutation.Upsert).tasks.single()

    @Test
    fun `create accepts a parent and edit can remove it`() {
        val parent = task("parent")
        val child = upsert(TaskReducer.Subject(CONFIG), TaskCommand.Create(REPO, "child", parentId = parent.id))
        assertEquals(parent.id, child.parentId)
        val detached = upsert(
            TaskReducer.Subject(CONFIG, listOf(child)),
            TaskCommand.UpdateTask(REPO, child.id, parentId = Optional.empty()),
        )
        assertEquals(null, detached.parentId)
    }

    @Test
    fun `undo restores the parent only when it has not changed again`() {
        val parent = task("parent")
        val before = task("child").copy(parentId = parent.id)
        val after = before.copy(parentId = null)
        val command = TaskCommand.Revert(Change(rows = listOf(RowChange(before, after))))
        val reverted = upsert(TaskReducer.Subject(CONFIG, listOf(after, parent)), command)
        assertEquals(parent.id, reverted.parentId)
    }
}
