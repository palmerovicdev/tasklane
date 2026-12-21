package com.tasklane.ui.editor

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.util.ui.JBUI
import com.tasklane.TasklaneBundle
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel

/** *Make Subtask Of…*: hangs the selected [tasks] from another one without opening each in the editor. */
internal class ParentTaskDialog(
    project: Project,
    repo: RepoKey,
    config: TasklaneConfig,
    tasks: Set<TaskId>,
) : DialogWrapper(project) {

    private val picker = ParentTaskField(project, repo, config, initial = null, exclude = tasks)

    /** Only meaningful once accepted. */
    val parentId: TaskId? get() = picker.parentId

    init {
        title = TasklaneBundle.message("dialog.parent.title", tasks.size)
        setOKButtonText(TasklaneBundle.message("dialog.parent.ok"))
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout()).apply {
        add(picker, BorderLayout.CENTER)
        preferredSize = Dimension(JBUI.scale(WIDTH), preferredSize.height)
    }

    override fun getPreferredFocusedComponent(): JComponent = picker.focusTarget

    override fun doValidate(): ValidationInfo? = picker.validateSelection(required = true)

    private companion object {
        const val WIDTH = 420
    }
}
