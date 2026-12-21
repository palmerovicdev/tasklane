package com.tasklane.ui.editor

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.tasklane.TasklaneBundle
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import javax.swing.JComponent

/** *Make Subtask Of…*: hangs the selected [tasks] from another one, chosen among the cards of the list. */
internal class ParentTaskDialog(
    project: Project,
    repo: RepoKey,
    config: TasklaneConfig,
    tasks: Set<TaskId>,
) : DialogWrapper(project) {

    private val picker = TaskCardPicker(
        project, repo, config,
        initial = null,
        exclude = tasks,
        onChosen = { isOKActionEnabled = true },
        onAccept = { doOKAction() },
    )

    /** Only meaningful once accepted. */
    val parentId: TaskId? get() = picker.chosen?.id

    init {
        title = TasklaneBundle.message("dialog.parent.title", tasks.size)
        setOKButtonText(TasklaneBundle.message("dialog.parent.ok"))
        init()
        isOKActionEnabled = false
    }

    override fun createCenterPanel(): JComponent = picker

    override fun getPreferredFocusedComponent(): JComponent = picker.focusTarget

    /** Remembers its size: the taller it is, the more cards it shows. */
    override fun getDimensionServiceKey(): String = "Tasklane.ParentTaskDialog"
}
