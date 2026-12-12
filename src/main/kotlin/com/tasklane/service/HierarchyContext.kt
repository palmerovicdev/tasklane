package com.tasklane.service

import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskFilter
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.query.TaskQuery
import java.time.Instant

/** Adds only the ancestors needed to display matched tasks in their hierarchy. */
internal object HierarchyContext {
    fun overdue(tasks: List<Task>, lookup: (Collection<TaskId>) -> List<Task>): Pair<SearchResults, Set<TaskId>> =
        withAncestors(SearchResults("", TaskQuery.EMPTY, tasks.associate { it.id to 0 }, tasks), lookup)

    fun filtered(
        found: SearchResults,
        filter: TaskFilter,
        now: Instant,
        lookup: (Collection<TaskId>) -> List<Task>,
    ): Pair<SearchResults, Set<TaskId>> {
        val matched = found.tasks.filter { filter.accepts(it, now) }
        val ids = matched.mapTo(HashSet()) { it.id }
        return withAncestors(found.copy(matches = found.matches.orEmpty().filterKeys { it in ids }, tasks = matched), lookup)
    }

    private fun withAncestors(
        found: SearchResults,
        lookup: (Collection<TaskId>) -> List<Task>,
    ): Pair<SearchResults, Set<TaskId>> {
        val tasks = found.tasks.associateByTo(LinkedHashMap()) { it.id }
        val scores = found.matches.orEmpty().toMutableMap()
        var pending = tasks.values.mapNotNull { it.parentId }.filterNot { it in tasks }.toSet()
        val visited = tasks.keys.toMutableSet()
        while (pending.isNotEmpty()) {
            visited += pending
            val parents = lookup(pending)
            for (parent in parents) {
                tasks[parent.id] = parent
                scores.putIfAbsent(parent.id, 0)
            }
            pending = parents.mapNotNull { it.parentId }.filterNot { it in visited }.toSet()
        }
        val open = tasks.values.mapNotNullTo(HashSet()) { it.parentId?.takeIf(tasks::containsKey) }
        return found.copy(matches = scores, tasks = tasks.values.toList()) to open
    }
}
