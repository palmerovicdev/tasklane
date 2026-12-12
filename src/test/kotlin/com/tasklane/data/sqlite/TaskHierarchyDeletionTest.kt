package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Change
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.command.TaskReducer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskHierarchyDeletionTest {
    private val reducer = TaskReducer()

    private fun TaskStore.recorded(command: TaskCommand): Change = write {
        val subject = TaskReducer.Subject(CONFIG, tasks(reducer.targetsOf(command)))
        val plan = reducer.plan(subject, command)
        val deleted = plan.mutations.filterIsInstance<Mutation.Delete>().flatMap { it.ids }.toSet()
        val children = childrenOf(deleted, 10001)
        val change = Change.of(subject.tasks, plan.mutations).withDetachedChildren(children, deleted)
        apply(CONFIG, plan.mutations)
        change
    }

    @Test
    fun `deleting undoing and redoing restores the child relationship`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))

        val deleted = store.recorded(TaskCommand.Delete(REPO, listOf(parent.id)))
        assertNull(store.task(parent.id))
        assertNull(store.task(child.id)?.parentId)

        val redo = store.recorded(TaskCommand.Revert(deleted))
        assertEquals(parent.id, store.task(child.id)?.parentId)
        store.recorded(TaskCommand.Revert(redo))
        assertNull(store.task(parent.id))
        assertNull(store.task(child.id)?.parentId)
    }
}
