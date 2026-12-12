package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.TaskId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException

/** La regla de meter tareas de fuera sin pisar lo de aquí: una rama por caso. */
class ImportMergeTest {

    private val t0 = Instant.parse("2026-09-01T00:00:00Z")
    private val t1 = Instant.parse("2026-09-10T00:00:00Z")

    @Test
    fun `anade lo nuevo, actualiza lo mas reciente y deja lo demas`() = StoreFixture.withStore { store, _ ->
        store.importBatch(
            listOf(
                task("igual", "aqui", updatedAt = t0),
                task("aqui-mas-nueva", "aqui nueva", updatedAt = t1),
                task("fuera-mas-nueva", "aqui vieja", updatedAt = t0),
                task("en-otro-repo", "de otro", repo = RepoKey("otro"), updatedAt = t0),
            ),
            CONFIG,
        )
        val incoming = listOf(
            task("nueva", "nueva", updatedAt = t0),
            task("igual", "aqui", updatedAt = t0),
            task("aqui-mas-nueva", "de fuera vieja", updatedAt = t0),
            task("fuera-mas-nueva", "de fuera nueva", updatedAt = t1),
            task("en-otro-repo", "intento", updatedAt = t1),
        )

        val plan = ImportMerge.plan(store, REPO, CONFIG, incoming)
        assertEquals(ImportMerge.Counts(added = 1, updated = 1, same = 1, kept = 1, elsewhere = 1), plan.counts)
        assertEquals(setOf("nueva", "fuera-mas-nueva"), plan.write.map { it.id.value }.toSet())

        ImportMerge.apply(store, CONFIG, plan)
        assertEquals("nueva", store.task(TaskId("nueva"))!!.body)
        assertEquals("de fuera nueva", store.task(TaskId("fuera-mas-nueva"))!!.body)
        assertEquals("aqui nueva", store.task(TaskId("aqui-mas-nueva"))!!.body)
        assertEquals("de otro", store.task(TaskId("en-otro-repo"))!!.body)
    }

    @Test
    fun `repetir la importacion no cambia nada`() = StoreFixture.withStore { store, _ ->
        val incoming = (1..5).map { task("t-$it", "cuerpo $it", updatedAt = t0) }
        ImportMerge.apply(store, CONFIG, ImportMerge.plan(store, REPO, CONFIG, incoming))
        val again = ImportMerge.plan(store, REPO, CONFIG, incoming)
        assertEquals(ImportMerge.Counts(same = 5), again.counts)
        assertEquals(0, again.write.size)
        assertEquals(5, store.countOf(REPO))
    }

    @Test
    fun `un estado que aqui no existe cae en el de por defecto`() = StoreFixture.withStore { store, _ ->
        val plan = ImportMerge.plan(store, REPO, CONFIG, listOf(task("x", state = StateId("s-inventado"))))
        assertEquals(CONFIG.defaultState.id, plan.write.single().stateId)
    }

