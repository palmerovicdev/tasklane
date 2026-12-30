package com.tasklane.service

import com.tasklane.data.sqlite.TaskStore
import com.tasklane.service.ServiceFixture.Companion.REPO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El servicio cuando **otro programa tiene reservada la base** más de lo que se le espera, o
 * cambió lo que se iba a tocar: nada se da por hecho, y lo que se quedó a medias se termina.
 */
class BusyServiceTest {

    private fun eventually(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            assertTrue(what, System.nanoTime() < end)
            Thread.sleep(20)
        }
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
}
