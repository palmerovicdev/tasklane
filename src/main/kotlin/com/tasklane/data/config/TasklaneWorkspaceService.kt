package com.tasklane.data.config

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.util.xmlb.annotations.Attribute
import com.tasklane.domain.export.ExportFormat
import com.tasklane.domain.model.AnchorMarkerStyle
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.StatusBarChoice
import com.tasklane.domain.model.TaskFilter

/**
 * Estado de UI del proyecto: qué repositorio y qué estado estaban seleccionados, si
 * la búsqueda miraba a todos los repositorios, qué filtro de vista estaba puesto, en
 * qué formato se exporta, cómo se marcan las anclas en el editor y qué cuenta la barra
 * de estado.
 *
 * Va a `workspace.xml` y no a `tasklane.xml` porque no es una decisión que se
 * comparta con el equipo, sino dónde estaba mirando **esta** persona en **esta**
 * máquina. Y `workspace.xml` ya está fuera de VCS, así que no hay que ignorar nada.
 *
 * La clave se guarda como `String` y no como `RepoKey`: si el repositorio ya no
 * existe al reabrir, el reducer cae al primero del catálogo sin que aquí haya que
 * validar nada.
 */
@Service(Service.Level.PROJECT)
@State(name = "TasklaneWorkspace", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class TasklaneWorkspaceService : PersistentStateComponent<TasklaneWorkspaceService.WorkspaceState> {

    class WorkspaceState {
        @Attribute
        var selectedRepo: String? = null

        @Attribute
        var searchAllRepos: Boolean = false

        /**
         * Se guarda el nombre y no el `enum`: un valor escrito por una versión más
         * nueva se lee aquí como desconocido y cae al por defecto, en vez de tumbar
         * la deserialización del componente entero. Mismo motivo en [viewFilter].
         */
        @Attribute
        var exportFormat: String? = null

        @Attribute
        var viewFilter: String? = null

        @Attribute
        var selectedState: String? = null

        /** Si la ventana enseñaba las notas y no las tareas (3.0.0). */
        @Attribute
        var showingNotes: Boolean = false

        @Attribute
        var anchorMarker: String? = null

        @Attribute
        var dueReminders: Boolean = true

        @Attribute
        var archiveDays: Int = 0

        /** Los ids separados por comas; `null` es «lo de fábrica». Ver [StatusBarChoice]. */
        @Attribute
        var statusBarStates: String? = null

        @Attribute
        var statusBarOverdue: Boolean = true

        /** Los estados que no salen en el tablero, separados por comas. Ver [boardHidden]. */
        @Attribute
        var boardHidden: String? = null

        /** Los que no salen en la tool window, igual. Ver [windowHidden]. */
        @Attribute
        var windowHidden: String? = null
    }

    private var state = WorkspaceState()

    var selectedRepo: String?
        get() = state.selectedRepo?.takeIf { it.isNotBlank() }
        set(value) {
            state.selectedRepo = value
        }

    /** Alcance de la búsqueda. Por defecto, sólo el repositorio activo. */
    var searchAllRepos: Boolean
        get() = state.searchAllRepos
        set(value) {
            state.searchAllRepos = value
        }

    /**
     * El estado que estaba abierto. Se guarda como `String` por lo mismo que
     * [selectedRepo]: si ya no existe al reabrir, la ventana cae al primero sin que
     * aquí haya que validar nada.
     */
    var selectedState: String?
        get() = state.selectedState?.takeIf { it.isNotBlank() }
        set(value) {
            state.selectedState = value
        }

    /** Si la ventana enseña las notas (3.0.0). Se recuerda como el estado abierto. */
    var showingNotes: Boolean
        get() = state.showingNotes
        set(value) {
            state.showingNotes = value
        }

    /**
     * Filtro de vista de la ventana. Se recuerda porque es una forma de mirar la
     * lista —«enséñame sólo lo vencido»— y no una acción: perderla al reabrir
     * obligaría a volver a elegirla cada mañana.
     */
    var viewFilter: TaskFilter
        get() = TaskFilter.entries.firstOrNull { it.name == state.viewFilter } ?: TaskFilter.ALL
        set(value) {
            state.viewFilter = value.name
        }

    /**
     * Cómo se marcan en el editor las líneas con tareas. Ver [AnchorMarkerStyle].
     *
     * Aquí y no en `tasklane.xml` porque no es una decisión del proyecto: no cambia
     * nada de lo que se guarda ni de lo que ve el equipo, sólo qué dibuja **esta**
     * instalación encima del código. Compartirla obligaría a que todo el equipo mirara
     * el margen igual.
     */
    var anchorMarker: AnchorMarkerStyle
        get() = AnchorMarkerStyle.entries.firstOrNull { it.name == state.anchorMarker } ?: AnchorMarkerStyle.GUTTER
        set(value) {
            state.anchorMarker = value.name
        }

    /**
     * Si se avisa de lo que vence hoy o ya venció (2.9.0). Encendido de fábrica: es para
     * lo que existe la fecha. De la persona y no del proyecto, como [anchorMarker]: que
     * a uno le moleste el aviso no dice nada de cómo trabaja el resto del equipo.
     */
    var dueReminders: Boolean
        get() = state.dueReminders
        set(value) {
            state.dueReminders = value
        }

    /**
     * Cuántos días hacia atrás se enseña lo terminado (2.10.0); `0` es «todo», que es como
     * venía y como sigue de fábrica: esconder tareas sin que nadie lo pida sería
     * indistinguible de perderlas. De la persona, como el filtro de vista: es una forma
     * de mirar la lista, no de guardarla.
     */
    var archiveDays: Int
        get() = state.archiveDays.coerceAtLeast(0)
        set(value) {
            state.archiveDays = value.coerceAtLeast(0)
        }

    /**
     * Qué cuenta el widget de la barra de estado (2.14.0). De la persona, como el aviso de
     * vencimientos. Una cadena vacía es «ningún estado», que no es lo mismo que `null`: lo
     * de fábrica sigue a la configuración y la elección vacía no.
     */
    var statusBar: StatusBarChoice
        get() = StatusBarChoice(
            states = state.statusBarStates?.split(',')?.filter { it.isNotBlank() }?.mapTo(LinkedHashSet(), ::StateId),
            overdue = state.statusBarOverdue,
        )
        set(value) {
            state.statusBarStates = value.states?.joinToString(",") { it.value }
            state.statusBarOverdue = value.overdue
        }

    /**
     * Los estados que **no** tienen columna en el tablero (2.17.1). De la persona, como lo que
     * cuenta la barra de estado: qué columnas quiere uno delante no dice nada del equipo.
     *
     * Se guardan los que se quitan y no los que se ven para que un estado nuevo salga en el
     * tablero sin que nadie tenga que acordarse de marcarlo, y uno borrado deje de importar.
     */
    var boardHidden: Set<StateId>
        get() = stateIds(state.boardHidden)
        set(value) {
            state.boardHidden = joined(value)
        }

    /** Los estados que **no** tienen pestaña en la tool window (2.17.1). Como [boardHidden]. */
    var windowHidden: Set<StateId>
        get() = stateIds(state.windowHidden)
        set(value) {
            state.windowHidden = joined(value)
        }

    private fun stateIds(raw: String?): Set<StateId> =
        raw?.split(',')?.filter { it.isNotBlank() }?.mapTo(LinkedHashSet(), ::StateId).orEmpty()

    /** Vacío no se escribe: el atributo sólo aparece en `workspace.xml` cuando se ha quitado algo. */
    private fun joined(ids: Set<StateId>): String? = ids.takeIf { it.isNotEmpty() }?.joinToString(",") { it.value }

    /** Formato del portapapeles. Markdown por defecto: es lo que entiende el destino habitual. */
    var exportFormat: ExportFormat
        get() = ExportFormat.entries.firstOrNull { it.name == state.exportFormat } ?: ExportFormat.MARKDOWN
        set(value) {
            state.exportFormat = value.name
        }

    override fun getState(): WorkspaceState = state

    override fun loadState(state: WorkspaceState) {
        this.state = state
    }

    companion object {
        fun getInstance(project: Project): TasklaneWorkspaceService = project.service()
    }
}
