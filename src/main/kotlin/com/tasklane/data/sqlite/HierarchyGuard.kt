package com.tasklane.data.sqlite

import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig

/** Checks changed relationships against the committed candidate inside its write transaction. */
internal class HierarchyViolation(message: String) : IllegalArgumentException(message)

internal class HierarchyGuard(private val sql: Sql) {
    fun validate(ids: Collection<TaskId>) {
        val candidates = LinkedHashSet<TaskId>()
        for (chunk in ids.distinct().chunked(Sql.MAX_VARIABLES / 2)) {
            if (chunk.isEmpty()) continue
            val params = chunk.map { it.value as Any }.toTypedArray()
            val placeholders = Sql.placeholders(chunk.size)
            val related = sql.rows(
                "SELECT id FROM task WHERE id IN ($placeholders) AND parent_id <> '' " +
                    "UNION SELECT parent_id FROM task WHERE parent_id IN ($placeholders)",
                *params, *params,
            ) { it.getString(0).orEmpty() }
            related.mapTo(candidates, ::TaskId)
        }
        for (id in candidates) {
            val task = sql.first(
                "SELECT repo, state, state_terminal, parent_id FROM task WHERE id = ?",
                id.value,
            ) { row ->
                Record(row.getString(0).orEmpty(), row.getString(1).orEmpty(), row.getInt(2) != 0, row.getString(3).orEmpty())
            } ?: continue

            if (task.parentId.isNotEmpty()) {
                val parent = sql.first(
                    "SELECT repo, state, state_terminal, parent_id FROM task WHERE id = ?",
                    task.parentId,
                ) { row ->
                    Record(row.getString(0).orEmpty(), row.getString(1).orEmpty(), row.getInt(2) != 0, row.getString(3).orEmpty())
                }
                if (parent == null) throw HierarchyViolation("The parent task does not exist.")
                if (parent.repo != task.repo) throw HierarchyViolation("Parent and child must belong to the same repository.")
                if (task.state == TasklaneConfig.NOTE.value || parent.state == TasklaneConfig.NOTE.value) {
                    throw HierarchyViolation("Notes cannot belong to a task hierarchy.")
                }
                if (parent.terminal && !task.terminal) {
                    throw HierarchyViolation("Reopen the parent task before reopening its child.")
                }
                val cycle = sql.count(
                    """WITH RECURSIVE ancestors(id, parent_id) AS (
                        SELECT id, parent_id FROM task WHERE id = ?
                        UNION
                        SELECT p.id, p.parent_id FROM task p JOIN ancestors a ON p.id = a.parent_id
                        WHERE a.parent_id <> ''
                    ) SELECT count(*) FROM ancestors WHERE id = ?""".trimIndent(),
                    task.parentId,
                    id.value,
                )
                if (cycle != 0) throw HierarchyViolation("A task cannot be its own ancestor.")
            }
            if (task.terminal) {
                val open = sql.count("SELECT count(*) FROM task WHERE parent_id = ? AND state_terminal = 0", id.value)
                if (open != 0) throw HierarchyViolation("Complete all child tasks before completing their parent.")
            }
        }
    }

    /** Bulk state changes do not expose individual IDs, so inspect linked rows in SQL. */
    fun validateStates() {
        val invalid = sql.first(
            """SELECT child.id FROM task child JOIN task parent ON parent.id = child.parent_id
                WHERE child.parent_id > '' AND child.state_terminal = 0 AND parent.state_terminal = 1
                LIMIT 1""".trimIndent(),
        ) { it.getString(0).orEmpty() }
        if (invalid != null) throw HierarchyViolation("Complete all child tasks before completing their parent.")
    }

    private data class Record(val repo: String, val state: String, val terminal: Boolean, val parentId: String)
}
