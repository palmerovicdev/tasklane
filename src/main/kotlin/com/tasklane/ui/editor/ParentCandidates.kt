package com.tasklane.ui.editor

import com.intellij.openapi.project.Project
import com.tasklane.domain.model.PriorityId
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.domain.query.QueryParser
import com.tasklane.paging.ChildProgress
import com.tasklane.search.SearchScope
import com.tasklane.service.SearchService
import com.tasklane.service.TaskService
import java.time.Instant

/** A card of [TaskCardPicker] and the subtasks shown under it. */
internal class Candidate(val task: Task, val progress: ChildProgress? = null, val children: List<Candidate> = emptyList())

/** The cards under one priority header. */
internal class CandidateGroup(val priority: PriorityId, val cards: List<Candidate>)

/** [more]: there were too many to show them all. */
internal class Candidates(val groups: List<CandidateGroup>, val more: Boolean)

/** Which tasks may be the parent of others, laid out as the list shows them. */
internal object ParentCandidates {

    /** Enough to scroll through; past it, typing is faster. */
    const val LIMIT = 200

    /**
     * With nothing typed, the list itself: each task with its subtasks inside. Typing searches as
     * the window does, and matches come flat, because what is looked for may be at any depth.
     *
     * [exclude] are the tasks being moved: they and everything below them would make a cycle.
     * Blocking: call it off the EDT.
     */
    fun load(
        project: Project,
        repo: RepoKey,
        config: TasklaneConfig,
        text: String,
        completed: Boolean,
        exclude: Set<TaskId>,
    ): Candidates {
        val service = TaskService.getInstance(project)
        val states = config.states.filter { completed || !it.terminal }.mapTo(HashSet()) { it.id }
        if (text.isNotBlank()) {
            val found = SearchService.getInstance(project).find(QueryParser.parse(text), SearchScope.Repo(repo)).asSequence()
                .filter { !it.isNote && config.stateOrDefault(it.stateId).id in states }
                .filter { task -> exclude.isEmpty() || service.taskPath(task.id).none { it in exclude } }
                .take(LIMIT + 1)
                .toList()
            return Candidates(grouped(config, found.take(LIMIT).map { Candidate(it) }), found.size > LIMIT)
        }
        val now = Instant.now()
        var more = false
        val roots = config.states.filter { it.id in states }.flatMap { state ->
            val (tasks, total) = service.listed(repo, state.id, LIMIT, now)
            if (total > tasks.size) more = true
            tasks
        }
        val shown = roots.take(LIMIT)
        val below = service.descendants(shown.map { it.id }, openOnly = false)
        return Candidates(grouped(config, tree(config, shown, below, completed, exclude)), more || roots.size > LIMIT)
    }

    /**
     * Hangs [below] from [roots]. Leaving a task out leaves out its whole branch.
     *
     * A subtask in another state is also a root, of its own state's list: here all the states come
     * together, so it keeps only its place inside the parent.
     */
    fun tree(
        config: TasklaneConfig,
        roots: List<Task>,
        below: List<Task>,
        completed: Boolean,
        exclude: Set<TaskId>,
    ): List<Candidate> {
        val children = below.groupBy { it.parentId }
        fun done(task: Task) = config.stateOrDefault(task.stateId).terminal
        fun card(task: Task): Candidate {
            val all = children[task.id].orEmpty()
            val shown = all.filter { (completed || !done(it)) && it.id !in exclude }.map(::card)
            // Without rows to open there is nothing to fold, and the counter would do nothing.
            return Candidate(task, if (shown.isEmpty()) null else ChildProgress(all.count(::done), all.size), shown)
        }
        val cards = roots.filter { it.id !in exclude }.map(::card)
        val nested = HashSet<TaskId>()
        fun collect(card: Candidate): Unit = card.children.forEach { if (nested.add(it.task.id)) collect(it) }
        cards.forEach(::collect)
        return cards.filter { it.task.id !in nested }
    }

    private fun grouped(config: TasklaneConfig, cards: List<Candidate>): List<CandidateGroup> {
        val byPriority = cards.groupBy { config.priorityOrDefault(it.task.priorityId).id }
        return config.priorities.sortedByDescending { it.order }
            .mapNotNull { priority -> byPriority[priority.id]?.let { CandidateGroup(priority.id, it) } }
    }
}
