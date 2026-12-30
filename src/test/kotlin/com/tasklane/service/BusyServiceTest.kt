package com.tasklane.service

import com.tasklane.data.config.toState
import com.tasklane.data.sqlite.TaskStore
import com.tasklane.domain.command.Mutation
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.service.ServiceFixture.Companion.REPO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El servicio cuando **otro programa tiene reservada la base** más de lo que se le espera, o
 * cambió lo que se iba a tocar: nada se da por hecho, y lo que se quedó a medias se termina.
 */
class BusyServiceTest {

    private val a = TaskId("a")

    private fun eventually(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            assertTrue(what, System.nanoTime() < end)
            Thread.sleep(20)
        }
    }

    // ----------------------------------------------------- guardar contesta si guardó

    @Test
    fun `con la base ocupada guardar dice que no, y despues que si`() = ServiceFixture.use {
        create("a")
        val edit = listOf(TaskCommand.UpdateBody(REPO, a, "escrito"))

        val saved = held { service.applyAll(edit) }

        assertFalse(saved)
        assertEquals("a", service.task(a)?.body)
        assertEquals(1, notes.size)
        assertTrue(service.applyAll(edit))
        assertEquals("escrito", service.task(a)?.body)
    }

    @Test
    fun `una secundaria de una principal que ya no esta no se da por guardada`() = ServiceFixture.use {
        create("a")
        other().use { db -> TaskStore(db).run { write { apply(service.snapshot.value.config, listOf(Mutation.Delete(listOf(a)))) } } }
        val child = TaskCommand.Create(REPO, "escrito", id = TaskId("hija"), parentId = a)

        assertFalse(service.applyAll(listOf(child)))
        assertNull(service.task(TaskId("hija")))
        assertTrue(service.applyAll(listOf(child.copy(parentId = null))))
        assertEquals("escrito", service.task(TaskId("hija"))?.body)
    }

    // ------------------------------------------------------------- quitar un repositorio

    /** Con la marca puesta el otro programa no puede añadir nada: no se puede quedar ahí. */
    @Test
    fun `lo que no se pudo retirar por estar ocupada se retira despues`() = ServiceFixture.use {
        create("a")
        // Abierta antes: abrir una base retira las marcas que encuentre.
        other().use { db ->
            val marks = TaskStore(db)
            assertTrue(service.beginRemoval(REPO))
            assertFalse("ya se está quitando", service.beginRemoval(REPO))
            service.announceRemoval(REPO)
            assertEquals(0L, marks.chore("removing:root")?.n)

            db.writer.transaction {
                service.cancelRemoval(REPO)
                assertFalse(service.isReadOnly(REPO))
                assertEquals(0L, marks.chore("removing:root")?.n)
            }

            eventually("la marca se quedó puesta") { marks.chore("removing:root") == null }
        }
    }

    // --------------------------------------------------------------------- los ajustes

    /**
     * Las filas llevan copiado lo que dicen los estados, y se recolocan al cambiarlos. Con los
     * ajustes nuevos en `tasklane.xml` y las filas viejas en la base, la sesión siguiente
     * parte de los nuevos y no ve nada que recolocar.
     */
    @Test
    fun `unos ajustes que no se pudieron aplicar vuelven a como estaban, y se dice`() = ServiceFixture.use {
        create("a", TasklaneConfig.DOING)
        val before = config.config.value
        val next = before.copy(states = before.states.map { if (it.id == TasklaneConfig.DOING) it.copy(terminal = true) else it }).normalized()

        held {
            config.update(next)
            eventually("no se dijo") { notes.isNotEmpty() }
        }

        eventually("los ajustes se quedaron cambiados") { config.config.value == before }
        assertEquals(before, service.snapshot.value.config)
        assertTrue(notes.single(), "settings" in notes.single())

        config.update(next)
        eventually("ya libre, no se aplicaron") { service.snapshot.value.config == next }
        assertEquals(next, config.config.value)
    }

    /**
     * `tasklane.xml` se comparte con el equipo: lo que trae un `git pull` no se puede deshacer
     * porque la base estuviera ocupada en ese momento. Se quedan, y las filas se recolocan después.
     */
    @Test
    fun `unos ajustes que llegan de fuera con la base ocupada se quedan, y se aplican al quedar libre`() = ServiceFixture.use {
        create("a", TasklaneConfig.DOING)
        val before = config.config.value
        val pulled = before.copy(states = before.states.map { if (it.id == TasklaneConfig.DOING) it.copy(terminal = true) else it }).normalized()

        other().use { db ->
            db.writer.transaction {
                config.loadState(pulled.toState())
                eventually("no se dijo") { notes.isNotEmpty() }
                assertEquals(pulled, config.config.value)
            }
            eventually("las filas se quedaron como estaban") {
                db.reader.count("SELECT count(*) FROM task WHERE state_terminal = 1") == 1
            }
        }

        assertEquals(pulled, config.config.value)
        eventually("no se enteró la ventana") { service.snapshot.value.config == pulled }
        assertFalse(notes.toString(), notes.any { "undone" in it })
    }
}
