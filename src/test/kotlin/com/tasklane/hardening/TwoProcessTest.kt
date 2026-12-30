package com.tasklane.hardening

import com.tasklane.data.sqlite.StoreAudit
import com.tasklane.data.sqlite.TaskDb
import com.tasklane.data.sqlite.TaskStore
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.command.TaskReducer
import com.tasklane.domain.model.TaskId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * **Dos procesos escribiendo en la misma base a la vez**: el IDE y la versión de terminal. Lo que
 * `SharedWritersTest` comprueba paso a paso con dos conexiones, aquí con dos JVM de verdad y sin
 * orden acordado.
 */
class TwoProcessTest {

    @Test
    fun `ninguno pierde lo que escribe el otro`() {
        val dir = Files.createTempDirectory("tasklane-two")
        try {
            TaskDb.open(dir)!!.use { db ->
                val store = TaskStore(db)
                Sharing.run(store, TaskCommand.Create(Commands.REPO, "0", id = Sharing.COUNTER))
                db.changedOutside()

                ChildJvm.start(CrashWorker.MAIN, "share", dir.toString(), "hijo", "$ROUNDS").use { child ->
                    child.await { it == "READY" }
                    Sharing.work(store, "padre", ROUNDS)
                    child.await { it == "DONE" }
                }

                assertTrue("lo del otro proceso se nota", db.changedOutside())
                val bodies = db.reader.rows("SELECT id, body FROM task") { it.getString(0).orEmpty() to it.getString(1).orEmpty() }.toMap()
                val expected = listOf("padre", "hijo").flatMap { Sharing.left(it, ROUNDS) }.toMap()
                assertEquals(expected, bodies - Sharing.COUNTER.value)
                assertEquals("cada uno suma sobre lo que dejó el otro", "${2 * ROUNDS}", bodies[Sharing.COUNTER.value])
                assertEquals(emptyList<String>(), StoreAudit.check(db.writer))
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val ROUNDS = 300
    }
}

/** Lo que hacen los dos, cada uno con sus tareas y los dos con una. Con el camino de producción. */
internal object Sharing {

    val COUNTER = TaskId("contador")

    private val reducer = TaskReducer()

    fun run(store: TaskStore, command: TaskCommand) = store.write {
        val subject = TaskReducer.Subject(Commands.CONFIG, store.tasks(reducer.targetsOf(command))) { store.nextOrder(Commands.REPO) }
        store.apply(Commands.CONFIG, reducer.plan(subject, command).mutations)
    }

    fun work(store: TaskStore, name: String, rounds: Int) {
        for (i in 0 until rounds) {
            run(store, TaskCommand.Create(Commands.REPO, "nueva", id = TaskId("$name-$i")))
            run(store, TaskCommand.UpdateBody(Commands.REPO, TaskId("$name-$i"), body(name, i)))
            if (i % 3 == 0) run(store, TaskCommand.Delete(Commands.REPO, listOf(TaskId("$name-$i"))))
            // Leer, sumar y escribir: si algo se colara en medio, se perdería una suma.
            store.write {
                val now = store.task(COUNTER)!!.body.toInt()
                run(store, TaskCommand.UpdateBody(Commands.REPO, COUNTER, "${now + 1}"))
            }
        }
    }

    /** Lo que tiene que quedar de [name]. */
    fun left(name: String, rounds: Int): List<Pair<String, String>> =
        (0 until rounds).filter { it % 3 != 0 }.map { "$name-$it" to body(name, it) }

    private fun body(name: String, i: Int) = "$name escribe la $i"
}
