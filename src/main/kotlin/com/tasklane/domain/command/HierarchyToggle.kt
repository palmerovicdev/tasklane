package com.tasklane.domain.command

import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId

/** Which tasks of a selection the checkbox really flips. */
internal object HierarchyToggle {

    /**
     * [tasks] without repetitions —under *Group By Tag* the same task has a row per tag, and
     * flipping it twice leaves it as it was— and without the closed ones that hang from a task
     * being closed: reopening them would leave an open subtask under a closed parent, which the
     * store refuses, and the whole selection with it.
     *
     * [path] goes from the root down to the task, itself included.
     */
    fun of(tasks: List<Task>, isTerminal: (Task) -> Boolean, path: (TaskId) -> List<TaskId>): List<Task> {
        val unique = tasks.distinctBy { it.id }
        val closing = unique.filterNot(isTerminal).mapTo(HashSet()) { it.id }
        if (closing.isEmpty()) return unique
        return unique.filter { task -> !isTerminal(task) || path(task.id).none { it in closing } }
    }
}
