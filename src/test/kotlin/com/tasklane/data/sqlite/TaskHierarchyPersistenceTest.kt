package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.sqlite.StoreFixture.withStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.model.TaskId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskHierarchyPersistenceTest {
    @Test
    fun `parent relationship survives storage and can be removed`() = withStore { store, _ ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))

        assertEquals(parent.id, store.task(child.id)?.parentId)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(child.copy(parentId = null)))))
        assertNull(store.task(TaskId("child"))?.parentId)
    }
    @Test
    fun `parent relationship survives both XML formats`() {
        val child = task("child").copy(parentId = TaskId("parent"))
        val encoded = com.tasklane.data.store.TasksCodec.encode(child.repo, listOf(child))
        val decoded = com.tasklane.data.store.TasksCodec.decode(encoded, child.repo).tasks.single()
        assertEquals(child.parentId, decoded.parentId)

        val file = java.nio.file.Files.createTempFile("tasklane-hierarchy-", ".xml")
        try {
            TasksXmlWriter(java.nio.file.Files.newOutputStream(file), child.repo).use { writer ->
                writer.write(child)
                writer.finish()
            }
            val read = mutableListOf<com.tasklane.domain.model.Task>()
            TasksXmlReader.read(file, child.repo) { read.addAll(it) }
            assertEquals(child.parentId, read.single().parentId)
        } finally {
            java.nio.file.Files.deleteIfExists(file)
        }
    }
    @Test
    fun `existing database is migrated without losing tasks`() {
        val dir = java.nio.file.Files.createTempDirectory("tasklane-hierarchy-migration-")
        try {
            TaskDb.open(dir)!!.use { db ->
                TaskStore(db).apply(CONFIG, listOf(Mutation.Upsert(listOf(task("legacy")))))
                db.writer.execute("DROP TRIGGER child_progress_insert")
                db.writer.execute("DROP TRIGGER child_progress_update")
                db.writer.execute("DROP TRIGGER child_progress_delete")
                db.writer.execute("DROP TABLE child_progress")
                db.writer.execute("DROP TRIGGER hierarchy_counter_insert")
                db.writer.execute("DROP TRIGGER hierarchy_counter_update")
                db.writer.execute("DROP TRIGGER hierarchy_counter_delete")
                db.writer.execute("DROP INDEX task_by_parent_id")
                db.writer.execute("DROP INDEX task_by_parent_order")
                db.writer.execute("DROP TABLE hierarchy_counter")
                db.writer.execute("ALTER TABLE task DROP COLUMN parent_id")
                db.writer.execute("PRAGMA user_version = 1")
            }
            TaskDb.open(dir)!!.use { db ->
                assertEquals(null, TaskStore(db).task(TaskId("legacy"))?.parentId)
                assertEquals(1, db.writer.count("SELECT count(*) FROM task WHERE id = 'legacy'"))
                assertEquals(TaskSchema.VERSION, db.writer.count("PRAGMA user_version"))
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `raw recovery preserves parent ids`() = withStore { store, db ->
        val parent = task("parent")
        val child = task("child").copy(parentId = parent.id)
        store.apply(CONFIG, listOf(Mutation.Upsert(listOf(parent, child))))
        val recovered = RawSalvage.read(db.file).tasks.single { it[1] == child.id.value }
        assertEquals(parent.id.value, recovered[24])
    }
}
