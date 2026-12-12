package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class HierarchyImportRepairTest {
    @Test
    fun `repair missing parents closed parents and cycles without deleting tasks`() = withStore { store, _ ->
        val missing = task("missing-child").copy(parentId = TaskId("missing"))
        val first = task("cycle-a").copy(parentId = TaskId("cycle-b"))
        val second = task("cycle-b").copy(parentId = first.id)
        val closed = task("closed", state = TasklaneConfig.DONE, completedAt = Instant.parse("2026-01-02T00:00:00Z"))
        val open = task("open").copy(parentId = closed.id)
        val validParent = task("valid-parent")
        val validChild = task("valid-child").copy(parentId = validParent.id)
        val tasks = listOf(missing, first, second, closed, open, validParent, validChild)
        val ids = tasks.map { it.id }
        store.write { store.applyImportUnchecked(CONFIG, tasks) }

        val repaired = store.write {
            store.repairImportedHierarchy(ids).also { store.validateHierarchy(ids) }
        }

        assertEquals(3, repaired)
        assertEquals(tasks.size, store.tasks(ids).size)
        assertEquals(null, store.task(missing.id)?.parentId)
        assertEquals(null, store.task(first.id)?.parentId)
        assertEquals(first.id, store.task(second.id)?.parentId)
        assertEquals(null, store.task(open.id)?.parentId)
        assertEquals(validParent.id, store.task(validChild.id)?.parentId)
    }
}
