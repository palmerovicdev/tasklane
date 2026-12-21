package com.tasklane.ui.editor

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.PlainPrefixMatcher
import com.intellij.codeInsight.lookup.CharFilter
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.ui.popup.IconButton
import com.intellij.ui.InplaceButton
import com.intellij.util.textCompletion.TextCompletionProvider
import com.intellij.util.textCompletion.TextFieldWithCompletion
import com.intellij.util.ui.JBUI
import com.tasklane.TasklaneBundle
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.domain.query.QueryParser
import com.tasklane.search.SearchScope
import com.tasklane.service.SearchService
import com.tasklane.service.TaskService
import com.tasklane.ui.common.StateIcons
import java.awt.BorderLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Instant
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Picks the parent of a task. A task is selected explicitly: typed text alone never silently
 * becomes a parent.
 *
 * Clicking the empty field lists the open tasks of the repository, as the tags field does, so
 * the usual parent is one click away without remembering its title. [exclude] are the tasks
 * being moved: neither they nor anything below them is offered, which would be a cycle.
 */
internal class ParentTaskField(
    private val project: Project,
    private val repo: RepoKey,
    private val config: TasklaneConfig,
    initial: TaskId?,
    private val exclude: Set<TaskId>,
) : JPanel(BorderLayout(JBUI.scale(GAP), 0)) {

    private val service = TaskService.getInstance(project)

    @Volatile private var selected: Task? = initial?.let(service::task)

    /** Built here because completion runs on a background thread and [StateIcons] caches without a lock. */
    private val icons = config.states.associate { it.id to StateIcons.of(it, config.states) }

    private val completion = object : TextCompletionProvider {
        override fun getAdvertisement(): String? = null
        override fun getPrefix(text: String, offset: Int): String = text.substring(0, offset)
        override fun applyPrefixMatcher(result: CompletionResultSet, prefix: String): CompletionResultSet =
            result.withPrefixMatcher(PlainPrefixMatcher(prefix, false))
        override fun acceptChar(c: Char): CharFilter.Result = CharFilter.Result.ADD_TO_PREFIX

        override fun fillCompletionVariants(parameters: CompletionParameters, prefix: String, result: CompletionResultSet) {
            candidates(prefix)
                .filter { !it.isNote && it.title.isNotBlank() && !isBelowExcluded(it) }
                .take(MAX_SUGGESTIONS)
                .forEach { task ->
                    val state = config.stateOrDefault(task.stateId)
                    result.addElement(
                        LookupElementBuilder.create(task, task.title)
                            .withPresentableText(StringUtil.shortenTextWithEllipsis(task.title, MAX_TITLE, 0))
                            .withIcon(icons[state.id])
                            .withTypeText(state.name, true)
                            .withStrikeoutness(state.terminal)
                            .withInsertHandler { context, _ -> context.laterRunnable = Runnable { choose(task) } },
                    )
                }
        }
    }

    private val editor = TextFieldWithCompletion(project, completion, selected?.title.orEmpty(), true, true, false).apply {
        setPlaceholder(TasklaneBundle.message("dialog.task.parent.hint"))
        addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (text != selected?.title) selected = null
                clear.isVisible = text.isNotEmpty()
            }
        })
        addSettingsProvider { created ->
            created.contentComponent.addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) = suggest()
            })
        }
    }

    private val clear: InplaceButton by lazy {
        InplaceButton(
            IconButton(TasklaneBundle.message("dialog.task.parent.clear"), AllIcons.Actions.Close, AllIcons.Actions.CloseHovered),
        ) {
            editor.text = ""
            editor.requestFocusInWindow()
        }
    }

    /** What a dialog that only has this field focuses when it opens. */
    val focusTarget: JComponent get() = editor

    val parentId: TaskId? get() = selected?.id

    init {
        isOpaque = false
        clear.isVisible = selected != null
        add(editor, BorderLayout.CENTER)
        add(clear, BorderLayout.EAST)
    }

    fun validateSelection(required: Boolean = false): ValidationInfo? =
        if (selected == null && (required || editor.text.isNotBlank())) {
            ValidationInfo(TasklaneBundle.message("dialog.task.parent.select"), editor)
        } else null

    /** Typing searches; with nothing typed, the open tasks in the order of the list. */
    private fun candidates(prefix: String): Sequence<Task> =
        if (prefix.isNotBlank()) {
            SearchService.getInstance(project).find(QueryParser.parse(prefix), SearchScope.Repo(repo)).asSequence()
        } else {
            val now = Instant.now()
            config.states.asSequence().filterNot { it.terminal }
                .flatMap { service.listed(repo, it.id, MAX_SUGGESTIONS, now).first }
        }

    private fun isBelowExcluded(task: Task): Boolean =
        exclude.isNotEmpty() && (task.id in exclude || service.taskPath(task.id).any { it in exclude })

    /** Only for a click on the empty field: with a task already chosen, a click places the caret. */
    private fun suggest() {
        val created = editor.editor ?: return
        if (editor.text.isNotEmpty() || LookupManager.getActiveLookup(created) != null) return
        AutoPopupController.getInstance(project).scheduleAutoPopup(created)
    }

    private fun choose(task: Task) {
        // The document listener forgets the selection when the text changes, so it goes last.
        editor.text = task.title
        selected = task
    }

    private companion object {
        const val GAP = 4
        const val MAX_SUGGESTIONS = 50
        const val MAX_TITLE = 70
    }
}
