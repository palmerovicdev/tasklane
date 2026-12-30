package com.tasklane.domain.command

import com.tasklane.domain.model.CodeAnchor
import com.tasklane.domain.model.PriorityId
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.TaskId
import java.time.Instant
import java.util.Optional

/**
 * Lo que el diálogo de una tarea enseña en un momento dado, todo junto. Con cómo estaba al
 * abrirse y cómo quedó al aceptar sale **qué tocó el usuario**, que es lo único que se guarda.
 */
data class TaskFields(
    val body: String,
    val stateId: StateId,
    val priorityId: PriorityId,
    val tags: List<String>,
    val dueDate: Instant?,
    val anchors: List<CodeAnchor>,
    val parentId: TaskId?,
) {
    /**
     * Guardar en la tarea [id] lo que cambió desde [opened].
     *
     * Mandarlo todo devolvía a como estaba al abrir lo que alguien —un agente, otro programa con
     * la misma base— hubiera cambiado con el diálogo delante. Se compara con lo que **el diálogo
     * enseñaba** y no con la tarea: es la única forma de saber qué movió la persona. Si el mismo
     * campo cambió en los dos sitios gana el del diálogo, que es lo que se acaba de escribir.
     */
    fun changesSince(opened: TaskFields, repo: RepoKey, id: TaskId): TaskCommand.UpdateTask = TaskCommand.UpdateTask(
        repo = repo,
        id = id,
        body = body.takeIf { it != opened.body },
        stateId = stateId.takeIf { it != opened.stateId },
        priorityId = priorityId.takeIf { it != opened.priorityId },
        tags = tags.takeIf { it != opened.tags },
        dueDate = if (dueDate == opened.dueDate) null else Optional.ofNullable(dueDate),
        anchors = anchors.takeIf { it != opened.anchors },
        parentId = if (parentId == opened.parentId) null else Optional.ofNullable(parentId),
    )

    /** Una tarea nueva con todo esto: para no perder lo escrito si la que se editaba ya no está. */
    fun create(repo: RepoKey): TaskCommand.Create =
        TaskCommand.Create(repo, body, stateId, priorityId, tags, dueDate, anchors, parentId = parentId)
}
