package com.tasklane.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/** The menu of a card as `plugin.xml` declares it: a missing icon leaves its row out of line. */
class ContextMenuTest {
    private val declared: Map<String, Element> = run {
        val file = checkNotNull(javaClass.getResourceAsStream("/META-INF/plugin.xml"))
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("*")
        (0 until nodes.length).map { nodes.item(it) as Element }
            .filter { it.tagName in setOf("action", "group") && it.hasAttribute("id") }
            .associateBy { it.getAttribute("id") }
    }

    private fun children(id: String): List<Element> {
        val nodes = declared.getValue(id).childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    private fun entries(id: String): List<String> = children(id).mapNotNull {
        when (it.tagName) {
            "reference" -> it.getAttribute("ref")
            "action", "group" -> it.getAttribute("id")
            else -> null
        }
    }

    @Test
    fun `every entry has an icon, submenus included`() {
        fun check(id: String) {
            for (entry in entries(id)) {
                // A toggle: its check mark goes where the icon would.
                if (entry == "Tasklane.ExportMarkdown") continue
                val icon = declared.getValue(entry).getAttribute("icon")
                assertTrue("$entry has no icon", icon.isNotEmpty())
                if (icon.startsWith("/")) {
                    assertNotNull(icon, javaClass.getResource(icon))
                    assertNotNull("$icon in dark", javaClass.getResource(icon.replace(".svg", "_dark.svg")))
                }
                check(entry)
            }
        }
        check("Tasklane.ContextMenu")
        check("Tasklane.NotesContextMenu")
    }

    @Test
    fun `everything about subtasks is in its own submenu`() {
        assertEquals(listOf("Tasklane.AddSubtask", "Tasklane.NestTask", "Tasklane.DetachSubtask"), entries("Tasklane.Subtasks"))
        assertTrue("Tasklane.Subtasks" in entries("Tasklane.ContextMenu"))
        assertTrue(entries("Tasklane.ContextMenu").none { it in entries("Tasklane.Subtasks") })
    }
}
