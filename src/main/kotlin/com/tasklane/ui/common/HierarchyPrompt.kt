package com.tasklane.ui.common

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.text.StringUtil
import com.tasklane.TasklaneBundle
import com.tasklane.domain.command.RepoScoped
import com.tasklane.domain.command.TaskCommand
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.service.TaskService

/**
 * The questions a parent and its subtasks raise, asked **before** writing.
 *
 * The store refuses to close a parent with open subtasks, or to leave an open subtask under a
 * closed parent. Letting it refuse answers a click with a warning in a corner and, coming from a
 * dialog, loses what was typed. So whoever is about to break the rule asks here first, and gets
 * the extra commands that keep it, to be applied in the **same** batch: one `⌘Z` undoes it all.
 *
 * Every function returns `null` when the user backs out, and an empty list when there was
 * nothing to ask.
 */
internal object HierarchyPrompt {

    /**
     * [ids] are about to be closed: their open subtasks have to close with them, in [target], or
     * wherever the checkbox sends them when it is `null`.
     */
    fun closing(project: Project, ids: Set<TaskId>, target: StateId? = null): List<RepoScoped>? {
        if (ids.isEmpty()) return emptyList()
        val open = TaskService.getInstance(project).descendants(ids, openOnly = true).filter { it.id !in ids }
        if (open.isEmpty()) return emptyList()
        val go = MessageDialogBuilder.yesNo(
            TasklaneBundle.message("hierarchy.close.title"),
            open.singleOrNull()?.let { TasklaneBundle.message("hierarchy.close.one", name(it)) }
                ?: TasklaneBundle.message("hierarchy.close.many", open.size),
        ).yesText(TasklaneBundle.message("hierarchy.close.confirm")).noText(Messages.getCancelButton()).ask(project)
        if (!go) return null
        return open.map {
            if (target == null) TaskCommand.ToggleComplete(it.repo, it.id) else TaskCommand.ChangeState(it.repo, it.id, target)
        }
    }

    /**
     * Something is about to be open under [parents]: the closed ones, and whatever is closed
     * above them, have to reopen. [except] are the tasks that the caller already reopens.
     */
    fun opening(project: Project, parents: Set<TaskId>, except: Set<TaskId> = emptySet()): List<RepoScoped>? {
        if (parents.isEmpty()) return emptyList()
        val closed = TaskService.getInstance(project).closedLineage(parents).filter { it.id !in except }
        if (closed.isEmpty()) return emptyList()
        val go = MessageDialogBuilder.yesNo(
            TasklaneBundle.message("hierarchy.reopen.title"),
            closed.singleOrNull()?.let { TasklaneBundle.message("hierarchy.reopen.one", name(it)) }
                ?: TasklaneBundle.message("hierarchy.reopen.many", closed.size),
        ).yesText(TasklaneBundle.message("hierarchy.reopen.confirm")).noText(Messages.getCancelButton()).ask(project)
        return if (go) closed.map { TaskCommand.ToggleComplete(it.repo, it.id) } else null
    }

    /**
     * What to delete when [tasks] leave subtasks behind: the same tasks, which keeps the subtasks
     * as top-level ones, or the whole branch. Keeping is the default button: it loses nothing.
     */
    fun deleting(project: Project, tasks: List<Task>): List<Task>? {
        val ids = tasks.mapTo(HashSet()) { it.id }
        val below = TaskService.getInstance(project).descendants(ids, openOnly = false).filter { it.id !in ids }
        if (below.isEmpty()) return tasks
        val answer = Messages.showYesNoCancelDialog(
            project,
            below.singleOrNull()?.let { TasklaneBundle.message("hierarchy.delete.one", name(it)) }
                ?: TasklaneBundle.message("hierarchy.delete.many", below.size),
            TasklaneBundle.message("hierarchy.delete.title"),
            TasklaneBundle.message("hierarchy.delete.keep"),
            TasklaneBundle.message("hierarchy.delete.all"),
            Messages.getCancelButton(),
            Messages.getQuestionIcon(),
        )
        return when (answer) {
            Messages.YES -> tasks
            Messages.NO -> tasks + below
            else -> null
        }
    }

    /** A title as it fits in a question; escaped, because these messages may be rendered as HTML. */
    private fun name(task: Task): String =
        StringUtil.escapeXmlEntities(StringUtil.shortenTextWithEllipsis(task.title, MAX_NAME, 0))

    private const val MAX_NAME = 60
}
