package com.tasklane.ui

import com.tasklane.domain.model.Grouping
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.ui.settings.buildConfig
import com.tasklane.ui.settings.toRows
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * La página de ajustes reconstruye la configuración con lo que enseña. Lo que no enseña
 * —cómo se listan las notas (3.0.0), que se cambia desde su lista— tiene que sobrevivir a
 * un *Apply*: si no, cualquier cambio en los ajustes lo devolvía a lo de fábrica.
 */
class ConfigRowsTest {

    @Test
    fun `aplicar los ajustes conserva como se listan las notas`() {
        val saved = TasklaneConfig.DEFAULT.copy(noteGrouping = Grouping.BY_TAG, noteManualOrder = false).normalized()
        val (states, priorities) = saved.toRows()

        val rebuilt = buildConfig(
            saved,
            states,
            priorities,
            saved.triggersEnabled,
            saved.repoDepth,
            saved.imageQuotaMegabytes,
            saved.tagColors,
        ).normalized()

        assertEquals(Grouping.BY_TAG, rebuilt.noteGrouping)
        assertEquals(false, rebuilt.noteManualOrder)
        assertEquals("sin tocar nada, la página no está modificada", saved, rebuilt)
    }

    @Test
    fun `lo que la pagina si edita gana sobre lo guardado`() {
        val saved = TasklaneConfig.DEFAULT.normalized()
        val (states, priorities) = saved.toRows()

        val rebuilt = buildConfig(saved, states, priorities, triggersEnabled = false, repoDepth = 3, imageQuotaMegabytes = 0)

        assertEquals(false, rebuilt.triggersEnabled)
        assertEquals(3, rebuilt.repoDepth)
        assertEquals(0, rebuilt.imageQuotaMegabytes)
    }
}
