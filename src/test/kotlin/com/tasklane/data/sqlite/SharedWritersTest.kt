package com.tasklane.data.sqlite

import com.tasklane.data.sqlite.StoreFixture.CONFIG
import com.tasklane.data.sqlite.StoreFixture.REPO
import com.tasklane.data.sqlite.StoreFixture.task
import com.tasklane.data.attachment.Chore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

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

    // ------------------------------------------------------ enterarse de lo de fuera

    @Test
    fun `se nota lo que escribe el otro, una vez, y no lo propio`() = withBoth { ide, other ->
        assertFalse("recién abierta no ha cambiado nada", ide.changedOutside())
        TaskStore(ide).put(task("a"))
        RepoSnapshot.open(ide, REPO, CONFIG) { it.total }
        assertFalse("lo propio ya repinta por su camino", ide.changedOutside())

        TaskStore(other).put(task("b"))
        assertTrue(ide.changedOutside())
        assertFalse(ide.changedOutside())

        // Lo propio después de lo ajeno no lo tapa.
        TaskStore(other).put(task("c"))
        TaskStore(ide).put(task("d"))
        assertTrue(ide.changedOutside())
    }

    /** Mirar no puede quedarse detrás de una escritura larga: se salta el turno y se mira después. */
    @Test
    fun `con la conexion ocupada se salta el turno sin perder el cambio`() = withBoth { ide, other ->
        TaskStore(other).put(task("a"))
        val inside = CountDownLatch(1)
        val done = CountDownLatch(1)
        val writing = thread {
            ide.writer.transaction {
                inside.countDown()
                done.await()
            }
        }
        inside.await()
        try {
            assertFalse(ide.changedOutside())
        } finally {
            // También si falla: el hilo se quedaría esperando y las pruebas no terminarían nunca.
            done.countDown()
            writing.join()
        }
        assertTrue(ide.changedOutside())
    }

    // ------------------------------------------------------------ las marcas de `chore`

    /** Sin esta marca el otro programa sólo lee. Ver `TaskStore.acceptWriters`. */
    @Test
    fun `al abrir queda dicho que se admite otro escritor`() = withDir { dir ->
        val before = System.currentTimeMillis()
        TaskDb.open(dir)!!.use { db ->
            val mark = TaskStore(db).chore("shared-writers")
            assertEquals(1L, mark?.n)
            assertTrue(mark!!.at in before..System.currentTimeMillis())
        }
        val opened = TaskDb.openChecked(dir) as TaskDb.Opening.Ready
        opened.db.use { assertEquals(1L, TaskStore(it).chore("shared-writers")?.n) }
    }

    /** Lo que quedó a medias al caerse el IDE no puede dejar un repositorio cerrado para siempre. */
    @Test
    fun `al abrir se olvidan los repositorios que se estaban quitando`() = withDir { dir ->
        TaskDb.open(dir)!!.use { db ->
            TaskStore(db).saveChore("removing:root", 5, 0)
            TaskStore(db).saveChore("blob.quota:root", 5, 7)
        }
        TaskDb.open(dir)!!.use { db ->
            assertEquals(null, TaskStore(db).chore("removing:root"))
            assertEquals("y sólo ésas", 7L, TaskStore(db).chore("blob.quota:root")?.n)
        }
    }

    /** Reescribirla en cada apertura sería una base cambiada, y una copia diaria, sin motivo. */
    @Test
    fun `la marca no se reescribe si ya esta`() = withDir { dir ->
        TaskDb.open(dir)!!.use { TaskStore(it).saveChore("shared-writers", 5, 1) }
        TaskDb.open(dir)!!.use { assertEquals(5L, TaskStore(it).chore("shared-writers")?.at) }
    }

    @Test
    fun `quitar un repositorio se anuncia y se retira`() = withBoth { ide, other ->
        val mine = TaskStore(ide)
        mine.put(task("a"), task("b", repo = RepoKey("web-1234abcd")))
        val marks = RemovalMarks(mine)
        marks.announce(REPO, 42)
        assertEquals(Chore(42, 0), TaskStore(other).chore("removing:root"))
        while (mine.forgetBatch(REPO, limit = 1) > 0) assertEquals(0L, TaskStore(other).chore("removing:root")?.n)
        marks.retire(43)
        assertEquals("mientras se quita no se retira", 0L, TaskStore(other).chore("removing:root")?.n)
        marks.end(REPO)
        marks.retire(44)
        assertEquals(null, TaskStore(other).chore("removing:root"))
        assertEquals("la otra marca sigue", 1L, TaskStore(other).chore("shared-writers")?.n)
        assertSound(ide)
    }

    /** Con el otro a mitad de una importación, abrir ni espera ni falla: lo deja para luego. */
    @Test
    fun `lo que no se pudo dejar en orden al abrir se termina despues`() = withDir { dir ->
        TaskDb.open(dir)!!.use { other ->
            val theirs = TaskStore(other)
            theirs.announceRemoval(REPO, 5)
            theirs.announceRemoval(RepoKey("web-1234abcd"), 5)
            theirs.forgetChore("shared-writers")
            lateinit var ide: TaskDb
            other.writer.transaction { ide = (TaskDb.openChecked(dir) as TaskDb.Opening.Ready).db }
            ide.use {
                val marks = RemovalMarks(TaskStore(ide))
                // Uno de ellos se vuelve a quitar, ahora de verdad.
                marks.announce(REPO, 6)
                other.writer.transaction { marks.retire(7) }
                assertEquals(null, theirs.chore("shared-writers"))

                marks.retire(8)
                assertEquals(Chore(8, 1), theirs.chore("shared-writers"))
                assertEquals(null, theirs.chore("removing:web-1234abcd"))
                assertEquals("el que se está quitando sigue anunciado", Chore(6, 0), theirs.chore("removing:root"))
            }
        }
    }

    @Test
    fun `sin esperar a nadie, y despues se vuelve a esperar`() = withBoth { ide, other ->
        val refused = other.writer.transaction { ide.writer.transactionIfFree { "sí" } }
        assertEquals(null, refused)
        assertEquals("sí", ide.writer.transactionIfFree { "sí" })
        assertEquals(Sql.BUSY_TIMEOUT_MS, ide.writer.count("PRAGMA busy_timeout"))
    }

    /** La recuperación copia `chore` del fichero dañado; las marcas no pueden estorbarle. */
    @Test
    fun `una base recuperada vuelve a admitir otro escritor y no hereda lo que se quitaba`() = withDir { dir ->
        TaskDb.open(dir)!!.use { db ->
            TaskStore(db).put(task("a"))
            TaskStore(db).announceRemoval(REPO, 5)
        }
        StoreRecovery.markDamaged(dir, "prueba")
        val outcome = StoreRecovery.recover(dir, null) {}
        assertEquals(1, outcome?.salvaged)
        (TaskDb.openChecked(dir) as TaskDb.Opening.Ready).db.use { db ->
            assertEquals(1L, TaskStore(db).chore("shared-writers")?.n)
            assertEquals(null, TaskStore(db).chore("removing:root"))
            assertSound(db)
        }
    }

    /** Una base del futuro no se toca, tampoco para dejar la marca. */
    @Test
    fun `una base de una version futura no recibe la marca`() = withDir { dir ->
        TaskDb.open(dir)!!.use {
            it.writer.execute("DELETE FROM chore")
            it.writer.execute("PRAGMA user_version = ${TaskSchema.VERSION + 1}")
        }
        TaskDb.open(dir)!!.use { db ->
            assertTrue(db.readOnly)
            assertEquals(0, db.reader.count("SELECT count(*) FROM chore"))
        }
        assertFalse(StoreRecovery.pending(dir))
    }
}
