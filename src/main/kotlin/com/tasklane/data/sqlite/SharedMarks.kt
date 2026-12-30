package com.tasklane.data.sqlite

import com.tasklane.domain.model.RepoKey

/**
 * Lo que este plugin le dice, en la tabla `chore`, a **otro programa con la misma base
 * abierta** —la versión de terminal—. Son un contrato: cambiar un nombre aquí deja al otro
 * leyendo una marca que ya nadie escribe.
 */
internal object SharedMarks {

    /**
     * El plugin que abrió esta base admite otro escritor: reserva la base al escribir, numera
     * las filas dentro de la transacción y se entera de lo que cambia por fuera. `n` = 1. Sin
     * ella, el otro sólo lee.
     */
    const val WRITERS = "shared-writers"

    private const val REMOVING = "removing:"

    /** Lo que casa con todas las de [removing]. */
    const val ANY_REMOVING = "$REMOVING%"

    /**
     * Ese repositorio se está vaciando o quitando: nadie puede añadirle nada, porque se
     * borraría sin que nadie lo hubiera visto. `at` = cuándo empezó, `n` = 0.
     */
    fun removing(repo: RepoKey): String = "$REMOVING${repo.value}"
}
