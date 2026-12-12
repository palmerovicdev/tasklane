package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class TaskImportTest {
    private fun <T> withXml(tasks: List<Task>, block: (Path) -> T): T {
        val file = Files.createTempFile("tasklane-migration-hierarchy-", ".xml")
        try {
            TasksXmlWriter(Files.newOutputStream(file), REPO).use { writer ->
                writer.write(tasks)
                writer.finish()
            }
            return block(file)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `a checkpoint callback failure is not mistaken for a corrupt XML`() = withStore { store, _ ->
        val tasks = (1..2000).map { task("task-$it") }
        withXml(tasks) { file ->
            val failure = assertThrows(IllegalStateException::class.java) {
                TaskImport.run(store, file, REPO, CONFIG, onChunk = { throw IllegalStateException("callback failed") })
            }
            assertEquals("callback failed", failure.message)
            assertTrue(Files.exists(file))
            assertEquals(2000, store.importedCount(REPO))
            assertFalse(store.isImported(REPO))
        }
    }

    @Test
    fun `migration keeps all tasks and reports invalid relationships repaired`() = withStore { store, _ ->
        val other = task("other", repo = RepoKey("other"))
        store.importBatch(listOf(other), CONFIG)
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        val missing = task("missing").copy(parentId = TaskId("absent"))
        val crossRepo = task("cross-repo").copy(parentId = other.id)
        val note = task("note", state = TasklaneConfig.NOTE)
        val noteChild = task("note-child").copy(parentId = note.id)
        val done = task("done", state = TasklaneConfig.DONE, completedAt = Instant.parse("2026-01-01T00:00:00Z"))
        val openChild = task("open-child").copy(parentId = done.id)
        val cycleA = task("cycle-a").copy(parentId = TaskId("cycle-b"))
        val cycleB = task("cycle-b").copy(parentId = cycleA.id)
        val imported = listOf(child, missing, crossRepo, noteChild, openChild, cycleA, cycleB, parent, note, done)

        withXml(imported) { file ->
            val outcome = TaskImport.run(store, file, REPO, CONFIG)
            assertTrue(outcome.result is TasksXmlReader.Result.Done)
            assertEquals(imported.size, outcome.written)
            assertEquals(5, outcome.repaired)
        }
        assertEquals(parent.id, store.task(child.id)?.parentId)
        assertNull(store.task(missing.id)?.parentId)
        assertNull(store.task(crossRepo.id)?.parentId)
        assertNull(store.task(noteChild.id)?.parentId)
        assertNull(store.task(openChild.id)?.parentId)
        assertTrue((store.task(cycleA.id)?.parentId == null) xor (store.task(cycleB.id)?.parentId == null))
        assertEquals(imported.size + 1, store.tasks(imported.map { it.id } + other.id).size)
        assertEquals(TasklaneConfig.DONE, store.task(done.id)?.stateId)
        assertEquals(TasklaneConfig.TODO, store.task(openChild.id)?.stateId)
    }

    @Test
    fun `migration keeps a child whose parent appears in a later chunk`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        val tasks = listOf(child) + (1..2000).map { task("filler-$it") } + parent
        withXml(tasks) { file ->
            val outcome = TaskImport.run(store, file, REPO, CONFIG)
            assertTrue(outcome.result is TasksXmlReader.Result.Done)
            assertEquals(0, outcome.repaired)
        }
        assertEquals(parent.id, store.task(child.id)?.parentId)
    }

    @Test
    fun `cancelled repair rolls back its first chunk and can resume from checkpoints`() = withStore { store, _ ->
        val first = task("first").copy(parentId = TaskId("missing-first"))
        val last = task("last").copy(parentId = TaskId("missing-last"))
        val tasks = listOf(first) + (1..1999).map { task("filler-$it") } + last
        var repairing = false
        var repairChecks = 0
        withXml(tasks) { file ->
            val interrupted = TaskImport.run(
                store, file, REPO, CONFIG,
                cancelled = { repairing && ++repairChecks >= 4 },
                onChunk = { written -> if (written == tasks.size) repairing = true },
            )
            assertTrue(interrupted.result is TasksXmlReader.Result.Cancelled)
            assertEquals(tasks.size, interrupted.written)
            assertEquals(0, interrupted.repaired)
            assertEquals(tasks.size, store.importedCount(REPO))
            assertEquals(first.parentId, store.task(first.id)?.parentId)
            assertEquals(last.parentId, store.task(last.id)?.parentId)
            assertFalse(store.isImported(REPO))

            val resumed = TaskImport.run(store, file, REPO, CONFIG)
            assertTrue(resumed.result is TasksXmlReader.Result.Done)
            assertEquals(2, resumed.repaired)
            assertNull(store.task(first.id)?.parentId)
            assertNull(store.task(last.id)?.parentId)
        }
    }

    @Test
    fun `a damaged XML repairs the tasks that were already checkpointed`() = withStore { store, _ ->
        val child = task("child").copy(parentId = TaskId("parent-not-recovered"))
        val tasks = listOf(child) + (1..1999).map { task("filler-$it") } + task("parent-not-recovered")
        withXml(tasks) { file ->
            val bytes = Files.readAllBytes(file)
            Files.write(file, bytes.copyOf(bytes.size - 20))
            val outcome = TaskImport.run(store, file, REPO, CONFIG)
            assertTrue(outcome.result is TasksXmlReader.Result.Broken)
            assertEquals(2000, outcome.written)
            assertEquals(1, outcome.repaired)
            assertNull(store.task(child.id)?.parentId)
            assertEquals(2000, store.importedCount(REPO))
        }
    }

    @Test
    fun `migration does not rewrite an unrelated local child to fix an imported parent`() = withStore { store, _ ->
        val local = task("local").copy(parentId = TaskId("imported-parent"))
        store.importBatch(listOf(local), CONFIG)
        val parent = task("imported-parent", state = TasklaneConfig.DONE, completedAt = Instant.parse("2026-01-01T00:00:00Z"))
        withXml(listOf(parent)) { file ->
            assertThrows(IllegalArgumentException::class.java) { TaskImport.run(store, file, REPO, CONFIG) }
        }
        assertEquals(parent.id, store.task(local.id)?.parentId)
        assertEquals(1, store.importedCount(REPO))
        assertFalse(store.isImported(REPO))
    }
}
