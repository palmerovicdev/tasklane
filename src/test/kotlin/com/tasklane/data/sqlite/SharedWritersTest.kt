package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * **Dos programas con la misma base abierta**: el IDE y la versión de terminal. Cada uno se
 * hace aquí con su propia [TaskDb] sobre el mismo fichero, que para SQLite es lo mismo que
 * dos procesos: conexiones que no comparten nada más que el fichero y su diario.
 */
class SharedWritersTest {

    /** El IDE y el otro programa, los dos con la base ya abierta. */
    private fun withBoth(block: (ide: TaskDb, other: TaskDb) -> Unit) = withDir { dir ->
        TaskDb.open(dir)!!.use { ide -> TaskDb.open(dir)!!.use { other -> block(ide, other) } }
    }

    private fun withDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("tasklane-shared")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun TaskStore.put(vararg tasks: Task) = apply(CONFIG, listOf(Mutation.Upsert(tasks.toList())))

    private fun seqs(db: TaskDb): List<Long> = db.reader.rows("SELECT seq FROM task ORDER BY seq") { it.getLong(0) }

    private fun assertSound(db: TaskDb) = assertEquals(emptyList<String>(), StoreAudit.check(db.writer))

    // -------------------------------------------------- la base se reserva al empezar

    /**
     * Un comando lee, planifica y escribe. Si la base no queda reservada desde el principio,
     * lo que el otro confirme en medio hace fallar la escritura con `SQLITE_BUSY_SNAPSHOT`,
     * que ninguna espera arregla: la foto con la que se leyó ya es vieja.
     */
    @Test
    fun `nadie escribe entre lo que un comando lee y lo que escribe`() = withBoth { ide, other ->
        other.writer.execute("PRAGMA busy_timeout = 0")
        val mine = TaskStore(ide)
        mine.write {
            assertEquals(0, mine.countOf(REPO))
            val refused = runCatching { TaskStore(other).put(task("suya")) }.exceptionOrNull()
            assertTrue("tenía que esperar su turno: $refused", refused != null && Sql.isBusy(refused))
            mine.put(task("mia"))
        }
        TaskStore(other).put(task("suya"))
        assertEquals(2, mine.countOf(REPO))
        assertSound(ide)
    }

    /** Las fotos —exportar, borrar un grupo— no piden turno para escribir: no escriben. */
    @Test
    fun `una lectura larga no reserva la base ni espera al que escribe`() = withBoth { ide, other ->
        TaskStore(ide).put(task("a"))
        RepoSnapshot.open(ide, REPO, CONFIG) { snapshot ->
            other.writer.execute("PRAGMA busy_timeout = 0")
            TaskStore(other).put(task("b"))
            assertEquals("la foto es la de cuando empezó", 1, snapshot.total)
        }
        other.writer.transaction {
            other.writer.count("SELECT count(*) FROM task")
            assertEquals(2, RepoSnapshot.open(ide, REPO, CONFIG) { it.total })
        }
    }

    /** Abrir el proyecto no puede depender de que el otro termine una importación larga. */
    @Test
    fun `una base al dia se abre aunque el otro este escribiendo`() = withDir { dir ->
        TaskDb.open(dir)!!.use { other ->
            other.writer.transaction {
                TaskStore(other).put(task("a"))
                TaskDb.open(dir).use { ide -> assertEquals(0, ide!!.reader.count("SELECT count(*) FROM task")) }
            }
        }
    }

    // --------------------------------------------------------------------------- seq

    /**
     * El número de fila de una tarea nueva se calcula al guardarla. Calculado al abrir, dos
     * programas reparten los mismos y el segundo en guardar falla.
     */
    @Test
    fun `las tareas nuevas de los dos no chocan`() = withBoth { ide, other ->
        val mine = TaskStore(ide)
        val theirs = TaskStore(other)
        mine.put(task("a"))
        theirs.put(task("b"), task("c"))
        mine.put(task("d"))
        theirs.importBatch((0 until 5).map { task("bulk-$it") }, CONFIG)
        mine.importBatch(listOf(task("e"), task("f")), CONFIG)
        theirs.write { theirs.applyImportUnchecked(CONFIG, listOf(task("g"))) }
        mine.put(task("h"))

        assertEquals((1L..13L).toList(), seqs(ide))
        assertSound(ide)
    }

    /** Dentro de una transacción no se repite ni aunque se borre la última, y pasa del `Int`. */
    @Test
    fun `el numero de fila no se repite en una transaccion ni se corta en un entero`() = withBoth { ide, _ ->
        val store = TaskStore(ide)
        store.put(task("a"))
        val far = Int.MAX_VALUE.toLong() + 10
        store.write {
            store.put(task("b"))
            val b = ide.writer.first("SELECT seq FROM task WHERE id = 'b'") { it.getLong(0) }!!
            store.apply(CONFIG, listOf(Mutation.Delete(listOf(com.tasklane.domain.model.TaskId("b")))))
            store.put(task("c"))
            assertEquals(b + 1, ide.writer.first("SELECT seq FROM task WHERE id = 'c'") { it.getLong(0) })
        }
        ide.writer.update("INSERT INTO task_fts (task_fts, rowid, title, body, tags_text, files_text) SELECT 'delete', seq, title, body, tags_text, files_text FROM task WHERE id = 'c'")
        ide.writer.update("UPDATE task SET seq = ? WHERE id = 'c'", far)
        ide.writer.update("INSERT INTO task_fts (rowid, title, body, tags_text, files_text) SELECT seq, title, body, tags_text, files_text FROM task WHERE id = 'c'")
        store.put(task("d"))
        assertEquals(far + 1, seqs(ide).last())
        assertSound(ide)
    }
}
