package com.tasklane.ui.toolwindow

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.ToolWindow
import com.intellij.ui.content.ContentFactory
import com.tasklane.TasklaneBundle
import com.tasklane.data.config.TasklaneWorkspaceService
import com.tasklane.domain.model.RepositoryRef
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.TaskState
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.service.TaskService
import com.tasklane.service.ViewService
import com.tasklane.ui.common.noStatesPanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.CardLayout
import javax.swing.JPanel

/**
 * El contenido de la tool window: un panel por estado, uno visible cada vez.
 *
 * **Un solo `Content`, no uno por estado.** Con varios, el IDE pintaba su barra de
 * pestañas en el header, mezclada con el título de la ventana, el selector de
 * repositorio y el filtro; los recuentos quedaban perdidos ahí arriba. Ahora los
 * estados son una fila dentro del panel, encima del buscador ([StateTabRow]), y el
 * header vuelve a ser sólo cabecera. Se pierde la navegación `Alt+←/→` que ponía el
 * `ContentManager`; es un cambio pedido y consciente, anotado en
 * `docs/plan-rediseno.md`.
 *
 * Cambiar de estado no reconstruye nada: los paneles viven en un [CardLayout] y
 * conservan su árbol, su selección y sus grupos plegados. La identidad es el
 * [StateId] —nunca la posición ni el nombre, que son lo que el usuario puede
 * cambiar—, así que renombrar o reordenar estados en *Settings* tampoco tira nada.
 *
 * **Sólo los estados que se hayan dejado en la ventana** en la tabla de estados de los
 * ajustes (2.17.1), que de fábrica son todos. Quitar uno le quita su pestaña, y con ella su
 * panel; volver a ponerlo lo crea de nuevo.
 *
 * **Las notas (3.0.0) son una tarjeta más**, la de [NOTES_CARD]: un [TasklanePanel] sobre
 * el estado reservado `TasklaneConfig.NOTE`. No son una pestaña de la fila de estados ni
 * un segundo `Content` —eso es lo que se quitó en la 0.6.1—: se entra y se sale con un
 * solo icono en la cabecera, `Tasklane.ToggleNotes`, que también va en el Keymap.
 */
