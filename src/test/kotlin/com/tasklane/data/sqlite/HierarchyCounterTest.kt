package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class HierarchyCounterTest {
    private fun Sql.counts(): List<List<Int>> = rows(
        "SELECT n, n_open, n_marked FROM hierarchy_counter WHERE repo = ? AND state = ? AND n > 0",
        REPO.value, TasklaneConfig.TODO.value,
    ) { listOf(it.getInt(0), it.getInt(1), it.getInt(2)) }

    @Test
    fun `child progress follows terminal state even when a reopened task keeps its completion date`() = withStore { store, db ->
        val now = Instant.parse("2026-01-02T00:00:00Z")
        val parent = task("parent")
        val open = task("open").copy(parentId = parent.id)
        val done = task("done", state = TasklaneConfig.DONE, completedAt = now).copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, open, done))))
        fun progress(): List<Int>? = db.writer.first(
            "SELECT n, n_done FROM child_progress WHERE parent_id = ? AND n > 0", parent.id.value,
        ) { listOf(it.getInt(0), it.getInt(1)) }
        assertEquals(listOf(2, 1), progress())
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(done.copy(stateId = TasklaneConfig.TODO)))))
        assertEquals(listOf(2, 0), progress())
        store.apply(CONFIG, listOf(Mutation.Delete(listOf(parent.id))))
        assertEquals(null, progress())
        assertEquals(0, db.writer.count("SELECT count(*) FROM child_progress WHERE parent_id = ?", parent.id.value))
    }

    @Test
    fun `child counts follow updates detachments and deletion`() = withStore { store, db ->
        val parent = task("parent")
        val child = task("child", bookmarked = true).copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))
        assertEquals(listOf(listOf(1, 1, 1)), db.writer.counts())

        val updated = child.copy(bookmarked = false)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(updated))))
        assertEquals(listOf(listOf(1, 1, 0)), db.writer.counts())

        store.apply(CONFIG, listOf(Mutation.Delete(listOf(parent.id))))
        assertEquals(emptyList<List<Int>>(), db.writer.counts())
    }

    @Test
    fun `opening an older database backfills child counts`() {
        val dir = java.nio.file.Files.createTempDirectory("tasklane-counter-migration-")
        try {
            TaskDb.open(dir)!!.use { db ->
                val parent = task("parent")
                val child = task("child").copy(parentId = parent.id)
                TaskStore(db).apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))
                db.writer.execute("DROP TRIGGER hierarchy_counter_insert")
                db.writer.execute("DROP TRIGGER hierarchy_counter_update")
                db.writer.execute("DROP TRIGGER hierarchy_counter_delete")
                db.writer.execute("DROP TABLE hierarchy_counter")
            }
            TaskDb.open(dir)!!.use { db ->
                assertEquals(listOf(listOf(1, 1, 0)), db.writer.counts())
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
    @Test
    fun `audit detects and rebuilds hierarchy counts`() = withStore { store, db ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))
        assertEquals(emptyList<String>(), StoreAudit.check(db.writer))

        db.writer.execute("UPDATE hierarchy_counter SET n = n + 1")
        org.junit.Assert.assertTrue(StoreAudit.check(db.writer).any { "hierarchy counter" in it })
        StoreAudit.rebuild(db.writer)
        assertEquals(emptyList<String>(), StoreAudit.check(db.writer))
        assertEquals(listOf(listOf(1, 1, 0)), db.writer.counts())
    }
}
