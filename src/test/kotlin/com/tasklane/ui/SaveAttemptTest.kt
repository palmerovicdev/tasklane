package com.tasklane.ui

import com.tasklane.domain.command.RepoScoped
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.TaskId
import com.tasklane.ui.editor.SaveAttempt
import com.tasklane.ui.editor.SaveAttempt.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Aceptar el diálogo: se cierra sólo si se guardó, y se guarda una sola vez. */
class SaveAttemptTest {

    private var gone = false
    private var confirms = 0
    private var confirm = true
    private var companions: List<RepoScoped>? = emptyList()
    private val answers = ArrayDeque<() -> Boolean>()
    private var saves = 0

    private val attempt: SaveAttempt = SaveAttempt(
        gone = { gone },
        confirmCreate = { confirms++; confirm },
        askCompanions = { companions },
        save = { saves++; answers.removeFirstOrNull()?.invoke() ?: true },
    )

    @Test
    fun `lo que no se guardo se puede volver a intentar`() {
        answers += { false }
        assertEquals(Result.REFUSED, attempt.run())
        assertEquals(Result.SAVED, attempt.run())
        assertEquals(2, saves)
    }

    @Test
    fun `aceptar dos veces guarda una`() {
        // La segunda llega mientras se guarda —una barra modal sigue atendiendo al teclado—...
        answers += { assertEquals(Result.STAYED, attempt.run()); true }
        assertEquals(Result.SAVED, attempt.run())
        // ...o cuando ya se guardó y la ventana aún no se ha ido.
        assertEquals(Result.STAYED, attempt.run())
        assertEquals(1, saves)
    }

    @Test
    fun `echarse atras en la pregunta de la jerarquia no guarda ni cierra`() {
        companions = null
        assertEquals(Result.STAYED, attempt.run())
        assertEquals(0, saves)
        companions = listOf(TaskCommand.ToggleComplete(RepoKey("root"), TaskId("a")))
        assertEquals(Result.SAVED, attempt.run())
        assertEquals(companions, attempt.companions)
    }

    @Test
    fun `si la tarea ya no esta se ofrece como nueva, y decir que no la deja abierta`() {
        gone = true
        confirm = false
        assertEquals(Result.STAYED, attempt.run())
        assertEquals(0, saves)
        confirm = true
        answers += { assertTrue(attempt.createAgain); false }
        assertEquals(Result.REFUSED, attempt.run())
        assertEquals("ya se dijo que sí: no se vuelve a preguntar", Result.SAVED, attempt.run())
        assertEquals(2, confirms)
        assertEquals(2, saves)
    }

    /** Editar lo que no está no falla: hay que mirar después, o se perdería sin decirlo. */
    @Test
    fun `si la borran mientras se guarda se ofrece como nueva`() {
        answers += { assertFalse(attempt.createAgain); gone = true; true }
        assertEquals(Result.SAVED, attempt.run())
        assertTrue(attempt.createAgain)
        assertEquals(2, saves)
    }

    @Test
    fun `si la tarea vuelve se guarda en ella y no como otra`() {
        gone = true
        answers += { false }
        attempt.run()
        gone = false
        assertEquals(Result.SAVED, attempt.run())
        assertFalse(attempt.createAgain)
    }
}