internal class TasklaneWindow(
    private val project: Project,
    private val toolWindow: ToolWindow,
) : Disposable {

    private val workspace = TasklaneWorkspaceService.getInstance(project)
    private val view = ViewService.getInstance(project)
    private val cards = CardLayout()
    private val root = JPanel(cards).apply {
        // Si se quitaron todos los estados de la ventana. Ver [noStatesPanel].
        add(noStatesPanel(project, TasklaneBundle.message("toolwindow.noStates")), EMPTY)
    }
    private val panels = mutableMapOf<StateId, TasklanePanel>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var selected: StateId? = null

    /** La lista de notas. Vive siempre: cambiar de vista no la reconstruye. */
    private val notes: TasklanePanel

    /** Si se están viendo las notas y no las tareas. Se recuerda al cerrar el proyecto. */
    var showingNotes: Boolean = false
        private set

    init {
        val service = TaskService.getInstance(project)
        // Se lee antes de nada: `sync` y `select` vuelven a las tareas y lo sobrescriben.
        val wasShowingNotes = workspace.showingNotes

        // Primera pasada síncrona: `createToolWindowContent` ya está en el EDT y así
        // la ventana nunca llega a pintarse vacía.
        val first = service.snapshot.value
        sync(inWindow(first.config.states, view.windowHidden.value))
        notes = TasklanePanel(project, TasklaneConfig.NOTE, onSelectState = { select(it) }).also { panel ->
            Disposer.register(this, panel)
            root.add(panel, NOTES_CARD)
        }
        // El estado que estaba abierto la última vez. Si ya no existe, el primero.
        select(workspace.selectedState?.let(::StateId), focus = false)
        if (wasShowingNotes) showNotes(true, focus = false)
        syncTitle(first.repositories)

        val content = ContentFactory.getInstance().createContent(root, "", false)
        content.isCloseable = false
        // Para que quien sólo tiene la tool window —el widget de la barra de estado— pueda
        // pedirle un estado. Ver `TaskReveal.showState`.
        content.putUserData(KEY, this)
        Disposer.register(content, this)
        toolWindow.contentManager.addContent(content)

        // La cabecera se instala una sola vez: el selector se esconde solo mientras
        // haya un único repositorio, y reinstalar las acciones haría parpadear todo.
        // El interruptor de notas va el primero: es el único que siempre se ve, y así no
        // cambia de sitio cuando el selector de repositorio aparece o se va.
        val toggleNotes = ActionManager.getInstance().getAction(TOGGLE_NOTES)
        toolWindow.setTitleActions(listOfNotNull(toggleNotes, RepoSelectorAction(project), ViewFilterAction(project)))

        scope.launch {
            combine(service.snapshot.map { it.config.states }, view.windowHidden, ::inWindow)
                .distinctUntilChanged()
                .collect { states -> withContext(Dispatchers.EDT) { sync(states) } }
        }

        scope.launch {
            service.snapshot
                .map { it.repositories }
                .distinctUntilChanged()
                .collect { repositories -> withContext(Dispatchers.EDT) { syncTitle(repositories) } }
        }
    }

    /**
     * Con un solo repositorio su nombre va al título: la ventana sigue diciendo de
     * quién son las tareas sin gastar un control en una lista de un elemento. Con
     * varios, el título estorba —lo dice el selector— y se limpia.
     */
    private fun syncTitle(repositories: List<RepositoryRef>) {
        if (toolWindow.isDisposed) return
        toolWindow.setTitle(repositories.singleOrNull()?.displayName.orEmpty())
    }

    /** Los estados con pestaña, en el orden de la configuración. */
    private fun inWindow(states: List<TaskState>, hidden: Set<StateId>): List<TaskState> =
        states.filter { it.id !in hidden }

    private fun sync(states: List<TaskState>) {
        if (toolWindow.isDisposed) return

        // 1. Estados que ya no existen. Su panel se dispone: con él se va su scope.
        val gone = panels.keys - states.map { it.id }.toSet()
        for (id in gone) {
            panels.remove(id)?.let { panel ->
                root.remove(panel)
                Disposer.dispose(panel)
            }
        }

        // 2. Estados nuevos. El orden de las tarjetas da igual —sólo se ve una—; el
        //    de la fila de pestañas lo pone la configuración en cada repintado.
        for (state in states) {
            panels.getOrPut(state.id) {
                TasklanePanel(project, state.id, onSelectState = { select(it) }).also { panel ->
                    // Colgado de la ventana: cerrar la tool window cancela el scope de
                    // corrutinas de cada panel sin tener que recorrerlos a mano.
                    Disposer.register(this, panel)
                    root.add(panel, state.id.value)
                }
            }
        }

        // 3. Si el estado visible desapareció, el primero que quede. Con las notas a la
        //    vista sólo se apunta: la tarjeta que se ve sigue siendo la de notas.
        if (selected == null || selected !in panels) {
            if (showingNotes) selected = states.firstOrNull()?.id
            else select(states.firstOrNull()?.id, focus = false)
        }
        root.revalidate()
        root.repaint()
    }

    /**
     * Enseña un estado. [focus] manda el cursor a la lista, que es lo que se quiere
     * al pulsar una pestaña y lo que **no** se quiere al abrir la ventana: robar el
     * foco al arrancar el IDE es de las cosas que más molestan de un plugin.
     */
    fun select(id: StateId?, focus: Boolean = true) {
        // La lista de notas pide su propio «estado» al revelar una nota (desde Search
        // Everywhere o una marca del editor): eso es ir a las notas.
        if (id == TasklaneConfig.NOTE) {
            showNotes(true, focus)
            return
        }
        // Pedir un estado es volver a las tareas: desde la barra de estado, desde una marca
        // del editor o con `⌥←/→`.
        setShowingNotes(false)
        val target = id?.takeIf { it in panels } ?: panels.keys.firstOrNull()
        if (target == null) {
            selected = null
            cards.show(root, EMPTY)
            return
        }
        selected = target
        workspace.selectedState = target.value
        cards.show(root, target.value)
        if (focus) panels[target]?.focusTree()
    }

    /**
     * Enseña las notas, o vuelve al estado que se estaba viendo. Es lo que hace el icono de
     * la cabecera y `Tasklane.ToggleNotes`.
     */
    fun showNotes(on: Boolean, focus: Boolean = true) {
        if (!on) {
            select(selected, focus)
            return
        }
        setShowingNotes(true)
        cards.show(root, NOTES_CARD)
        if (focus) notes.focusTree()
    }

    private fun setShowingNotes(on: Boolean) {
        showingNotes = on
        workspace.showingNotes = on
    }

    override fun dispose() {
        scope.cancel()
        panels.clear()
    }

    companion object {
        internal val KEY: Key<TasklaneWindow> = Key.create("Tasklane.window")

        /** La tarjeta de «no hay estados». Ningún `StateId` puede llamarse así: todos llevan prefijo. */
        private const val EMPTY = "tasklane.noStates"

        /** La tarjeta de las notas. Tampoco puede chocar con un `StateId`, por lo mismo. */
        private const val NOTES_CARD = "tasklane.notes"

        private const val TOGGLE_NOTES = "Tasklane.ToggleNotes"

        /** La ventana que vive en [toolWindow], si ya se construyó. Ver `ToggleNotesAction`. */
        fun of(toolWindow: ToolWindow?): TasklaneWindow? =
            toolWindow?.contentManager?.contents?.firstNotNullOfOrNull { it.getUserData(KEY) }
    }
}
