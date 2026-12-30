package com.tasklane.ui.toolwindow

import com.intellij.openapi.application.ApplicationManager
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.awt.RelativePoint
import com.tasklane.TasklaneBundle
import com.tasklane.code.CodeAnchors
import com.tasklane.domain.model.AttachmentId
import com.tasklane.domain.model.CodeAnchor
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.query.TagToggle
import com.tasklane.domain.text.TaskCopyText
import com.tasklane.domain.command.TaskCommand
import com.tasklane.service.AttachmentService
import com.tasklane.service.ExportService
import com.tasklane.service.SearchService
import com.tasklane.service.TaskService
import com.tasklane.ui.common.ImagePreviewPopup
import com.tasklane.ui.common.ImageTooltip
import java.awt.Cursor
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JTree

/**
 * Lo que se abre o copia con **un** clic desde la fila, sin entrar a editar la tarea:
 * sus enlaces, sus anclas de código, sus capturas, su prioridad y su texto; y de paso,
 * qué cursor se ve sobre cada sitio.
 *
 * Todos van juntos y no en un oyente cada uno porque comparten el estado que se ve
 * —el cursor y el tooltip del árbol son uno solo— y el trabajo caro: resolver qué hay
 * bajo el ratón obliga a preparar y medir la fila, y tres oyentes lo harían tres veces
 * por cada píxel recorrido. Por eso se pregunta una vez, a [TaskTreeRenderer.hotspotAt].
 * Quien hace el trabajo de verdad sigue siendo cada uno por su lado: [TaskLinks] abre
 * enlaces, [CodeAnchors] navega al código, [PriorityPopup] cambia la prioridad y
 * [ImagePreviewPopup] amplía una captura y [TaskCopyText] prepara el texto plano.
 *
 * El doble clic sigue siendo «editar», así que el gesto de editar no se pierde en las
 * filas que tienen enlaces o anclas: sólo deja de dispararse justo encima de uno.
 */
internal object RowClicks {

