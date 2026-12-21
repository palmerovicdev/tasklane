package com.tasklane.ui.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.wm.ToolWindowManager
import com.tasklane.ui.toolwindow.TasklanePanel
import com.tasklane.ui.toolwindow.TasklaneWindow

/**
 * *Tasks | Notes* (3.0.0): el botón *Notes* de la derecha de la barra que cambia entre las tareas
 * y las notas. Declarada en `plugin.xml` para que se le pueda poner atajo en el Keymap;
 * desde el editor, con la ventana cerrada, la abre ya en las notas.
 */
internal class ToggleNotesAction : DumbAwareToggleAction() {

    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    /** Con su nombre al lado del icono: en la barra es un botón que se lee, no uno más. */
    init {
        templatePresentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
    }

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.isEnabled = e.project != null
    }

    override fun isSelected(e: AnActionEvent): Boolean = windowOf(e)?.showingNotes == true

    override fun setSelected(e: AnActionEvent, state: Boolean) {
        val project = e.project ?: return
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TasklanePanel.TOOL_WINDOW_ID) ?: return
        // Por `activate` y en su `Runnable`: si la ventana no se había abierto, su contenido
        // no existe hasta entonces.
        toolWindow.activate({ TasklaneWindow.of(toolWindow)?.showNotes(state) }, true)
    }

    private fun windowOf(e: AnActionEvent): TasklaneWindow? {
        val project = e.project ?: return null
        return TasklaneWindow.of(ToolWindowManager.getInstance(project).getToolWindow(TasklanePanel.TOOL_WINDOW_ID))
    }
}
