package com.tasklane.ui.actions

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import com.tasklane.domain.model.StateId
import com.tasklane.ui.common.StateIcons
import com.tasklane.ui.toolwindow.TasklanePanel
import javax.swing.Icon

/**
 * *Move to ▸*: mandar la selección a otro estado sin abrir el diálogo de edición.
 *
 * Cambiar de estado es lo que más se hace en una lista con estados, y hasta ahora sólo
 * se podía por el diálogo: abrir un modal, tocar un desplegable y aceptar, tres pasos
 * para lo que en un tablero es arrastrar una tarjeta. El submenú lo pone a dos clics y
 * `⇧⌥←/→` a ninguno.
 *
 * El estado en el que ya está la tarea sale **apagado** y no escondido: la lista de
 * destinos es la misma siempre y en el mismo orden que las pestañas, así que la
 * posición de cada uno se aprende. Una lista que cambia de tamaño según dónde estés
 * obliga a leerla entera cada vez.
 */
internal class MoveToStateActionGroup : ActionGroup(), DumbAware {

    init {
        isPopup = true
    }

    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val panel = TasklaneDataKeys.PANEL.getData(e.dataContext)
        e.presentation.isVisible = panel != null
        e.presentation.isEnabled = panel != null && panel.isSelectionEditable()
    }

    /**
     * Se recalculan en cada apertura: los estados son configuración del proyecto y
     * pueden haber cambiado de nombre, de orden o de número desde la anterior. Cada uno con
     * su círculo (2.30.0), el mismo que el botón de la tarjeta enseña para el actual.
     */
    override fun getChildren(e: AnActionEvent?): Array<AnAction> {
        val panel = e?.let { TasklaneDataKeys.PANEL.getData(it.dataContext) } ?: return EMPTY_ARRAY
        val states = panel.states
        return states.map { MoveToStateAction(it.id, it.name, StateIcons.of(it, states)) }.toTypedArray()
    }
}

private class MoveToStateAction(private val target: StateId, name: String, icon: Icon) : PanelAction() {

    init {
        templatePresentation.text = name
        templatePresentation.icon = icon
    }

    override fun update(e: AnActionEvent) {
        val panel = tasksPanelOf(e)
        e.presentation.isEnabled = panel != null && panel.isSelectionEditable() &&
            panel.selectedTasks().any { it.stateId != target }
    }

    override fun actionPerformed(e: AnActionEvent) {
        tasksPanelOf(e)?.moveSelectedTo(target)
    }
}

/**
 * Mover la selección una pestaña a la derecha o a la izquierda.
 *
 * Declaradas para que sean reasignables desde el keymap y salgan en *Search
 * Everywhere*; el atajo que traen de serie —`⇧⌥←/→`— lo instala [TasklanePanel] sobre
 * su propia lista, que es donde tiene sentido.
 *
 * Apagadas cuando no hay vecino en esa dirección, en vez de dar la vuelta: ver
 * [TasklanePanel.neighbourState].
 */
internal abstract class MoveByStateAction(private val delta: Int) : PanelAction() {

    override fun update(e: AnActionEvent) {
        val panel = tasksPanelOf(e)
        e.presentation.isEnabled = panel != null &&
            panel.isSelectionEditable() &&
            panel.moveTarget(delta) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val panel = tasksPanelOf(e) ?: return
        panel.moveTarget(delta)?.let(panel::moveSelectedTo)
    }
}

internal class MoveToNextStateAction : MoveByStateAction(1)

internal class MoveToPreviousStateAction : MoveByStateAction(-1)

/**
 * Cambiar de pestaña con el teclado: el `Alt+←/→` que ponía el IDE mientras los estados
 * eran `Content`s del `ContentManager` y que se perdió al bajarlos dentro del panel.
 * Quedó anotado como deuda en `docs/plan-rediseno.md` (R3), con la forma de pagarla —un
 * atajo local en la fila— que es exactamente ésta.
 *
 * No hace falta selección: cambiar de pestaña es mirar, no editar.
 */
internal abstract class SelectStateAction(private val delta: Int) : PanelAction() {

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = tasksPanelOf(e)?.neighbourState(delta) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        tasksPanelOf(e)?.selectNeighbourState(delta)
    }
}

internal class SelectNextStateAction : SelectStateAction(1)

internal class SelectPreviousStateAction : SelectStateAction(-1)

/**
 * Subir o bajar la tarea seleccionada un puesto en una pestaña con orden manual
 * (2.11.0). El atajo de serie —`⌘⇧↑/↓`, las teclas de *Move Line Up/Down*— lo instala
 * [TasklanePanel] sobre su lista; declararlas las hace reasignables y las pone en el menú
 * contextual, que es donde se descubre que la lista se puede ordenar a mano.
 */
internal abstract class MoveByPlaceAction(private val delta: Int) : PanelAction() {

    override fun update(e: AnActionEvent) {
        val panel = panelOf(e)
        e.presentation.isVisible = panel?.manualOrder == true
        e.presentation.isEnabled = panel?.canMoveSelected() == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        panelOf(e)?.moveSelectedBy(delta)
    }
}

internal class MoveUpAction : MoveByPlaceAction(-1)

internal class MoveDownAction : MoveByPlaceAction(1)
