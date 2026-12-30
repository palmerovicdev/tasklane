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

    /** El repositorio de una de [removing]. */
    fun repoOf(name: String): RepoKey = RepoKey(name.removePrefix(REMOVING))
}

/**
 * Los anuncios de [SharedMarks.removing] de una sesión: ponerlos antes de quitar un repositorio y
 * **no dejar ninguno puesto** al terminar. Uno olvidado impediría al otro programa añadir nada a
 * ese repositorio hasta que el proyecto se volviera a abrir.
 *
 * Por eso retirar no escribe: apunta, y [retire] lo hace en cuanto la base esté libre, las veces
 * que haga falta. También lo que no se pudo dejar en orden al abrir, que es lo que hay en la base
 * cuando esto se crea.
 */
internal class RemovalMarks(private val store: TaskStore) {

    /** Anunciar y retirar, de uno en uno: retirar no puede llevarse lo que se acaba de anunciar. */
    private val writing = Any()

    /** Los que ya no se están quitando y aún lo dicen. Con su propio cerrojo: [end] viene del EDT. */
    private val ended: MutableSet<RepoKey> = LinkedHashSet()

    @Volatile
    private var settled = false

    init {
        if (store.readOnly) settled = true
        // Si ni leerlas se puede, no es esto lo que tiene que impedir abrir el proyecto.
        else runCatching { ended += store.removalsLeft() }
    }

    /** Lanza si no se pudo decir, y entonces no se puede quitar nada. */
    fun announce(repo: RepoKey, at: Long) = synchronized(writing) {
        store.announceRemoval(repo, at)
        synchronized(ended) { ended -= repo }
        Unit
    }

    /** [repo] se terminó de quitar, falló o se canceló. No espera a la base. */
    fun end(repo: RepoKey) = synchronized(ended) {
        ended += repo
        settled = false
    }

    /** Retira lo pendiente, si se puede ahora. Sin nada pendiente no toca la base. */
    fun retire(at: Long) {
        if (settled) return
        synchronized(writing) {
            val now = synchronized(ended) { ended.toSet() }
            if (!store.settleMarks(at, now)) return
            synchronized(ended) {
                ended -= now
                settled = ended.isEmpty()
            }
        }
    }
}
