package com.tasklane.code

import com.intellij.codeInsight.intention.impl.BaseIntentionAction
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.tasklane.TasklaneBundle
import com.tasklane.domain.command.TaskCommand
import com.tasklane.service.TaskService
import com.tasklane.ui.editor.TaskEditDialog

/**
 * `Alt+Enter` sobre un comentario `TODO`: crea una tarea sin modificar el código.
 *
 * Abre el diálogo de tarea nueva con el texto del TODO de cuerpo, su palabra clave de
 * etiqueta y el ancla puesta. El comentario permanece en el código.
 *
 * La tarea nace en el repositorio activo, igual que la de *New Task from Code*.
 */
internal class TodoToTaskIntention : BaseIntentionAction() {

    override fun getFamilyName(): String = TasklaneBundle.message("intention.todo.family")

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        if (editor == null || file == null) return false
        val service = TaskService.getInstance(project)
        if (service.isReadOnly(service.snapshot.value.activeRepo)) return false
        TodoComments.at(project, file, editor.caretModel.offset) ?: return false
        text = TasklaneBundle.message("intention.todo.create")
        return true
    }

    /** Fuera de una write action: el diálogo no modifica el código. */
    override fun startInWriteAction(): Boolean = false

    override fun generatePreview(project: Project, editor: Editor, file: PsiFile): IntentionPreviewInfo =
        IntentionPreviewInfo.Html(TasklaneBundle.message("intention.todo.preview"))

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        if (editor == null || file == null) return
        val found = ReadAction.computeBlocking<TodoComments.Found?, RuntimeException> {
            TodoComments.at(project, file, editor.caretModel.offset)
        } ?: return
        val service = TaskService.getInstance(project)
        // Capturado antes del diálogo por lo mismo que en `NewTaskFromCodeAction`: el
        // snapshot se reasigna mientras está abierto.
        val snapshot = service.snapshot.value
        val repo = snapshot.activeRepo
        val preview = found.anchor

        val dialog = TaskEditDialog(
            project,
            snapshot.config,
            repo,
            initialBody = found.text,
            initialTags = listOfNotNull(found.keyword.takeIf { it.isNotEmpty() }),
            initialAnchors = listOf(preview),
            isNew = true,
        )
        if (!dialog.showAndGet()) return

        service.applyAll(
            dialog.companions + TaskCommand.Create(
                repo = repo,
                body = dialog.body,
                stateId = dialog.stateId,
                priorityId = dialog.priorityId,
                tags = dialog.tags,
                dueDate = dialog.dueDate,
                anchors = dialog.anchors,
                parentId = dialog.parentId,
            ),
        )
    }
}
