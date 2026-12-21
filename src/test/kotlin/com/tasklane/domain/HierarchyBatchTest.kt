package com.tasklane.domain

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.command.TaskReducer
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** Adding an open subtask to a completed parent reopens it in the same batch: one undo step. */
class HierarchyBatchTest {
    @Test
    fun `a batch can reopen a parent and create its subtask`() {
        val parent = task("parent", state = TasklaneConfig.DONE, completedAt = Instant.EPOCH)
        val child = TaskId("child")
        val plan = TaskReducer().plan(
            TaskReducer.Subject(CONFIG, listOf(parent)) { 7L },
            TaskCommand.Batch(
                listOf(
                    TaskCommand.ToggleComplete(REPO, parent.id),
                    TaskCommand.Create(REPO, "Child", id = child, parentId = parent.id),
                ),
            ),
        )
        val written = plan.mutations.filterIsInstance<Mutation.Upsert>().single().tasks.associateBy { it.id }
        assertEquals(TasklaneConfig.TODO, written.getValue(parent.id).stateId)
        assertEquals(parent.id, written.getValue(child).parentId)
        assertEquals(7L, written.getValue(child).order)
    }
}