    private fun <T> withImportFile(tasks: List<com.tasklane.domain.model.Task>, block: (Path) -> T): T {
        val file = Files.createTempFile("tasklane-hierarchy-import-", ".xml")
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
    fun `archive import keeps parent relationship when parent comes in a later chunk`() = StoreFixture.withStore { store, _ ->
        val parent = task("parent", updatedAt = t1)
        val child = task("child", updatedAt = t1).copy(parentId = parent.id)
        val filler = (1..2000).map { task("filler-$it", updatedAt = t1) }
        withImportFile(listOf(child) + filler + parent) { file ->
            val counts = ImportMerge.importFile(store, REPO, CONFIG, file)
            assertEquals(2002, counts.added)
        }
        assertEquals(parent.id, store.task(child.id)?.parentId)
    }

    @Test
    fun `archive import preserves a child with an absent parent as a root`() = StoreFixture.withStore { store, _ ->
        val child = task("child", updatedAt = t1).copy(parentId = TaskId("missing"))
        withImportFile(listOf(child)) { file ->
            assertEquals(1, ImportMerge.importFile(store, REPO, CONFIG, file).detached)
        }
        assertNull(store.task(child.id)?.parentId)
        assertEquals(child.body, store.task(child.id)?.body)
    }

    @Test
    fun `archive import detaches a child whose parent belongs to another repository`() = StoreFixture.withStore { store, _ ->
        val parent = task("parent", repo = RepoKey("other"), updatedAt = t0)
        store.importBatch(listOf(parent), CONFIG)
        val child = task("child", updatedAt = t1).copy(parentId = parent.id)
        withImportFile(listOf(child)) { file -> ImportMerge.importFile(store, REPO, CONFIG, file) }
        assertNull(store.task(child.id)?.parentId)
        assertEquals(parent, store.task(parent.id))
    }

    @Test
    fun `archive import never repairs an unchanged local task`() = StoreFixture.withStore { store, _ ->
        val unchanged = task("unchanged", updatedAt = t0).copy(parentId = TaskId("missing"))
        store.importBatch(listOf(unchanged), CONFIG)
        withImportFile(listOf(unchanged)) { file ->
            assertEquals(ImportMerge.Counts(same = 1), ImportMerge.importFile(store, REPO, CONFIG, file))
        }
        assertEquals(unchanged.parentId, store.task(unchanged.id)?.parentId)
    }

    @Test
    fun `archive import detaches a child from a note`() = StoreFixture.withStore { store, _ ->
        val note = task("note", state = com.tasklane.domain.model.TasklaneConfig.NOTE, updatedAt = t0)
        store.importBatch(listOf(note), CONFIG)
        val child = task("child", updatedAt = t1).copy(parentId = note.id)
        withImportFile(listOf(child)) { file -> ImportMerge.importFile(store, REPO, CONFIG, file) }
        assertNull(store.task(child.id)?.parentId)
        assertEquals(note, store.task(note.id))
    }

    @Test
    fun `archive import rolls back every written task when it contains a cycle`() = StoreFixture.withStore { store, _ ->
        val a = task("a", updatedAt = t1).copy(parentId = TaskId("b"))
        val b = task("b", updatedAt = t1).copy(parentId = a.id)
        withImportFile(listOf(a, b)) { file ->
            assertThrows(IllegalArgumentException::class.java) { ImportMerge.importFile(store, REPO, CONFIG, file) }
        }
        assertNull(store.task(a.id))
        assertNull(store.task(b.id))
    }

    @Test
    fun `archive import rolls back when a completed parent would keep an open child`() = StoreFixture.withStore { store, _ ->
        val parent = task("parent", updatedAt = t0)
        val child = task("child", updatedAt = t0).copy(parentId = parent.id)
        store.apply(CONFIG, listOf(com.tasklane.domain.command.Mutation.Upsert(listOf(parent, child))))
        val closed = parent.copy(stateId = com.tasklane.domain.model.TasklaneConfig.DONE, updatedAt = t1, completedAt = t1)
        val added = task("new", updatedAt = t1)
        withImportFile(listOf(added, closed)) { file ->
            assertThrows(IllegalArgumentException::class.java) { ImportMerge.importFile(store, REPO, CONFIG, file) }
        }
        assertEquals(parent, store.task(parent.id))
        assertEquals(parent.id, store.task(child.id)?.parentId)
        assertNull(store.task(added.id))
    }

    @Test
    fun `a malformed archive rolls back earlier completed chunks`() = StoreFixture.withStore { store, _ ->
        val incoming = (1..2001).map { task("new-$it", updatedAt = t1) }
        withImportFile(incoming) { file ->
            val bytes = Files.readAllBytes(file)
            Files.write(file, bytes.copyOf(bytes.size - 20))
            assertThrows(Exception::class.java) { ImportMerge.importFile(store, REPO, CONFIG, file) }
        }
        assertTrue(store.tasks(incoming.map { it.id }).isEmpty())
    }

    @Test
    fun `archive import preserves opaque IDs including newlines`() = StoreFixture.withStore { store, _ ->
        val parent = task("parent\nα", updatedAt = t1)
        val child = task("child", updatedAt = t1).copy(parentId = parent.id)
        withImportFile(listOf(child, parent)) { file -> ImportMerge.importFile(store, REPO, CONFIG, file) }
        assertEquals(parent.id, store.task(child.id)?.parentId)
    }

    @Test
    fun `cancelled archive import rolls back previous chunks`() = StoreFixture.withStore { store, _ ->
        val incoming = (1..2001).map { task("new-$it", updatedAt = t1) }
        var cancel = false
        withImportFile(incoming) { file ->
            assertThrows(CancellationException::class.java) {
                ImportMerge.importFile(store, REPO, CONFIG, file, cancelled = { cancel }, onChunk = { cancel = true })
            }
        }
        assertTrue(store.tasks(incoming.map { it.id }).isEmpty())
    }
}
