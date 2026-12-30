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
}
