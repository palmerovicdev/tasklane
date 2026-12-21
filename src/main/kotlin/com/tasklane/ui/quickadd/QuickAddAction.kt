package com.tasklane.ui.quickadd

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.service.TaskService
import com.tasklane.ui.editor.TaskEditDialog

/**
 * Crear una tarea desde cualquier sitio del IDE, sin abrir la Tool Window.
 *
 * El atajo por defecto es `⌘⌥R`, que en el keymap de macOS ya es *Resume Program*.
 * Se mantiene a sabiendas —ver `docs/architecture.html` §14—: el IDE señala el
 * conflicto en *Settings → Keymap* y quien use el depurador a diario lo reasigna.
 * La alternativa, un atajo libre pero incómodo, penalizaría el caso común.
 *
 * **Abre el mismo diálogo que el botón *New Task*** y no un popup propio, que es lo
 * que hacía hasta la `0.6.7`. Eran dos formas distintas de escribir lo mismo, con dos
 * conjuntos de campos —el popup no tenía vencimiento, etiquetas ni barra de formato— y
 * dos sitios donde arreglar cada cosa. Los triggers de prioridad, que era lo único que
 * el popup sabía hacer y el diálogo no, se mudaron con él: ver [TaskEditDialog].
 *
 * La tarea nace en el **repositorio activo**, el mismo que usa *New Task*. El popup
 * proponía el del fichero abierto en el editor porque llevaba un selector con el que
 * corregirlo; sin ese selector, adivinar sería mandar tareas a un repositorio que
 * quizá ni se está mirando.
 */
internal class QuickAddAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabled = project != null &&
            TaskService.getInstance(project).let { !it.isReadOnly(it.snapshot.value.activeRepo) }
    }

    override fun actionPerformed(e: AnActionEvent) {
        // Siempre una tarea, también con la ventana en las notas: las notas tienen su propio
        // atajo, *Quick Add Note* (3.0.0).
        createTask(e.project ?: return)
    }

    companion object {

        // Both entry points run on the EDT. Keep a held system key from nesting modal editors.
        private val editing = mutableSetOf<Project>()

        /** @param note crear una nota (3.0.0) y no una tarea. Lo pasa *Quick Add Note*. */
        fun createTask(project: Project, note: Boolean = false) {
            if (project.isDisposed || project in editing) return
            val service = TaskService.getInstance(project)
            val snapshot = service.snapshot.value
            // Capture before showing the dialog: attachments and the new task must share a repository.
            val repo = snapshot.activeRepo
            if (service.isReadOnly(repo)) return
            editing.add(project)
            try {
                val dialog = TaskEditDialog(
                    project,
                    snapshot.config,
                    repo,
                    initialState = if (note) TasklaneConfig.NOTE else null,
                )
                if (!dialog.showAndGet() || project.isDisposed || service.isReadOnly(repo)) return
                service.applyAll(
                    dialog.companions + TaskCommand.Create(
                        repo, dialog.body, dialog.stateId, dialog.priorityId, dialog.tags, dialog.dueDate,
                        anchors = dialog.anchors,
                        parentId = dialog.parentId,
                    ),
                )
            } finally {
                editing.remove(project)
            }
        }
    }
}

/**
 * *Quick Add Note* (3.0.0): el Quick Add de las notas, desde cualquier sitio del IDE, con su
 * propio atajo —`⌃⌥⌘R`— para no confundirlo con el de las tareas.
 */
internal class QuickAddNoteAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabled = project != null &&
            TaskService.getInstance(project).let { !it.isReadOnly(it.snapshot.value.activeRepo) }
    }

    override fun actionPerformed(e: AnActionEvent) {
        QuickAddAction.createTask(e.project ?: return, note = true)
    }
}
