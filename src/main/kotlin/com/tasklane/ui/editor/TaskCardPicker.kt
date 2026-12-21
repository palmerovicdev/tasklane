package com.tasklane.ui.editor

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.tree.TreeUtil
import com.tasklane.TasklaneBundle
import com.tasklane.domain.model.GroupKey
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.ui.toolwindow.GroupNode
import com.tasklane.ui.toolwindow.SubtaskGuides
import com.tasklane.ui.toolwindow.TaskNode
import com.tasklane.ui.toolwindow.TaskTreeModel
import com.tasklane.ui.toolwindow.TaskTreeRenderer
import com.tasklane.ui.toolwindow.rowAtHeight
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Rectangle
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.ScrollPaneConstants
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.plaf.TreeUI
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

/**
 * Chooses **one** task from the same cards as the list: priority headers, stripe, badges and
 * subtasks in their place. Here the checkbox says which one is chosen, not whether it is done.
 *
 * A click anywhere on a card chooses it; on its subtask counter, or on a header, folds it. From
 * the search field, the arrows move through the cards and `Enter` takes the current one.
 *
 * [onChosen] runs on every choice; [onAccept], when the gesture also means "and that is all": a
 * double click or `Enter`.
 */
internal class TaskCardPicker(
    private val project: Project,
    private val repo: RepoKey,
    private val config: TasklaneConfig,
    initial: Task?,
    private val exclude: Set<TaskId>,
    private val onChosen: (Task) -> Unit = {},
    private val onAccept: (Task) -> Unit = {},
) : JPanel(BorderLayout(0, JBUI.scale(GAP))) {

    var chosen: Task? = initial
        private set

    private val root = DefaultMutableTreeNode()

    private val renderer = TaskTreeRenderer().apply {
        this.config = this@TaskCardPicker.config
        activeRepo = repo
        picking = true
    }

    private val tree = object : Tree(TaskTreeModel(root)) {
        private var measuredWidth = -1

        // Cards wrap to the visible width, as in the list: never a horizontal scroll bar.
        override fun getScrollableTracksViewportWidth(): Boolean = true

        // The platform refuses to fold top-level nodes of a tree without handles. See TasklanePanel.
        override fun collapsePath(path: TreePath) = setExpandedState(path, false)

        override fun setBounds(x: Int, y: Int, width: Int, height: Int) {
            super.setBounds(x, y, width, height)
            if (width == measuredWidth) return
            measuredWidth = width
            TreeUtil.invalidateCacheAndRepaint(ui as TreeUI)
        }

        override fun paint(g: Graphics) {
            super.paint(g)
            SubtaskGuides.paint(g, this)
        }
    }

    private val search = SearchTextField(false)
    private val completed = JBCheckBox(TasklaneBundle.message("picker.completed"))
    private val hint = JBLabel(TasklaneBundle.message("picker.more", ParentCandidates.LIMIT)).apply {
        foreground = UIUtil.getContextHelpForeground()
        font = JBUI.Fonts.smallFont()
        isVisible = false
    }

    /** Typing does not query on every key. */
    private val delay = Timer(DELAY_MS) { load() }.apply { isRepeats = false }

    /** Only the last request may paint: an older one can finish later. */
    private var request = 0

    val focusTarget: JComponent get() = search.textEditor

    init {
        isOpaque = false
        search.textEditor.emptyText.text = TasklaneBundle.message("picker.search")
        search.textEditor.accessibleContext.accessibleName = TasklaneBundle.message("picker.search")
        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = delay.restart()
        })
        search.textEditor.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                when (e.keyCode) {
                    KeyEvent.VK_DOWN -> move(1)
                    KeyEvent.VK_UP -> move(-1)
                    KeyEvent.VK_ENTER -> accept()
                    else -> return
                }
                e.consume()
            }
        })
        completed.isOpaque = false
        completed.addActionListener { load() }

        tree.cellRenderer = renderer
        tree.isRootVisible = false
        tree.showsRootHandles = false
        tree.rowHeight = 0
        tree.toggleClickCount = 0
        tree.setExpandableItemsEnabled(false)
        tree.selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        tree.accessibleContext.accessibleName = TasklaneBundle.message("a11y.tree")
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.button == MouseEvent.BUTTON1 && !e.isPopupTrigger) click(e)
            }
        })
        tree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                when (e.keyCode) {
                    KeyEvent.VK_ENTER -> accept()
                    KeyEvent.VK_SPACE -> current()?.let(::choose)
                    else -> return
                }
                e.consume()
            }
        })

        add(search, BorderLayout.NORTH)
        add(
            ScrollPaneFactory.createScrollPane(tree).apply {
                horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            },
            BorderLayout.CENTER,
        )
        add(
            JPanel(BorderLayout(JBUI.scale(GAP), 0)).apply {
                isOpaque = false
                add(completed, BorderLayout.WEST)
                add(hint, BorderLayout.EAST)
            },
            BorderLayout.SOUTH,
        )
        preferredSize = Dimension(JBUI.scale(WIDTH), JBUI.scale(HEIGHT))
        load()
    }

    override fun removeNotify() {
        delay.stop()
        super.removeNotify()
    }

    // ------------------------------------------------------------------ loading

    private fun load() {
        delay.stop()
        val mine = ++request
        val text = search.text.trim()
        val done = completed.isSelected
        tree.emptyText.text = TasklaneBundle.message("picker.loading")
        ApplicationManager.getApplication().executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            val found = ParentCandidates.load(project, repo, config, text, done, exclude)
            // Any modality: it is always shown over a dialog, and it only touches its own tree.
            ApplicationManager.getApplication().invokeLater({ if (mine == request) show(found, text) }, ModalityState.any())
        }
    }

    private fun show(found: Candidates, text: String) {
        root.removeAllChildren()
        for (group in found.groups) {
            val header = GroupNode(GroupKey.OfPriority(group.priority), group.cards.size)
            group.cards.forEach { header.add(node(it)) }
            root.add(header)
        }
        (tree.model as TaskTreeModel).reload()
        var row = 0
        while (row < tree.rowCount) tree.expandRow(row++)
        hint.isVisible = found.more
        tree.emptyText.text = TasklaneBundle.message(if (text.isEmpty()) "picker.empty" else "picker.nothing")
        val at = cards().firstOrNull { it.task.id == chosen?.id } ?: cards().firstOrNull().takeIf { text.isNotEmpty() }
        at?.let(::highlight)
    }

    private fun node(card: Candidate): TaskNode =
        TaskNode(card.task, card.task.id == chosen?.id, card.progress).apply { card.children.forEach { add(node(it)) } }

    // ------------------------------------------------------------------ gestures

    private fun click(e: MouseEvent) {
        val row = rowAtHeight(tree, e.y).takeIf { it >= 0 } ?: return
        val path = tree.getPathForRow(row) ?: return
        val node = path.lastPathComponent
        val counter = renderer.hotspotAt(tree, e.point) as? TaskTreeRenderer.Hotspot.Subtasks
        when {
            // The second click of a double one would undo the first.
            counter != null || node is GroupNode -> if (e.clickCount == 1) toggle(counter?.path ?: path)
            node is TaskNode -> {
                highlight(node)
                if (e.clickCount == 1) choose(node.task) else accept()
            }
        }
    }

    private fun toggle(path: TreePath) = if (tree.isExpanded(path)) tree.collapsePath(path) else tree.expandPath(path)

    /** To the next card, skipping the headers. */
    private fun move(step: Int) {
        val last = tree.rowCount - 1
        var row = (tree.selectionRows?.firstOrNull() ?: -1) + step
        while (row in 0..last) {
            (tree.getPathForRow(row).lastPathComponent as? TaskNode)?.let { return highlight(it) }
            row += step
        }
    }

    private fun highlight(node: TaskNode) {
        val path = TreePath(node.path)
        tree.selectionPath = path
        // Only vertically: a card starts to the right of its indentation.
        tree.getPathBounds(path)?.let { tree.scrollRectToVisible(Rectangle(0, it.y, 1, it.height)) }
    }

    private fun current(): Task? = (tree.selectionPath?.lastPathComponent as? TaskNode)?.task

    private fun choose(task: Task) {
        chosen = task
        cards().forEach { it.isChecked = it.task.id == task.id }
        tree.repaint()
        onChosen(task)
    }

    private fun accept() {
        val task = current() ?: return
        choose(task)
        onAccept(task)
    }

    /** In the order they are read. */
    private fun cards(): Sequence<TaskNode> =
        root.preorderEnumeration().asSequence().filterIsInstance<TaskNode>()

    private companion object {
        const val GAP = 6
        const val WIDTH = 440
        const val HEIGHT = 420
        const val DELAY_MS = 150
    }
}
