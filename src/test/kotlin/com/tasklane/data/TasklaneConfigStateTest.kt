package com.tasklane.data

import com.intellij.openapi.util.JDOMUtil
import com.intellij.util.xmlb.SkipDefaultsSerializationFilter
import com.intellij.util.xmlb.XmlSerializer
import com.tasklane.data.config.TasklaneConfigState
import com.tasklane.data.config.toDomain
import com.tasklane.data.config.toState
import com.tasklane.domain.model.DateAnchor
import com.tasklane.domain.model.Grouping
import com.tasklane.domain.model.PriorityId
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.TaskPriority
import com.tasklane.domain.model.TaskState
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasklaneConfigStateTest {

    @Test
    fun `ida y vuelta conserva la configuracion de fabrica`() {
        val decoded = TasklaneConfig.DEFAULT.toState().toDomain()
        assertEquals(TasklaneConfig.DEFAULT, decoded)
    }

    @Test
    fun `los triggers de estado viajan, y uno vacio no se escribe`() {
        val config = TasklaneConfig.DEFAULT.copy(
            states = TasklaneConfig.DEFAULT.states.mapIndexed { i, s -> s.copy(trigger = if (i == 0) "  " else s.trigger) },
        ).normalized()
        val state = config.toState()
        assertEquals(listOf(null, "@doing", "@done"), state.states.map { it.trigger })
        val xml = JDOMUtil.write(XmlSerializer.serialize(state))
        assertTrue(xml, "trigger=\"@doing\"" in xml)
        assertEquals(listOf(null, "@doing", "@done"), state.toDomain()!!.states.map { it.trigger })
    }

    @Test
    fun `un tasklane xml sin triggers de estado se sigue leyendo`() {
        val state = TasklaneConfig.DEFAULT.toState().apply { states.forEach { it.trigger = null } }
        assertEquals(listOf<String?>(null, null, null), state.toDomain()!!.states.map { it.trigger })
    }

    @Test
    fun `el orden sale de la posicion en la lista, no de un atributo`() {
        // `order` deliberadamente mentiroso: el fichero no lo guarda, asi que al
        // volver tiene que reconstruirse desde la posicion.
        val config = TasklaneConfig(
            states = listOf(
                TaskState(StateId("a"), "A", 99, isDefault = true),
                TaskState(StateId("b"), "B", 99),
            ),
            priorities = listOf(
                TaskPriority(PriorityId("p"), "P", 77, 0x101010, 0x202020, isDefault = true),
                TaskPriority(PriorityId("q"), "Q", 77, 0x303030, 0x404040),
            ),
        )

        val decoded = config.toState().toDomain()!!
        assertEquals(listOf(0, 1), decoded.states.map { it.order })
        assertEquals(listOf(0, 1), decoded.priorities.map { it.order })
    }

    @Test
    fun `los colores viajan en hexadecimal legible`() {
        val state = TasklaneConfig.DEFAULT.toState()
        assertEquals("6C8EBF", state.priorities.first().colorLight)
        assertEquals("7FA8CC", state.priorities.first().colorDark)
    }

    @Test
    fun `un color con ceros a la izquierda no pierde digitos`() {
        val config = TasklaneConfig(
            states = TasklaneConfig.DEFAULT.states,
            priorities = listOf(TaskPriority(PriorityId("p"), "P", 0, 0x000102, 0x0000FF, isDefault = true)),
        )
        val decoded = config.toState().toDomain()!!
        assertEquals(0x000102, decoded.priorities.single().colorLight)
        assertEquals(0x0000FF, decoded.priorities.single().colorDark)
    }

    @Test
    fun `un enum desconocido cae al valor seguro en vez de reventar`() {
        val state = TasklaneConfig.DEFAULT.toState()
        state.states.first().grouping = "BY_MOON_PHASE"
        state.states.first().anchor = "WHENEVER"

        val decoded = state.toDomain()!!
        assertEquals(Grouping.NONE, decoded.states.first().grouping)
        assertEquals(DateAnchor.UPDATED, decoded.states.first().anchor)
    }

    @Test
    fun `un fichero sin estados o sin prioridades no produce una config a medias`() {
        // Devolver null es lo que deja que el servicio siembre desde la plantilla.
        assertNull(TasklaneConfigState().toDomain())
        assertNull(TasklaneConfig.DEFAULT.toState().also { it.states.clear() }.toDomain())
        assertNull(TasklaneConfig.DEFAULT.toState().also { it.priorities.clear() }.toDomain())
    }

    @Test
    fun `una entrada sin id se descarta y las demas sobreviven`() {
        val state = TasklaneConfig.DEFAULT.toState()
        state.states.first().id = ""

        val decoded = state.toDomain()!!
        assertEquals(listOf("Doing", "Done"), decoded.states.map { it.name })
    }

    @Test
    fun `las anotaciones xmlb serializan y recuperan el bean entero`() {
        // Esto es lo que la plataforma hace al escribir .idea/tasklane.xml. Testearlo
        // aqui es lo unico que detecta una anotacion mal puesta antes de que el
        // fichero salga silenciosamente vacio.
        val element = XmlSerializer.serialize(TasklaneConfig.DEFAULT.toState())
        val roundTripped = XmlSerializer.deserialize(element, TasklaneConfigState::class.java)

        assertEquals(TasklaneConfig.DEFAULT, roundTripped.toDomain())
    }

    @Test
    fun `la profundidad de deteccion viaja con la configuracion del proyecto`() {
        val config = TasklaneConfig.DEFAULT.copy(repoDepth = 3)
        assertEquals(3, config.toState().toDomain()!!.repoDepth)
    }

    @Test
    fun `una profundidad absurda se recorta en vez de romper el selector`() {
        assertEquals(
            TasklaneConfig.MAX_REPO_DEPTH,
            TasklaneConfig.DEFAULT.copy(repoDepth = 99).normalized().repoDepth,
        )
        assertEquals(0, TasklaneConfig.DEFAULT.copy(repoDepth = -1).normalized().repoDepth)
    }

    /**
     * **El tope de escalado desapareció en la 2.3**, pero los `tasklane.xml` escritos antes
     * lo llevan como atributo. Tiene que seguir leyéndose sin él: un atributo que ya no
     * significa nada no puede dejar un proyecto sin configuración.
     */
    @Test
    fun `un tasklane xml con el tope de escalado de antes se sigue leyendo`() {
        val element = XmlSerializer.serialize(TasklaneConfig.DEFAULT.toState()).setAttribute("imageMaxSize", "400")
        val xml = JDOMUtil.write(element)
        assertTrue(xml, xml.contains("imageMaxSize=\"400\""))

        val state = XmlSerializer.deserialize(JDOMUtil.load(xml), TasklaneConfigState::class.java)
        assertEquals(TasklaneConfig.DEFAULT, state.toDomain())
    }

    // ---------------------------------------------------------------- notas (3.0.0)

    @Test
    fun `como se listan las notas viaja por el fichero y de fabrica no se escribe`() {
        // Con el filtro con el que la plataforma escribe `tasklane.xml`: lo de fábrica no sale.
        val plain = JDOMUtil.write(XmlSerializer.serialize(TasklaneConfig.DEFAULT.toState(), SkipDefaultsSerializationFilter()))
        assertTrue("de fábrica no se escribe nada nuevo: $plain", "note" !in plain)
        val changed = JDOMUtil.write(
            XmlSerializer.serialize(TasklaneConfig.DEFAULT.copy(noteGrouping = Grouping.BY_TAG).toState(), SkipDefaultsSerializationFilter()),
        )
        assertTrue(changed, "noteGrouping=\"BY_TAG\"" in changed)

        val config = TasklaneConfig.DEFAULT.copy(noteGrouping = Grouping.BY_TAG, noteManualOrder = false)
        val decoded = config.toState().toDomain()!!
        assertEquals(Grouping.BY_TAG, decoded.noteGrouping)
        assertEquals(false, decoded.noteManualOrder)
        assertEquals(Grouping.BY_TAG, decoded.state(TasklaneConfig.NOTE)!!.grouping)
        assertEquals(false, decoded.state(TasklaneConfig.NOTE)!!.manualOrder)
    }

    @Test
    fun `las notas no se agrupan por prioridad`() {
        val config = TasklaneConfig.DEFAULT.copy(noteGrouping = Grouping.BY_PRIORITY).normalized()
        assertEquals(Grouping.NONE, config.noteGrouping)
    }
}
