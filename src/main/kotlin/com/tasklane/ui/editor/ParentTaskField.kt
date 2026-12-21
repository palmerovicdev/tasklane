package com.tasklane.ui.editor

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.components.fields.ExtendableTextComponent
import com.intellij.ui.components.fields.ExtendableTextField
import com.intellij.util.ui.JBUI
import com.tasklane.TasklaneBundle
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.service.TaskService
import com.tasklane.ui.common.StateIcons
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JPanel

/**
 * The parent of a task, in the task dialog. It works as a drop-down: it shows the chosen task and
 * a click opens the cards of the list to choose another one. See [TaskCardPicker].
 *
 * Nothing is typed here, only in the search of the popup, so there is no text that looks like a
 * parent without being one.
 */
internal class ParentTaskField(
    private val project: Project,
    private val repo: RepoKey,
    private val config: TasklaneConfig,
    initial: TaskId?,
    private val exclude: Set<TaskId>,
) : JPanel(BorderLayout()) {

    private var selected: Task? = initial?.let(TaskService.getInstance(project)::task)

    private var popup: JBPopup? = null

    private val field = ExtendableTextField().apply {
        isEditable = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        emptyText.text = TasklaneBundle.message("dialog.task.parent.hint")
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (e.button == MouseEvent.BUTTON1) open()
            }
        })
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                when (e.keyCode) {
                    KeyEvent.VK_SPACE, KeyEvent.VK_DOWN -> open()
                    KeyEvent.VK_DELETE, KeyEvent.VK_BACK_SPACE -> choose(null)
                    else -> return
                }
                e.consume()
            }
        })
    }

    val parentId: TaskId? get() = selected?.id

    init {
        isOpaque = false
        add(field, BorderLayout.CENTER)
        choose(selected)
    }

    private fun choose(task: Task?) {
        selected = task
        field.text = task?.title.orEmpty()
        field.caretPosition = 0
        field.toolTipText = task?.title
        field.setExtensions(
            listOfNotNull(
                task?.let { StateIcon(StateIcons.of(config.stateOrDefault(it.stateId), config.states)) },
                ExtendableTextComponent.Extension.create(
                    AllIcons.General.ArrowDown,
                    TasklaneBundle.message("dialog.task.parent.choose"),
                ) { open() },
                task?.let {
                    ExtendableTextComponent.Extension.create(
                        AllIcons.Actions.Close,
                        AllIcons.Actions.CloseHovered,
                        TasklaneBundle.message("dialog.task.parent.clear"),
                    ) { choose(null) }
                },
            ),
        )
    }

    private fun open() {
        if (popup?.isVisible == true) return
        val picker = TaskCardPicker(
            project, repo, config, selected, exclude,
            onChosen = { task ->
                choose(task)
                popup?.closeOk(null)
            },
        )
        picker.border = JBUI.Borders.empty(PADDING)
        picker.preferredSize = Dimension(maxOf(width, picker.preferredSize.width), picker.preferredSize.height)
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(picker, picker.focusTarget)
            .setRequestFocus(true)
            .setResizable(true)
            .setMinSize(JBUI.size(MIN_WIDTH, MIN_HEIGHT))
            .createPopup()
            .also { it.showUnderneathOf(field) }
    }

    private class StateIcon(private val icon: Icon) : ExtendableTextComponent.Extension {
        override fun getIcon(hovered: Boolean): Icon = icon
        override fun isIconBeforeText(): Boolean = true
    }

    private companion object {
        const val PADDING = 8
        const val MIN_WIDTH = 300
        const val MIN_HEIGHT = 240
    }
}
