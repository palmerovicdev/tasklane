package com.tasklane.ui.editor

import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.PlainPrefixMatcher
import com.intellij.codeInsight.lookup.CharFilter
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.util.textCompletion.TextCompletionProvider
import com.intellij.util.textCompletion.TextFieldWithCompletion
import com.tasklane.TasklaneBundle
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.query.QueryParser
import com.tasklane.search.SearchScope
import com.tasklane.service.SearchService
import com.tasklane.service.TaskService
import java.awt.BorderLayout
import javax.swing.JButton
import javax.swing.JPanel

/** A task is selected explicitly: typed text alone never silently becomes a parent. */
internal class ParentTaskField(project: Project, repo: RepoKey, initial: TaskId?, exclude: TaskId?) : JPanel(BorderLayout()) {
    @Volatile private var selected: Task? = initial?.let { TaskService.getInstance(project).task(it) }

    private val completion = object : TextCompletionProvider {
        override fun getAdvertisement(): String? = null
        override fun getPrefix(text: String, offset: Int): String = text.substring(0, offset)
        override fun applyPrefixMatcher(result: CompletionResultSet, prefix: String): CompletionResultSet =
            result.withPrefixMatcher(PlainPrefixMatcher(prefix, false))
        override fun acceptChar(c: Char): CharFilter.Result = CharFilter.Result.ADD_TO_PREFIX

        override fun fillCompletionVariants(parameters: CompletionParameters, prefix: String, result: CompletionResultSet) {
            if (prefix.isBlank()) return
            val found = SearchService.getInstance(project).find(QueryParser.parse(prefix), SearchScope.Repo(repo))
            for (task in found.asSequence().filter { !it.isNote && it.id != exclude }.take(50)) {
                result.addElement(LookupElementBuilder.create(task, task.title).withInsertHandler { context, _ ->
                    context.laterRunnable = Runnable { choose(task) }
                })
            }
        }
    }

    private val editor = TextFieldWithCompletion(project, completion, selected?.title.orEmpty(), true, true, false).apply {
        setPlaceholder(TasklaneBundle.message("dialog.task.parent.hint"))
        addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (text != selected?.title) selected = null
            }
        })
    }

    init {
        add(editor, BorderLayout.CENTER)
        add(JButton(TasklaneBundle.message("dialog.task.parent.clear")).apply {
            addActionListener { selected = null; editor.text = "" }
        }, BorderLayout.EAST)
    }

    val parentId: TaskId? get() = selected?.id

    fun validateSelection(): ValidationInfo? =
        if (editor.text.isNotBlank() && selected == null) {
            ValidationInfo(TasklaneBundle.message("dialog.task.parent.select"), editor)
        } else null

    private fun choose(task: Task) {
        if (ApplicationManager.getApplication().isDispatchThread) {
            editor.text = task.title
            selected = task
        }
    }
}