    fun install(tree: JTree, renderer: TaskTreeRenderer, project: Project, snippets: CardSnippets? = null) {
        val shots = RowImageTips(project) { tree.toolTipText = it }
        val search = SearchService.getInstance(project)
        // El ancla bajo el ratón, para rehacer su tooltip cuando llegue su código
        // (2.15.0): se compuso sin él, y el ratón quieto no pide otro.
        var hoveredAnchor: CodeAnchor? = null
        snippets?.onLoaded = { anchor ->
            if (anchor == hoveredAnchor) tree.toolTipText = anchorTip(renderer, anchor)
        }
        val mouse = object : MouseAdapter() {

            override fun mouseMoved(e: MouseEvent) {
                // Los dos controles de abajo a la derecha van primero, y se preguntan sólo
                // en la banda de los controles: resolverlos cuesta preparar la fila.
                val control = if (TaskRowActions.nearActions(tree, e)) renderer.targetAt(tree, e.point) else null
                // El botón de estado (2.28.3) dice lo que hace, y desde la 2.30.0 en qué
                // estado está la tarea: el círculo lo enseña, pero no lo nombra.
                if (control == TaskTreeRenderer.RowTarget.STATE) {
                    tree.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                    val task = (tree.getPathForRow(rowAtHeight(tree, e.y))?.lastPathComponent as? TaskNode)?.task
                    tree.toolTipText = TasklaneBundle.message(
                        "toolwindow.row.state.tooltip",
                        task?.let { renderer.config.stateOrDefault(it.stateId).name }.orEmpty(),
                    )
                    shots.over(null)
                    hoveredAnchor = null
                    return
                }
                // El asa de una pestaña a mano: es el único sitio donde arrastrar
                // reordena en vez de seleccionar texto (2.11.0). En el tablero lleva
                // además la tarjeta a otra columna (2.17.0), y el tooltip lo dice.
                if (control == TaskTreeRenderer.RowTarget.GRIP) {
                    tree.cursor = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)
                    tree.toolTipText = TasklaneBundle.message(
                        when {
                            !renderer.movable -> "toolwindow.row.reorder.tooltip"
                            renderer.reorderable -> "board.card.grip.reorder.tooltip"
                            else -> "board.card.grip.tooltip"
                        },
                    )
                    shots.over(null)
                    hoveredAnchor = null
                    return
                }
                val hotspot = renderer.hotspotAt(tree, e.point)
                tree.cursor = when {
                    hotspot != null -> Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                    // La I del texto es la única pista de que la tarjeta se puede
                    // seleccionar: sobre una lista nadie prueba a arrastrar por si
                    // acaso. Cuesta montar y medir la fila en cada movimiento, que es
                    // el mismo precio que ya paga resolver lo pulsable.
                    renderer.caretAt(tree, e.point) != null -> Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR)
                    else -> Cursor.getDefaultCursor()
                }
                // Sobre qué capturas está el ratón, para que las que lleguen tarde del
                // disco sólo se enseñen si sigue encima de las suyas.
                shots.over(hotspot as? TaskTreeRenderer.Hotspot.Images)
                hoveredAnchor = (hotspot as? TaskTreeRenderer.Hotspot.Anchor)
                    ?.takeUnless { it.caption || it.anchor.path in renderer.brokenAnchors }
                    ?.anchor
                // Lo que se pinta es corto —la URL acortada, `Fichero.kt:42`— y el
                // tooltip lleva lo largo. Con varios enlaces no se enseña ninguno: el
                // popup los lista todos. El de la prioridad es el único que no amplía
                // nada de lo escrito: dice qué pasa al pulsar, que es lo que un
                // distintivo gris no consigue anunciar por su cuenta. Y el del contador
                // de capturas no es texto: es la captura.
                tree.toolTipText = when (hotspot) {
                    is TaskTreeRenderer.Hotspot.Anchor ->
                        when {
                            hotspot.anchor.path in renderer.brokenAnchors -> TasklaneBundle.message(
                                "toolwindow.row.anchor.broken.tooltip",
                                StringUtil.escapeXmlEntities(hotspot.anchor.path),
                            )

                            // La ficha de un bloque desplegado ya tiene el código debajo.
                            hotspot.caption -> hotspot.anchor.reference
                            else -> anchorTip(renderer, hotspot.anchor)
                        }

                    is TaskTreeRenderer.Hotspot.Links -> hotspot.links.singleOrNull()?.url
                    is TaskTreeRenderer.Hotspot.Priority ->
                        TasklaneBundle.message("toolwindow.row.priority.tooltip")

                    is TaskTreeRenderer.Hotspot.Image ->
                        TasklaneBundle.message("toolwindow.row.image.tooltip")

                    // Mientras la captura se lee del disco, lo que hace el
                    // distintivo; en cuanto está, la captura. La frase no sobra: sin
                    // ella `toolTipText` se quedaría a nulo, que da de baja al árbol en
                    // el gestor de tooltips, y el primer tooltip de una fila nueva se
                    // perdería aunque la imagen llegara un milisegundo después.
                    is TaskTreeRenderer.Hotspot.Images ->
                        shots.html(hotspot) ?: TasklaneBundle.message("toolwindow.row.images.tooltip")

                    is TaskTreeRenderer.Hotspot.Copy ->
                        TasklaneBundle.message("toolwindow.row.copy.tooltip")

                    is TaskTreeRenderer.Hotspot.CopyCode ->
                        TasklaneBundle.message("toolwindow.row.copy.code.tooltip")

                    is TaskTreeRenderer.Hotspot.Check -> null

                    // Dice qué pasará: la misma ficha filtra o deja de filtrar.
                    is TaskTreeRenderer.Hotspot.Tag -> TasklaneBundle.message(
                        if (TagToggle.isActive(search.rawQuery.value, hotspot.name)) {
                            "toolwindow.row.tag.active.tooltip"
                        } else {
                            "toolwindow.row.tag.tooltip"
                        },
                        hotspot.name,
                    )

                    is TaskTreeRenderer.Hotspot.Subtasks -> TasklaneBundle.message(
                        if (hotspot.open) "toolwindow.row.subtasks.hide.tooltip" else "toolwindow.row.subtasks.show.tooltip",
                        hotspot.progress.total,
                        hotspot.progress.done,
                    )

                    null -> null
                }
            }

