package com.tasklane.ui.toolwindow

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.Graphics
import javax.swing.JTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath

/**
 * The lines that tie each subtask to its parent.
 *
 * Indentation alone does not say it: a subtask is a card like any other, and with a few open
 * branches the step is a handful of pixels between two rounded backgrounds. The tree paints no
 * handles of its own, so the guides are drawn on top of the rows, in the gap the indentation
 * leaves, and take no width from the card.
 */
internal object SubtaskGuides {

    /** One stroke: vertical when [x1] == [x2]. */
    data class Line(val x1: Int, val y1: Int, val x2: Int, val y2: Int)

    fun paint(g: Graphics, tree: JTree) {
        val clip = g.clipBounds ?: tree.visibleRect
        val first = tree.getClosestRowForLocation(0, clip.y)
        val last = tree.getClosestRowForLocation(0, clip.y + clip.height)
        if (first < 0) return
        g.color = COLOR
        for (row in first..last) {
            for (line in linesOf(tree, row)) g.drawLine(line.x1, line.y1, line.x2, line.y2)
        }
    }

    /** The strokes that cross [row]: its own elbow, and the trunks of the branches that go on below it. */
    fun linesOf(tree: JTree, row: Int): List<Line> {
        val bounds = tree.getRowBounds(row) ?: return emptyList()
        var node = tree.getPathForRow(row)?.lastPathComponent as? DefaultMutableTreeNode ?: return emptyList()
        val out = ArrayList<Line>()
        val bottom = bounds.y + bounds.height
        var right = bounds.x
        var own = true
        while (true) {
            val parent = node.parent as? TaskNode ?: return out
            val left = tree.getPathBounds(TreePath(parent.path))?.x ?: return out
            val x = (left + right) / 2
            val goesOn = node.nextSibling != null
            if (own) {
                val middle = bounds.y + bounds.height / 2
                out += Line(x, bounds.y, x, if (goesOn) bottom else middle)
                out += Line(x, middle, right - JBUI.scale(1), middle)
            } else if (goesOn) {
                out += Line(x, bounds.y, x, bottom)
            }
            own = false
            right = left
            node = parent
        }
    }

    private val COLOR = JBColor.namedColor("Tasklane.subtaskGuide", JBColor(0xC9CCD6, 0x4E5157))
}
