package com.tasklane.ui.editor

import com.tasklane.domain.command.RepoScoped

/**
 * Aceptar el diálogo de una tarea, **sin perder lo escrito si no se pudo guardar**: el diálogo
 * sólo se cierra con [Result.SAVED]. Hasta aquí se cerraba primero y se guardaba después, y con
 * la base ocupada por otro programa, o la principal borrada desde él, lo escrito se iba con él.
 *
 * Aparte del diálogo para poder probarlo: esto decide, y el diálogo pregunta y enseña.
 */
internal class SaveAttempt(
    /** Si la tarea que se edita ya no está. */
    private val gone: () -> Boolean,
    /** Pregunta si guardar lo escrito como una tarea nueva. */
    private val confirmCreate: () -> Boolean,
    /** Las preguntas de la jerarquía. `null` si el usuario se echa atrás. */
    private val askCompanions: () -> List<RepoScoped>?,
    /** Guarda, y dice si quedó guardado. */
    private val save: () -> Boolean,
) {

    enum class Result {
        SAVED,

        /** No se pudo, y hay que decirlo. */
        REFUSED,

        /** El usuario se echó atrás, o ya se está guardando o se guardó. */
        STAYED,
    }

    /** Lo que tiene que cambiar con la tarea, en el mismo lote. */
    var companions: List<RepoScoped> = emptyList()
        private set

    /** La tarea que se editaba ya no está y se guarda como una nueva. */
    var createAgain: Boolean = false
        private set

    /** Un segundo `Enter` mientras se espera a la base, o antes de cerrarse, no crea otra. */
    private var busy = false

    fun run(): Result {
        if (busy) return Result.STAYED
        busy = true
        val result = try {
            attempt()
        } catch (e: Throwable) {
            busy = false
            throw e
        }
        busy = result == Result.SAVED
        return result
    }

    private fun attempt(): Result {
        while (true) {
            if (!gone()) createAgain = false
            else if (!createAgain && !confirmCreate()) return Result.STAYED
            else createAgain = true
            companions = askCompanions() ?: return Result.STAYED
            if (!save()) return Result.REFUSED
            // La borraron mientras se esperaba el turno de escribir: guardar en lo que no está no
            // falla ni guarda. Se vuelve a preguntar.
            if (createAgain || !gone()) return Result.SAVED
        }
    }
}