            override fun mouseExited(e: MouseEvent) {
                tree.cursor = Cursor.getDefaultCursor()
                tree.toolTipText = null
                shots.over(null)
                hoveredAnchor = null
            }

            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount != 1 || e.button != MouseEvent.BUTTON1 || e.isPopupTrigger) return
                val hotspot = renderer.hotspotAt(tree, e.point) ?: return
                e.consume()
                activate(project, tree, renderer, hotspot, RelativePoint(e))
            }
        }
        tree.addMouseListener(mouse)
        tree.addMouseMotionListener(mouse)
    }

    /**
     * Lo que hace [hotspot] al pulsarlo, con el ratón o con el teclado (P34): el `Enter` sobre
     * un distintivo recorrido con el tabulador hace lo mismo que un clic en él. [where] es
     * dónde abrir lo que se abra: el ratón, o debajo del distintivo.
     */
    fun activate(project: Project, tree: JTree, renderer: TaskTreeRenderer, hotspot: TaskTreeRenderer.Hotspot, where: RelativePoint) {
        when (hotspot) {
            is TaskTreeRenderer.Hotspot.Links -> TaskLinks.open(hotspot.links, where)
            is TaskTreeRenderer.Hotspot.Anchor -> CodeAnchors.open(project, hotspot.anchor)
            is TaskTreeRenderer.Hotspot.Priority -> PriorityPopup.show(project, renderer.config, hotspot.task, where)
            is TaskTreeRenderer.Hotspot.Image -> ImagePreviewPopup.show(project, hotspot.repo, hotspot.id, where, tree)
            is TaskTreeRenderer.Hotspot.Images -> ImagePreviewPopup.show(project, hotspot.repo, hotspot.ids, where, tree)
            is TaskTreeRenderer.Hotspot.Copy ->
                copyAndSay(project, TaskCopyText.plain(hotspot.task), "toolwindow.row.copy.done")

            is TaskTreeRenderer.Hotspot.CopyCode ->
                copyAndSay(project, hotspot.text, "toolwindow.row.copy.code.done")


            // La casilla escribe su `x` en el cuerpo (2.11.0). En un repositorio en solo
            // lectura el servicio no aplica el comando y la casilla se queda como estaba,
            // igual que la de completar.
            is TaskTreeRenderer.Hotspot.Check -> TaskService.getInstance(project).apply(
                TaskCommand.ToggleCheck(hotspot.task.repo, hotspot.task.id, hotspot.offset),
            )

            is TaskTreeRenderer.Hotspot.Subtasks ->
                if (tree.isExpanded(hotspot.path)) tree.collapsePath(hotspot.path) else tree.expandPath(hotspot.path)

            // Al buscador de la ventana, que es también el del tablero (P30): la búsqueda
            // se ve y se deshace donde se escribe, y pulsar otra vez la quita.
            is TaskTreeRenderer.Hotspot.Tag -> SearchService.getInstance(project).let { search ->
                search.setQuery(TagToggle.toggle(search.rawQuery.value, hotspot.name))
            }
        }
    }

    /**
     * Copiar desde un botón de la tarjeta, y decirlo (2.32.0): un botón así no cambia nada a la
     * vista. Por el camino que relee lo escrito, porque el portapapeles del IDE se traga los
     * fallos, y sólo se anuncia lo que de verdad ha llegado.
     */
    private fun copyAndSay(project: Project, text: String, doneKey: String) {
        ExportService.getInstance(project).copyText(text) { copied ->
            val notification = if (copied) {
                Notification("Tasklane", TasklaneBundle.message(doneKey), NotificationType.INFORMATION)
            } else {
                Notification("Tasklane", TasklaneBundle.message("agent.copy.failed"), NotificationType.ERROR)
            }
            Notifications.Bus.notify(notification, project)
        }
    }

    /**
     * La ruta del ancla y su código de hoy (2.15.0). Pedirlo aquí es lo que lo manda leer si
     * aún no está; hasta que llega, la ruta a secas. Ver [AnchorChipTip].
     */
    private fun anchorTip(renderer: TaskTreeRenderer, anchor: CodeAnchor): String =
        AnchorChipTip.html(anchor, renderer.snippets?.snippetOf(anchor)) {
            TasklaneBundle.message("toolwindow.row.anchor.more", it)
        }
}

/**
 * Los tooltips con la captura dentro, compuestos **fuera del EDT** y recordados.
 *
 * Existe por lo mismo que [CardImages]: componer uno lee y mide blobs del disco, y
 * esto corre en cada movimiento del ratón por la lista. Aquí sólo se pregunta si el
 * de esta fila ya está; el que no está se pide al hilo de fondo y se enseña al volver,
 * si para entonces el ratón sigue sobre el mismo distintivo.
 *
 * Se recuerda también lo que **no** hay —una tarea que referencia blobs que ya no
 * están—: sin eso, pasar el ratón por esa fila volvería a ir al disco cada vez. Y se
 * olvida todo cuando el servicio cambia de época, que es lo que pasa al borrar
 * imágenes desde los ajustes; si no, se seguiría enseñando una captura que ya no está.
 */
private class RowImageTips(project: Project, private val onReady: (String) -> Unit) {

    private val service = AttachmentService.getInstance(project)

    private val cache = HashMap<Key, String?>()
    private val loading = HashSet<Key>()

    /** Sobre qué distintivo está el ratón ahora mismo. */
    private var hovered: Key? = null

    private var epoch = service.epoch

    fun over(hotspot: TaskTreeRenderer.Hotspot.Images?) {
        hovered = hotspot?.let { Key(it.repo, it.ids) }
    }

    /** El tooltip de [hotspot], o `null` mientras se compone —o si no hay nada—. */
    fun html(hotspot: TaskTreeRenderer.Hotspot.Images): String? {
        val now = service.epoch
        if (now != epoch) {
            epoch = now
            cache.clear()
        }
        val key = Key(hotspot.repo, hotspot.ids)
        if (key in cache) return cache[key]
        load(key)
        return null
    }

    private fun load(key: Key) {
        if (!loading.add(key)) return
        ApplicationManager.getApplication().executeOnPooledThread {
            val html = ImageTooltip.html(service, key.repo, key.ids)
            ApplicationManager.getApplication().invokeLater(
                {
                    loading -= key
                    cache[key] = html
                    // Sólo si el ratón no se ha ido: poner ahora el tooltip de una fila
                    // que ya no se señala lo enseñaría sobre otra.
                    if (html != null && hovered == key) onReady(html)
                },
                // `any()` por lo mismo que en las vistas previas de la lista: sin ella
                // la respuesta se quedaría en la cola detrás de cualquier modal.
                ModalityState.any(),
            )
        }
    }

    private data class Key(val repo: RepoKey, val ids: List<AttachmentId>)
}
