package com.tasklane.ui.toolwindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.CheckboxTree
import com.intellij.ui.ColorUtil
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.render.RenderingUtil
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.EmptyIcon
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.tasklane.TasklaneBundle
import com.tasklane.domain.model.AttachmentId
import com.tasklane.domain.model.CheckBox
import com.tasklane.domain.model.CodeAnchor
import com.tasklane.domain.model.DetailBlock
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.TagColor
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TaskLink
import com.tasklane.domain.model.TaskPriority
import com.tasklane.domain.model.TasklaneConfig
import com.tasklane.domain.query.TermHits
import com.tasklane.domain.text.ImageRefParser
import com.tasklane.domain.text.InlineMarkdown
import com.tasklane.paging.ChildProgress
import com.tasklane.ui.common.GroupLabels
import com.tasklane.ui.common.PriorityDot
import com.tasklane.ui.common.StateIcons
import com.tasklane.ui.common.TagPill
import com.tasklane.ui.common.TasklaneIcons
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Container
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.Point
import java.awt.Rectangle
import java.awt.geom.RoundRectangle2D
import java.text.NumberFormat
import java.time.Instant
import java.util.IdentityHashMap
import javax.swing.Icon
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.JViewport
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.plaf.basic.BasicTreeUI
import javax.swing.tree.TreePath

/**
 * Pinta una tarjeta de tarea y las cabeceras de los grupos.
 *
 * **El fondo.** Cada fila se pinta como una tarjeta redondeada con la franja de
 * prioridad dentro, recortada por la misma forma: así la franja no sobresale por las
 * esquinas. Va en [paintComponent] y no en un borde porque el fondo es de la fila
 * entera, y un borde sólo puede pintar en sus insets. Una fila **seleccionada** no
 * pinta tarjeta: ahí el fondo lo pone el árbol —selección ancha, con el color y el
 * redondeo del tema— y taparlo sería pelear con la plataforma. **Bajo el ratón, lo
 * mismo** (2.3.0): el resalte del árbol se pinta detrás del renderer y más ancho que
 * él, así que una tarjeta pintada encima lo dejaba asomar por los bordes. Hasta la 2.2
 * se apagaba el del árbol, pero sólo se puede con API interna.
 *
 * El ancho de la fila **no se fuerza**: el árbol ya estira el renderer hasta el borde
 * visible, descontando el margen que él mismo reserva para pintar la selección.
 * Pedirle más —que es lo que hacía este renderer al principio— hacía que el rectángulo
 * de la selección y el del ratón se calcularan sobre un ancho mayor que el hueco y
 * sobresalieran por la derecha.
 *
 * **La tarjeta.** Franja de prioridad y casilla a la izquierda, y a la derecha una
 * pila de líneas que crece con lo que la tarea tenga que decir: el título envuelto
 * en hasta [MAX_TITLE_LINES] líneas, una de descripción si hay cuerpo debajo, y la
 * de distintivos —vencimiento, etiquetas, enlaces—. Cada
 * línea que sobra se oculta, así que una tarea de una frase sigue midiendo una
 * línea. El árbol necesita para esto `rowHeight = 0`: la altura la fija cada fila.
 *
 * **Desplegada** la tarjeta deja de resumir: el título se envuelve sin tope, debajo
 * van *todas* las líneas del cuerpo —no sólo la primera recortada— y **las imágenes**,
 * escaladas y cada una detrás de la línea que la nombra, igual que el diálogo. Es un interruptor
 * por tarea —[toggleExpanded]— y el botón que lo acciona sólo se enciende cuando hay
 * algo escondido, que es lo que sabe decir [TitleWrap.Fit]. Que el número de líneas
 * deje de tener tope es lo que obliga a que [extraLines] sea un pozo que crece y no
 * una lista de dos.
 *
 * **El texto se puede seleccionar y copiar.** Lo lleva [CardTextSelection], que
 * traduce el ratón a [TextPos] con la misma aritmética del *hit testing* de los
 * enlaces; aquí sólo se pinta, y se pinta como fondo de los caracteres elegidos
 * —igual que el de los tramos de código— para que no haya geometría que se pueda
 * desalinear del texto.
 *
 * **Por qué el título se envuelve aquí y no en un `JTextArea`.** Envolviéndolo a
 * mano se conserva lo que hace falta para lo demás: los fragmentos etiquetados con
 * su [TaskLink] —que es como se resuelve el clic sin volver a medir texto—, el
 * resaltado de la búsqueda y el tachado de las tareas cerradas.
 * Un área de texto los perdería los tres. El troceado vive en [TitleWrap]; aquí
 * sólo se mide, porque la fuente de cada tramo la conoce el componente que pinta.
 *
 * Se construye reorganizando el panel del renderer de la plataforma en vez de
 * escribir uno desde cero: así el checkbox, los colores de selección y el foco los
 * sigue resolviendo `CheckboxTree`, y cada línea nueva se prepara con el mismo
 * `getTreeCellRendererComponent` que la primera para heredar ese tratamiento.
 *
 * El renderer no decide nada: recibe el [TasklaneConfig] vigente y traduce IDs a
 * color y nombre. Toda la lógica vive en el dominio.
 */
internal class TaskTreeRenderer : CheckboxTree.CheckboxTreeCellRenderer() {

    var config: TasklaneConfig = TasklaneConfig.DEFAULT

    /** The state of the tab: a subtask in any other one names its own. See [renderChips]. */
    var listState: StateId? = null

    /**
     * El nombre del estado sobra cuando la pestaña ya es ese estado. Se mantiene el
     * interruptor porque la vista de lista única —estados como nodos raíz— sí lo
     * necesita.
     */
    var showStateName: Boolean = false

    /**
     * The card is only there to be chosen: without the buttons on its right nor the copy one,
     * which act on the task. Their place goes to the title. See `TaskCardPicker`.
     */
    var picking: Boolean = false

    /**
     * Los términos de texto libre de la búsqueda en curso, ya normalizados, o nada. Es lo
     * que se resalta —ver [marked]— y lo que elige la línea del cuerpo de la tarjeta
     * plegada —ver [focusOf]— (2.20.0).
     */
    var searchTerms: List<String> = emptyList()
        set(value) {
            if (value != field) focuses.clear()
            field = value
        }

    /**
     * La línea que resume cada tarea en la búsqueda en curso, con el cuerpo del que se sacó.
     * Encontrarla es recorrer el cuerpo entero, y la fila se repinta con cada movimiento del
     * ratón: sin esto, una tarea con un fichero pegado dentro se recorrería en cada uno. Se
     * vacía al cambiar la búsqueda; el tope es el de sus resultados.
     */
    private val focuses = object : LinkedHashMap<TaskId, Pair<String, Focus>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<TaskId, Pair<String, Focus>>): Boolean = size > MAX_FOCUSES
    }

    /**
     * Nombres de repositorio, para etiquetar las filas que no son del activo. Sólo
     * aparecen buscando en todos los repositorios, que es cuando la pestaña puede
     * mezclar filas de varios y el título solo deja de identificar la tarea.
     */
    var repoNames: Map<RepoKey, String> = emptyMap()
    var activeRepo: RepoKey = RepoKey.ROOT

    /** Las rutas ancladas cuyo fichero ya no está (2.13.0). Ver `TasklaneSnapshot.brokenAnchors`. */
    var brokenAnchors: Set<String> = emptySet()

    /**
     * Cómo se escribe la fecha de la fila. Es un punto de inyección y no una llamada
     * directa porque `DateFormatUtil` necesita la `Application` del IDE: sin este
     * hueco, la única clase de la UI con aritmética de posiciones —el troceado del
     * título y el *hit testing*— no se podría medir en un test normal.
     */
    var formatDate: (Instant) -> String = { DateFormatUtil.formatPrettyDate(it.toEpochMilli()) }

    /** Reloj de «¿está vencida?». Inyectable por lo mismo que [formatDate]. */
    var now: () -> Instant = Instant::now

    /**
     * De dónde salen las vistas previas de las tarjetas desplegadas. Lo pone
     * [TasklanePanel] con un [CardImages]; sin él —en un test— la tarjeta se pinta sin
     * imágenes, que es exactamente lo que hacía antes.
     */
    var images: CardPreviews? = null

    /**
     * De dónde sale el código de los bloques anclados (2.15.0). Lo pone [TasklanePanel] con
     * un [CardSnippets]; sin él la tarjeta desplegada no los pinta, igual que sin [images]
     * no pinta capturas.
     */
    var snippets: CodeSnippets? = null

    /**
     * La fila bajo el ratón, o `-1`. La mantiene [TaskRowActions] y decide si se ven
     * el marcador y el menú: enseñarlos en todas las filas llenaría la lista de
     * controles que casi nunca se usan.
     */
    var hoveredRow: Int = -1

    /**
     * Si la lista se puede reordenar arrastrando (2.11.0): la pestaña va a mano y no se
     * está buscando —buscando manda la relevancia, y soltar entre dos aciertos no diría
     * nada del orden de verdad—. Lo pone la pestaña en cada repintado, y es lo que
     * enciende el asa de [grip].
     */
    var reorderable: Boolean = false

    /**
     * Si la tarjeta se puede llevar a otra columna (2.17.0): la lista es una columna del
     * tablero. Enciende el asa aunque la columna no vaya a mano —arrastrarla a la de al lado
     * no depende del orden de ésta—.
     */
    var movable: Boolean = false

    /**
     * Si [point] cae sobre el asa de una tarjeta. Es por donde se arrastra para reordenar
     * —y en el tablero, para llevarla a otra columna—; el resto de la tarjeta se arrastra
     * para seleccionar texto, y los dos gestos no pueden compartir sitio. Hasta la 2.11.0
     * el asa era la franja de prioridad, de ocho píxeles: cuesta atinarle, y nada en ella
     * decía que se pudiera arrastrar.
     */
    fun isOnHandle(tree: JTree, point: Point): Boolean =
        (reorderable || movable) && targetAt(tree, point) == RowTarget.GRIP

    /**
     * El texto seleccionado a mano, o `null`. Lo mantiene [CardTextSelection]; aquí
     * sólo se pinta —ver [highlighted]— y se mide —ver [caretAt]—.
     */
    var selection: CardSelection? = null

    /**
     * Las tarjetas desplegadas. Por [TaskId] y no por fila: reordenar la lista no
     * puede mudar el despliegue a la tarjeta de al lado.
     *
     * **Acotado por número de entradas**, y esa es la diferencia con lo que había
     * hasta la Fase 2. Antes el panel llamaba en cada repintado a un `retainExpanded`
     * que recibía los ids de *todas* las tareas del snapshot, y construir ese conjunto
     * era un recorrido O(n) en el hilo de interfaz —a un millón de tareas, la propia
     * limpieza costaba más que todo lo que esta fase vino a ahorrar—. Un id de una
     * tarea borrada no hace daño: los ids no se reciclan, así que nadie hereda un
     * despliegue ajeno. Lo único que había que evitar era que el conjunto creciera sin
     * tope, y para eso basta con tirar el más viejo.
     *
     * No se persiste: desplegar es mirar algo un momento, no configurar la lista.
     */
    private val expanded = object : LinkedHashMap<TaskId, Unit>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<TaskId, Unit>): Boolean = size > MAX_EXPANDED
    }

    /** Si la tarjeta de [task] está desplegada ahora mismo. */
    fun isExpanded(task: Task): Boolean = task.id in expanded

    fun toggleExpanded(task: Task) {
        if (expanded.remove(task.id) == null) expanded[task.id] = Unit
    }

    // ------------------------------------------------------------- componentes

    /**
     * El texto de la tarjeta que se está pintando, línea a línea: la primera va al
     * `textRenderer` de la plataforma y las demás al pozo de [extraLines]. Se calcula
     * entero de una vez porque cada línea se limpia al pedirle su componente, así que
     * no hay dónde ir apuntándolo por el camino.
     *
     * Es además sobre lo que se mide la selección de texto y lo que se copia:
     * [caretAt] y [cardText] preparan la fila y leen esto.
     */
    private var pendingCard: List<List<Run>> = emptyList()
    private var pendingTask: Task? = null

    /** Lo que hace falta en el momento de pintar, cuando ya no hay nodo a mano. */
    private var pendingSelected = false
    private var pendingHovered = false
    private var cardColor: Color? = null
    private var stripeColor: Color? = null

    /** Fondo de los tramos de código del cuerpo. Nulo = sin recuadro. Ver [emphasize]. */
    private var codeColor: Color? = null

    /**
     * Las líneas de texto que no son la primera, creadas según hacen falta.
     *
     * Es un pozo que crece y no una lista fija porque desde que la tarjeta se
     * despliega no hay número que valga: plegada son hasta tres de título y una de
     * resumen, desplegada son las que pida el cuerpo. Crece y no encoge —el tope es
     * [MAX_CARD_LINES]—: el renderer pinta todas las filas, y tirar los componentes
     * para volver a crearlos en la siguiente sería basura en cada repintado.
     */
    private val extraLines = mutableListOf<ColoredTreeCellRenderer>()

    /**
     * Las vistas previas, con el mismo criterio de pozo que [extraLines]: crecen según
     * hacen falta y no se devuelven. Van **después** de las líneas de texto y antes de
     * la de distintivos, que es el orden en que [RowStack] las apila.
     */
    private val imageViews = mutableListOf<CardImageView>()

    /** Si la fila que se está montando enseña sus imágenes. Ver [renderDetail]. */
    private var pendingImagesShown = false

    /** Lo que se ve de ancho la última vez que se montó una fila. Ver [getPreferredSize]. */
    private var widthLimit = 0

    /**
     * Los contadores de enlaces e imágenes, `2 🔗` y `3 🏞`: el número y **detrás** su icono
     * (2.31.0). Hasta entonces eran un solo distintivo con un solo icono —el del enlace
     * delante, y las capturas como `1 img`—, así que sin un enlace no se sabía de qué era
     * el número. Ver [renderDetail].
     */
    private val linkCount = counter()
    private val imageCount = counter()

    private val chips = List(MAX_CHIPS) { chip() }

    /**
     * La prioridad y las anclas de código: los distintivos que **no se caen nunca** de la
     * línea (2.3.0).
     *
     * Son los dos que se pulsan —uno abre la lista de prioridades, el otro lleva al
     * código— y hasta la 2.2 eran distintivos como los demás: con la tool window
     * estrecha y un par de etiquetas, `Auth.kt:42` era de los primeros en quedarse
     * fuera, justo el que dice de qué parte del código habla la tarea. Ahora cada uno
     * tiene un **gemelo que es sólo su icono**, y [ChipRow] coloca el gemelo cuando el
     * entero no cabe: el punto de color de la prioridad, el icono de fichero del ancla.
     * El gemelo responde al clic igual —su etiqueta va en [iconTags], porque no lleva
     * texto donde colgarla— y el tooltip sigue diciendo adónde lleva.
     *
     * El reparto garantiza el sitio de los iconos antes de colocar nada más, así que se
     * ven hasta el ancho mínimo de la ventana (`TasklanePanel.MIN_WIDTH`); lo fija
     * `TaskTreeRendererTest`.
     */
    private val priorityChip = chip()
    private val priorityIcon = chip()
    private val anchorChips = List(MAX_ANCHORS) { chip() }
    private val anchorIcons = List(MAX_ANCHORS) { chip() }

    /**
     * How many subtasks are done, and the arrow that shows or hides them. First in the line and
     * never dropped, like the priority: it is the only way into the branch. It lives here and
     * not next to the card's own arrow because two arrows side by side read as one control,
     * and because here it takes no width from the title and `Tab` reaches it.
     */
    private val subtaskChip = chip()
    private val subtaskIcon = chip()

    /** The state of a subtask, when it is not the one of the tab. See [renderChips]. */
    private val stateChip = chip()
    private val stateIcon = chip()

    /** Lo que responde al clic sobre un gemelo de sólo icono. Ver [priorityChip]. */
    private val iconTags = IdentityHashMap<SimpleColoredComponent, Any>()

    /**
     * Letra y relleno de cada color de etiqueta (P30; pastilla desde la 2.29.0), para no
     * crearlos por ficha y repintado. La clave `null` es la de las etiquetas sin color.
     */
    private val tagLooks = HashMap<TagColor?, TagLook>()

    private class TagLook(val style: SimpleTextAttributes, val fill: Color)

    /** La casilla que lleva cada línea como icono, para resolver su clic. Ver [checkRun]. */
    private val lineChecks = IdentityHashMap<SimpleColoredComponent, Any>()

    /** Copiar el cuerpo completo de la tarea, sin metadatos ni Markdown. */
    private val copyButton = icon()

    /**
     * Los dos controles de la derecha. El marcador se ve siempre que la tarea lo
     * esté —es información, no sólo un botón— y apagado sólo bajo el ratón; el menú,
     * únicamente bajo el ratón.
     */
    private val bookmark = icon()
    private val more = icon()

    /** Desplegar y volver a plegar la tarjeta. Ver [showExpandIcon]. */
    private val expand = icon()

    /**
     * El asa de arrastrar para reordenar (2.11.1), en el hueco que la columna de controles
     * deja siempre libre debajo del marcador y el menú. Sólo en una pestaña a mano, y
     * como el menú, sólo se ve bajo el ratón. Ver [isOnHandle].
     */
    private val grip = icon()
    private var gripActive = false

    /**
     * Cambiar de estado (2.28.3): abre la lista de *Move To ▸* sin pasar por el menú `⋮`,
     * que lo dejaba a dos clics y un submenú. Va a la izquierda del asa —o en su sitio,
     * en una pestaña que no va a mano— y, como ella, sólo se ve bajo el ratón. Desde la
     * 2.30.0 es el círculo del estado en el que está la tarea: ver [StateIcons].
     */
    private val state = icon()

    /** Si cada control se puede pulsar ahora mismo. Ver [renderActions]. */
    private var bookmarkActive = false
    private var menuActive = false
    private var stateActive = false
    private var expandActive = false

    /** Si la tarjeta montada se puede desplegar o plegar, esté o no el ratón encima. Ver [isExpandable]. */
    private var expandable = false

    /**
     * Sin hueco entre uno y otro: cada icono ya trae [ICON_PAD] a cada lado, y con el de
     * los distintivos encima los tres se leían como controles sueltos. Juntos son un
     * grupo, y de paso le devuelven al título el ancho de dos huecos (2.3.0).
     */
    private val actions = JPanel(ChipRow(gap = 0)).apply { isOpaque = false }

    /** Los controles de abajo: cambiar de estado y el asa, juntos por lo mismo que [actions]. */
    private val handles = JPanel(ChipRow(gap = 0)).apply { isOpaque = false }

    /**
     * La columna de la derecha: los controles arriba y el asa abajo, en la esquina. No
     * pide más alto que los controles —ver [EastColumn]—, así que el asa no hace crecer
     * ninguna tarjeta: ocupa un hueco que ya estaba.
     */
    private val east = JPanel(EastColumn()).apply { isOpaque = false }

    private val meta = JPanel(ChipRow()).apply { isOpaque = false }

    /**
     * Las líneas de la tarjeta y, encima de ellas, los botones de copiar de los bloques de
     * código. El botón se pinta aquí y no dentro de una línea porque es más alto que el relleno
     * del recuadro: ocupa ese relleno y parte de la primera línea de código. Ver [codeButtons].
     */
    private val lines = object : JPanel(RowStack()) {
        override fun paintChildren(g: Graphics) {
            super.paintChildren(g)
            for (button in codeButtons()) CODE_COPY_ICON.paintIcon(this, g, button.bounds.x, button.bounds.y)
        }
    }.apply { isOpaque = false }

    init {
        // El panel base es un BorderLayout con el checkbox al oeste y el texto al
        // centro. Se sustituye el centro por la pila de líneas.
        remove(textRenderer)
        lines.add(textRenderer)
        meta.add(subtaskChip)
        meta.add(subtaskIcon)
        ChipRow.keep(subtaskChip, subtaskIcon)
        meta.add(linkCount)
        meta.add(imageCount)
        meta.add(priorityChip)
        meta.add(priorityIcon)
        ChipRow.keep(priorityChip, priorityIcon)
        meta.add(stateChip)
        meta.add(stateIcon)
        ChipRow.keep(stateChip, stateIcon)
        anchorChips.zip(anchorIcons) { chip, icon ->
            meta.add(chip)
            meta.add(icon)
            ChipRow.keep(chip, icon)
        }
        meta.add(copyButton)
        chips.forEach(meta::add)
        lines.add(meta)
        add(lines, BorderLayout.CENTER)
        actions.add(expand)
        actions.add(bookmark)
        actions.add(more)
        east.add(actions)
        handles.add(state)
        handles.add(grip)
        east.add(handles)
        add(east, BorderLayout.EAST)
    }

    /**
     * Deja el pozo con al menos [count] líneas.
     *
     * Las nuevas se insertan **antes** de la de distintivos, que es la última de la
     * pila: el orden de los componentes es el orden en que [RowStack] los apila, así
     * que añadirlas al final metería el cuerpo de la tarea por debajo de las fechas.
     */
    private fun ensureLines(count: Int) {
        while (extraLines.size < count) {
            val index = extraLines.size
            val extra = line { tree, _ ->
                val runs = pendingCard.getOrNull(index + 1).orEmpty()
                useCodeFont(this, runs.any { it.code })
                (this as CardLine).filler = runs.any { it.filler }
                appendRuns(tree, this, runs)
            }
            // Detrás de la primera línea y de las que ya hay, delante de las
            // imágenes y de los distintivos.
            lines.add(extra, 1 + extraLines.size)
            extraLines += extra
        }
    }

    /** Lo mismo para las vistas previas, que van justo antes de la de distintivos. */
    private fun ensureImages(count: Int) {
        while (imageViews.size < count) {
            val view = CardImageView()
            lines.add(view, lines.componentCount - 1)
            imageViews += view
        }
    }

    override fun customizeRenderer(
        tree: JTree,
        value: Any,
        selected: Boolean,
        expanded: Boolean,
        leaf: Boolean,
        row: Int,
        hasFocus: Boolean,
    ) {
        pendingSelected = selected
        // La sangría cuenta: una fila de un grupo empieza a la derecha del borde, y lo
        // que le queda de sitio es lo que se ve **menos** esa sangría. Sin descontarla,
        // el tope dejaba la fila asomando por la derecha justo esos píxeles, y con ella
        // los botones — que se pintan donde acaba la fila, pero se buscaban donde el
        // *hit testing* rehace la cuenta. Pulsar el marcador plegaba la tarjeta.
        widthLimit = visibleWidth(tree) - indentOf(tree, value as? DefaultMutableTreeNode)
        when (value) {
            is GroupNode -> {
                hideExtras()
                renderGroup(value, expanded)
            }

            is EmptyGroupNode -> {
                hideExtras()
                renderEmpty(value)
            }

            is MoreNode -> {
                hideExtras()
                renderMore(value)
            }

            is TaskNode -> {
                renderTask(tree, value, selected, row)
                // Por el camino de la plataforma y no llamando a los ayudantes
                // directamente: es lo que le da a cada línea los colores de selección
                // y de foco correctos, en cualquier tema.
                //
                // Se le pide el componente a **todas**, visibles o no: es esa llamada
                // la que las limpia, y saltarse las ocultas dejaría dentro los
                // fragmentos de la fila anterior esperando a que a alguna le tocara
                // volver a verse.
                for (extra in extraLines) {
                    extra.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus)
                }
                renderSubtasks(tree, value, selected)
                renderDetail(tree, value.task, selected)
                renderChips(tree, value, selected)
            }
        }
    }

    private fun hideExtras() {
        pendingTask = null
        pendingCard = emptyList()
        cardColor = null
        stripeColor = null
        codeColor = null
        pendingHovered = false
        bookmarkActive = false
        menuActive = false
        stateActive = false
        expandActive = false
        expandable = false
        extraLines.forEach { it.isVisible = false }
        imageViews.forEach { it.isVisible = false }
        pendingImagesShown = false
        drop(subtaskChip, subtaskIcon)
        drop(stateChip, stateIcon)
        linkCount.isVisible = false
        imageCount.isVisible = false
        copyButton.isVisible = false
        iconTags.remove(copyButton)
        chips.forEach { it.isVisible = false }
        meta.isVisible = false
        actions.isVisible = false
        handles.isVisible = false
    }

    /**
     * La cabecera lleva **chevrón**, y no es decoración: es la única señal de que el
     * grupo se pliega. El árbol va con `showsRootHandles = false` —las manecillas de
     * la plataforma se pintan fuera de la tarjeta y desalinearían todas las filas—,
     * así que sin esto el grupo se podía plegar y nada lo decía. El clic lo atiende
     * [TasklanePanel.installGroupToggle].
     */
    private fun renderGroup(node: GroupNode, expanded: Boolean) {
        // Sin tarjeta ni franja: la prioridad es una propiedad de la tarea, no del
        // grupo. El borde sólo alinea la cabecera con el texto de las tarjetas.
        border = groupBorder
        textRenderer.icon = if (expanded) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight
        textRenderer.append(GroupLabels.of(node.key, config), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
        textRenderer.append("  ${node.size}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
    }

    /** El «no hay nada aquí» de un grupo que existe pero está vacío. */
    private fun renderEmpty(node: EmptyGroupNode) {
        border = emptyGroupBorder
        textRenderer.icon = AllIcons.General.InspectionsOK
        textRenderer.append(node.text, SimpleTextAttributes.GRAYED_ATTRIBUTES)
    }

    /**
     * El centinela de la página: «4.213 más».
     *
     * Se pinta como un enlace porque se comporta como uno —se pulsa y trae la
     * siguiente página—, y con la sangría de las tareas y no con la de las cabeceras:
     * es la última fila de la lista de un grupo, no una cabecera nueva. El número va
     * formateado con el locale: a esta altura de la lista siempre tiene miles.
     */
    private fun renderMore(node: MoreNode) {
        border = emptyGroupBorder
        val above = node.direction == MoreNode.Direction.BEFORE
        textRenderer.icon = if (above) AllIcons.General.ArrowUp else AllIcons.General.ArrowDown
        textRenderer.append(
            TasklaneBundle.message(
                if (above) "tree.more.above" else "tree.more",
                NumberFormat.getIntegerInstance().format(node.remaining),
            ),
            SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES,
        )
    }

    private fun renderTask(tree: JTree, node: TaskNode, selected: Boolean, row: Int) {
        val task = node.task
        val priority = config.priorityOrDefault(task.priorityId)
        val state = config.stateOrDefault(task.stateId)

        border = cardBorder
        // Una nota (3.0.0) no se completa ni tiene prioridad: ni casilla ni franja. La
        // casilla se esconde aquí, antes de medir, porque [availableWidth] le descuenta su
        // ancho sólo si se ve, y así el título de la nota gana ese sitio.
        threeStateCheckBox.isVisible = !task.isNote
        // JBColor resuelve claro/oscuro solo; por eso el modelo guarda ambos valores.
        stripeColor = if (task.isNote) null else JBColor(priority.colorLight, priority.colorDark)
        cardColor = cardColorFor(tree)
        // Sobre una fila seleccionada el fondo lo pone el árbol: un recuadro propio
        // encima sería una mancha con otro color dentro de la selección.
        codeColor = if (selected) null else codeColorFor(tree)
        pendingHovered = row >= 0 && row == hoveredRow
        renderActions(task, hovered = pendingHovered, subtask = node.isSubtask)

        val titleStyle = if (state.terminal) {
            SimpleTextAttributes(SimpleTextAttributes.STYLE_STRIKEOUT, JBColor.GRAY)
        } else {
            SimpleTextAttributes.REGULAR_ATTRIBUTES
        }

        pendingTask = task
        val available = availableWidth(tree, node)
        val open = task.id in expanded
        // Desplegada el tope existe igual, sólo que muy lejos: es un seguro contra una
        // tarea pegada de un fichero entero, que crearía un componente por línea.
        val room = if (open) MAX_CARD_LINES else MAX_TITLE_LINES
        val title = TitleWrap.fit(titleRuns(task, titleStyle), available, room, ::measure)
        val body = bodyLines(task, available, room - title.lines.size, open)
        val blocks = if (open) anchorLines(task, available, room - title.lines.size - body.lines.size) else NOTHING

        pendingCard = highlighted(tree, task, title.lines + body.lines + blocks.lines, selected)
        ensureLines(pendingCard.size - 1)
        extraLines.forEachIndexed { index, extra -> extra.isVisible = index < pendingCard.size - 1 }
        appendRuns(tree, textRenderer, pendingCard.firstOrNull().orEmpty())

        pendingImagesShown = renderImages(task, available, open)

        // Después de envolver y no antes: hasta aquí no se sabe si sobró algo, que es
        // lo único que justifica enseñar el botón.
        showExpandIcon(
            open,
            // Una captura que sólo se ve desplegando la tarjeta es tanto «hay algo
            // escondido» como una frase que no cupo. Y un bloque anclado, lo mismo.
            hidden = title.clipped || body.clipped || blocks.clipped || task.attachments.isNotEmpty() ||
                task.anchors.any { it.isRange && it.path !in brokenAnchors },
            hovered = pendingHovered,
        )
    }

    /**
     * Las vistas previas de la tarjeta, y si se está enseñando alguna.
     *
     * **Sólo desplegada.** Plegada, la tarjeta mide tres o cuatro líneas y su trabajo
     * es que quepan muchas a la vista; una captura de 280 px dentro convertiría la
     * lista en una galería y dejaría dos tareas por pantalla. Plegada lo que hay es el
     * contador de la línea de distintivos, que para eso está.
     *
     * Ni lee disco ni escala: eso es cosa de [CardImages]. Aquí sólo se pregunta en qué
     * estado está cada imagen y se reparte lo que haya por el pozo de vistas.
     */
    private fun renderImages(task: Task, available: Int, open: Boolean): Boolean {
        val previews = images
        val refs = if (open && previews != null && available > 0) {
            task.detailBlocks.filterIsInstance<DetailBlock.Image>().take(MAX_CARD_IMAGES)
        } else {
            emptyList()
        }
        ensureImages(refs.size)

        imageViews.forEachIndexed { index, view ->
            val ref = refs.getOrNull(index)
            view.isVisible = ref != null
            view.id = ref?.id
            if (ref == null || previews == null) {
                view.image = null
                return@forEachIndexed
            }
            view.state = previews.stateOf(task.repo, ref.id)
            view.image = if (view.state == CardImageView.State.READY) {
                previews.preview(
                    task.repo,
                    ref.id,
                    CardImageView.contentWidth(available),
                    CardImageView.contentHeight(),
                )
            } else {
                null
            }
            // Cargó, pero el blob se fue entre medias: sin imagen no hay nada que
            // pintar, y el marcador de ausente dice lo que pasa.
            if (view.image == null) view.state = CardImageView.State.MISSING
        }
        return refs.isNotEmpty()
    }

    /**
     * Lo que va bajo el título.
     *
     * Plegada, la tarjeta **resume**: una sola línea, recortada si no cabe, y del
     * resto del cuerpo no se pinta nada. Desplegada se pintan todas las líneas del
     * cuerpo, cada una envuelta con el mismo troceado que el título.
     *
     * Buscando, la línea del resumen es **la que casa** (2.20.0), y no la primera: si
     * `token` está en la línea doce, la tarjeta enseña la doce, con el término resaltado
     * y a la vista aunque caiga más allá de lo que cabe. Ver [focusOf] y [window].
     *
     * Devuelve también si se quedó algo fuera, y ahí entra lo que no se ve por ancho
     * **y** lo que no se ve por número de líneas: una tarea con tres párrafos cabe
     * perfectamente en una línea de resumen y aun así esconde dos.
     */
    private fun bodyLines(task: Task, available: Int, room: Int, open: Boolean): TitleWrap.Fit {
        val gray = SimpleTextAttributes.GRAYED_ATTRIBUTES
        val blocks = task.detailBlocks.filterNot { it is DetailBlock.Image }
        if (!open) {
            val focus = focusOf(task, blocks) ?: return TitleWrap.Fit(emptyList(), false)
            val one = when (val block = focus.block) {
                is DetailBlock.Code -> codeLines(block, available, 1, from = focus.line, matched = true, window = true)
                else -> ellipsize(window(bodyRuns(block as DetailBlock.Text, gray), available), available)
            }
            return TitleWrap.Fit(one.lines, one.clipped || blocks.size > 1)
        }

        val out = mutableListOf<List<Run>>()
        var clipped = false
        for (block in blocks) {
            val budget = room - out.size
            if (budget <= 0) {
                clipped = true
                break
            }
            if (block is DetailBlock.Code) {
                val fit = codeLines(block, available, budget, matched = true)
                out += fit.lines
                clipped = clipped || fit.clipped
                continue
            }
            val runs = bodyRuns(block as DetailBlock.Text, gray)
            // Con una línea de margen no hay nada que envolver: lo que no quepa se
            // recorta, que es lo que hace `wrap` cuando se queda sin líneas.
            val fit = if (budget == 1) ellipsize(runs, available) else TitleWrap.fit(runs, available, budget, ::measure)
            out += fit.lines
            clipped = clipped || fit.clipped
        }
        return TitleWrap.Fit(out, clipped)
    }

    /** El trozo del cuerpo que resume la tarjeta plegada y, si es un bloque de código, cuál de sus líneas. */
    private class Focus(val block: DetailBlock, val line: Int = 0)

    /**
     * Qué enseña la tarjeta plegada bajo el título: el primer trozo del cuerpo o, buscando,
     * **el que casa más términos** (2.20.0), el primero si empatan. Si no casa ninguno
     * —lo que casó fue el título, una etiqueta o la ruta de un ancla—, el primero, como sin
     * buscar.
     *
     * Se casa contra el texto escrito y no contra el que se pinta, porque es lo que buscó el
     * índice: un enlace acortado en la tarjeta sigue entero en el cuerpo.
     */
    private fun focusOf(task: Task, blocks: List<DetailBlock>): Focus? {
        val first = blocks.firstOrNull() ?: return null
        val terms = searchTerms
        if (terms.isEmpty()) return Focus(first)
        focuses[task.id]?.takeIf { it.first == task.body }?.let { return it.second }
        return bestOf(blocks, terms).also { focuses[task.id] = task.body to it }
    }

    /** El trozo de [blocks] que casa más [terms]; el primero si empatan o si no casa ninguno. */
    private fun bestOf(blocks: List<DetailBlock>, terms: List<String>): Focus {
        val all = terms.distinct().size
        var best = Focus(blocks.first())
        var most = 0
        for (block in blocks) {
            val lines = when (block) {
                is DetailBlock.Text -> listOf(block.text)
                is DetailBlock.Code -> block.lines
                is DetailBlock.Image -> continue
            }
            for ((index, line) in lines.withIndex()) {
                val count = TermHits.count(line, terms)
                if (count <= most) continue
                best = Focus(block, index)
                most = count
                // Más no se puede casar: el resto del cuerpo no hace falta leerlo.
                if (most == all) return best
            }
        }
        return best
    }

    /**
     * La línea del resumen con su primera coincidencia **a la vista** (2.20.0).
     *
     * Con la ventana estrecha, de una línea de cuerpo se ven cinco o seis palabras, y si lo
     * que casó es la duodécima, [ellipsize] la recortaría justo antes: la tarjeta habría
     * elegido la línea que casa para no enseñar por qué. Si la coincidencia no cabe, la
     * línea se corta **por delante**, por el principio de una palabra y con puntos
     * suspensivos, dejando delante todo el contexto que quepa; lo que sobre por detrás lo
     * recorta [ellipsize] como siempre. La casilla de una lista de comprobación se queda:
     * es el icono de la línea.
     */
    private fun window(runs: List<Run>, available: Int): List<Run> {
        val terms = searchTerms
        if (terms.isEmpty() || available <= 0 || runs.isEmpty()) return runs
        val text = runs.joinToString("") { it.text }
        val hit = TermHits.find(text, terms).firstOrNull() ?: return runs
        val dots = measure(TitleWrap.ELLIPSIS, SimpleTextAttributes.GRAYED_ATTRIBUTES)
        if (spanWidth(runs, 0, hit.last + 1) + dots <= available) return runs

        val check = runs.first().takeIf { it.style === CHECK_STYLE }
        val lead = check?.text?.length ?: 0
        val icon = if (check == null) 0 else measure(check.text, CHECK_STYLE)
        // Del corte más temprano al más tardío: el primero que deja ver la coincidencia es el
        // que más contexto enseña. Si ni cortando justo delante cabe, se corta justo delante.
        val cut = (lead + 1..hit.first).firstOrNull { at ->
            text[at - 1].isWhitespace() && !text[at].isWhitespace() &&
                icon + dots + spanWidth(runs, at, hit.last + 1) + dots <= available
        } ?: hit.first
        if (cut <= lead) return runs
        return listOfNotNull(check) + Run(TitleWrap.ELLIPSIS, SimpleTextAttributes.GRAYED_ATTRIBUTES) +
            slice(runs, cut, text.length)
    }

    /** Lo que miden los caracteres `[from, to)` de la línea [runs], cada tramo con su fuente. */
    private fun spanWidth(runs: List<Run>, from: Int, to: Int): Int {
        var at = 0
        var width = 0
        for (run in runs) {
            val start = at
            at += run.text.length
            val a = (from - start).coerceIn(0, run.text.length)
            val b = (to - start).coerceIn(0, run.text.length)
            if (a >= b) continue
            width += if (run.style === CHECK_STYLE) measure(run.text, run.style) else widthOf(run, run.text.substring(a, b))
        }
        return width
    }

    /** Los caracteres `[from, to)` de la línea [runs], cada trozo con su tramo. */
    private fun slice(runs: List<Run>, from: Int, to: Int): List<Run> {
        val out = mutableListOf<Run>()
        var at = 0
        for (run in runs) {
            val start = at
            at += run.text.length
            val a = (from - start).coerceIn(0, run.text.length)
            val b = (to - start).coerceIn(0, run.text.length)
            if (a >= b) continue
            out += if (a == 0 && b == run.text.length) run else run.withText(run.text.substring(a, b))
        }
        return out
    }

    /**
     * Un bloque de código entre vallas, una línea de tarjeta por línea de código
     * (2.8.0).
     *
     * **No se envuelve**, se recorta: partir una línea de código por la mitad la
     * convierte en dos líneas que no existen, y lo que se busca en un bloque es su
     * forma. Todas las líneas se rellenan con espacios hasta el ancho de la más larga
     * —o hasta lo que quepa—, y como la fuente es monoespaciada el fondo de código de
     * cada una se junta con el de las demás en un recuadro, que es como se ve un bloque
     * en cualquier visor de Markdown.
     *
     * [from] es la primera línea que se enseña, y [window] pide que la coincidencia de la
     * búsqueda se vea aunque caiga más allá del recorte (2.20.0): la línea se corta por
     * delante. Sólo plegada, que enseña una; desplegada, mover una línea la sacaría de la
     * columna de las demás. [matched] distingue el código del cuerpo, que se resalta, del
     * de un bloque anclado, que no es lo que se buscó.
     *
     * **El recuadro lleva aire y un botón de copiar** (2.32.0): una columna de [Run.PAD] a cada
     * lado, una línea baja de relleno arriba y abajo —si caben, que plegada no— y sitio en
     * la primera línea para el botón de la esquina, que no puede tapar código: si esa línea es
     * larga se recorta antes que las demás, y si el bloque es corto se ensancha. Las líneas
     * siguen midiendo todas lo mismo, que es lo que las junta en un recuadro.
     */
    private fun codeLines(
        block: DetailBlock.Code,
        available: Int,
        budget: Int,
        from: Int = 0,
        matched: Boolean = false,
        window: Boolean = false,
    ): TitleWrap.Fit {
        val background = codeColor
        val style = if (background == null) {
            SimpleTextAttributes.REGULAR_ATTRIBUTES
        } else {
            SimpleTextAttributes(background, null, null, SimpleTextAttributes.STYLE_PLAIN or SimpleTextAttributes.STYLE_OPAQUE)
        }
        val column = measureCode("m").coerceAtLeast(1)
        // La primera y la última columna son del relleno, no del código.
        val columns = if (available > 0) (available / column).coerceAtLeast(MIN_CODE_COLUMNS) - 2 else Int.MAX_VALUE
        val framed = budget >= FRAMED_BUDGET
        val shown = block.lines.drop(from).take(if (framed) budget - 2 else budget)
        // Lo que ocupa el botón, en columnas: el recuadro se mide en caracteres.
        val button = (CODE_COPY_ICON.iconWidth + 2 * JBUI.scale(CODE_COPY_PAD)) / column + 1
        val width = minOf(maxOf(block.lines.maxOf { it.length }, shown.firstOrNull().orEmpty().length + button), columns)
        val copy = block.source
        val code = shown.mapIndexed { index, line ->
            val room = if (index == 0) (width - button).coerceAtLeast(1) else width
            val text = when {
                line.length <= room -> line
                window -> shifted(line, room)
                else -> line.take(room - 1) + TitleWrap.ELLIPSIS
            }
            val corner = copy.takeIf { index == 0 && !framed }
            listOf(Run(Run.PAD + text.padEnd(width) + Run.PAD, style, matched = matched, code = true, copy = corner))
        }
        fun filler(corner: String?) = listOf(Run(" ".repeat(width + 2), style, code = true, filler = true, copy = corner))
        val lines = if (framed) listOf(filler(copy)) + code + listOf(filler(null)) else code
        return TitleWrap.Fit(lines, block.lines.size > shown.size || shown.any { it.length > width })
    }

    /**
     * Una línea de código que no cabe en [width] columnas, recortada de forma que se vea su
     * primera coincidencia: por detrás si ya se ve, y si no, también por delante. Se ven las
     * `width - 1` primeras columnas; la última es para los puntos suspensivos.
     */
    private fun shifted(line: String, width: Int): String {
        val hit = TermHits.find(line, searchTerms).firstOrNull()
        if (hit == null || hit.last < width - 1 || hit.first == 0) return line.take(width - 1) + TitleWrap.ELLIPSIS
        val shift = minOf(hit.last + 3 - width, hit.first)
        val text = TitleWrap.ELLIPSIS + line.substring(shift)
        return if (text.length >= width) text.take(width - 1) + TitleWrap.ELLIPSIS else text.padEnd(width)
    }

    /**
     * Los bloques anclados de la tarjeta desplegada (2.15.0), detrás del cuerpo: por cada
     * ancla de varias líneas, su ficha —`Auth.kt:42-58`, que se pulsa y lleva al código
     * como la de la línea de distintivos— y debajo el código **de hoy**, con el recuadro de
     * un bloque entre vallas del cuerpo. Si el bloque es más largo de lo que se lee, una
     * línea gris dice cuánto queda.
     *
     * Un ancla de una línea no pinta nada aquí: su línea cabe en el tooltip de la ficha. Y
     * un bloque que aún se está leyendo tampoco —ni un hueco—: llega enseguida y
     * [CardSnippets] avisa para rehacer la altura.
     */
    private fun anchorLines(task: Task, available: Int, room: Int): TitleWrap.Fit {
        val source = snippets ?: return NOTHING
        val out = mutableListOf<List<Run>>()
        var clipped = false
        for (anchor in task.anchors) {
            if (!anchor.isRange || anchor.path in brokenAnchors) continue
            val snippet = source.snippetOf(anchor)?.takeIf { it.lines.isNotEmpty() } ?: continue
            // La ficha y al menos una línea de código, o no merece la pena empezar.
            if (room - out.size < 2) {
                clipped = true
                break
            }
            out += ellipsize(listOf(Run(anchor.label, ANCHOR_STYLE, tag = BlockCaption(anchor))), available).lines
            val code = codeLines(DetailBlock.Code(snippet.lines, source = snippet.source), available, room - out.size)
            out += code.lines
            clipped = clipped || code.clipped
            if (snippet.hidden > 0 && room - out.size > 0) {
                out += listOf(Run(TasklaneBundle.message("toolwindow.row.anchor.more", snippet.hidden), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES))
            }
        }
        return TitleWrap.Fit(out, clipped)
    }

    /**
     * Una línea del cuerpo, con **sus enlaces pulsables** (2.3.0).
     *
     * Hasta la 2.2 el cuerpo se pintaba como texto gris a secas y un enlace de ahí sólo
     * se abría desde el contador de la línea de distintivos: en una tarjeta desplegada
     * con la URL delante de los ojos, pulsarla no hacía nada. Ahora sale igual que los
     * del título —un [Run] con su [TaskLink], con el color de enlace sobre el gris— y el
     * clic se resuelve por el mismo camino. El contador sigue: es el que abre la lista
     * de todos.
     */
    private fun bodyRuns(text: DetailBlock.Text, style: SimpleTextAttributes): List<Run> {
        val links = text.links
        val check = text.check
        val base = if (check?.checked == true) checkedStyle(style) else style
        // Pasa por el resaltado de la búsqueda como el título (2.20.0): es donde se ve por
        // qué ha salido una tarea que no lo dice en el título.
        val runs = if (links.isEmpty()) markdownRuns(text.text, base, matched = true)
        else markdownRuns(text.text, base, matched = true) { index -> links.firstOrNull { it.range.first == index } }
        return if (check == null) runs else listOf(checkRun(check)) + runs
    }

    /**
     * La casilla de una línea de lista de comprobación (2.11.0), como un tramo más que se
     * pulsa: su etiqueta es la casilla, y quien atiende el clic —[RowClicks]— escribe o
     * quita la `x` en el cuerpo.
     *
     * Desde la 2.11.1 el tramo es sólo un **sitio**: su texto no se pinta, [appendRuns] lo
     * convierte en el icono de la línea —[CheckBoxIcon], del tamaño que haga falta y no
     * del que dé la fuente— y [measure] le da el ancho del icono. Sigue siendo un tramo
     * para que envolver, seleccionar y copiar cuenten con él sin saber que es un icono;
     * sale siempre el primero de su línea, que es el único sitio donde cabe un icono.
     */
    private fun checkRun(check: CheckBox): Run {
        val task = pendingTask
        val tag = if (task == null) null else CheckTag(task, check.offset)
        return Run(if (check.checked) CHECKED else UNCHECKED, CHECK_STYLE, tag = tag)
    }

    /** Lo marcado se tacha y se apaga, como una tarea cerrada: está hecho. */
    private fun checkedStyle(base: SimpleTextAttributes): SimpleTextAttributes =
        SimpleTextAttributes(base.style or SimpleTextAttributes.STYLE_STRIKEOUT, JBColor.GRAY)

    /**
     * El título, troceado por el énfasis Markdown que lleve y por los enlaces que
     * caigan dentro.
     *
     * Cada tramo de enlace sale como **un** [Run] con su [TaskLink]: es lo que
     * permite resolver el clic con `getFragmentTagAt` sin volver a medir texto ni
     * recalcular posiciones. Hasta la 2.17 ese tramo no pasaba por el resaltado de la
     * búsqueda —la API de la plataforma que resaltaba no admitía etiqueta—; desde la
     * 2.20.0 el resaltado es propio y cada trozo lleva la etiqueta del enlace. Ver [marked].
     */
    private fun titleRuns(task: Task, style: SimpleTextAttributes): List<Run> {
        val title = task.title
        // Una tarea que es sólo una captura no tiene título que pintar: enseñar el
        // SHA sería peor que no enseñar nada. Ver `Task.titleRange`.
        if (title.isNotEmpty() && ImageRefParser.strip(title).isBlank()) {
            return listOf(
                Run(TasklaneBundle.message("editor.image.folded"), SimpleTextAttributes.GRAYED_ATTRIBUTES),
            )
        }
        val links = task.titleLinks
        // Un título que es una casilla —la tarea **es** la lista— la pinta como tal y sin
        // la marca delante: es lo que en la 1.0.0 salía como `- [ ]` en crudo.
        val check = task.titleCheck
        if (check != null) {
            val cut = check.text.coerceIn(0, title.length)
            val shifted = links.mapNotNull { link ->
                if (link.range.first < cut) null else link.copy(range = (link.range.first - cut)..(link.range.last - cut))
            }
            val base = if (check.checked) checkedStyle(style) else style
            return listOf(checkRun(check)) + markdownRuns(title.substring(cut), base, matched = true) { index ->
                shifted.firstOrNull { it.range.first == index }
            }
        }
        return markdownRuns(title, style, matched = true) { index ->
            links.firstOrNull { it.range.first == index }
        }
    }

    /**
     * [text] repartido en tramos con el estilo con el que se pinta cada uno.
     *
     * **Las marcas de Markdown no llegan a la fila.** Hasta la `0.7.0` sí: quien
     * escribía una tarea con el botón de negrita del diálogo la veía luego en la
     * lista como `**algo**`, con los asteriscos puestos. El troceado lo hace
     * [InlineMarkdown], que devuelve rangos del original y no texto ya cortado, y
     * eso es justo lo que permite cruzarlo aquí con los enlaces —que también vienen
     * en coordenadas del original— sin recalcular ni un desplazamiento.
     *
     * Los índices que ninguna [InlineMarkdown.Span] cubre son las marcas: se saltan,
     * y por eso desaparecen. Los tramos seguidos con el mismo énfasis se juntan en un
     * [Run], que es lo que le devuelve al resaltado de la búsqueda frases enteras
     * que casar en vez de letras sueltas.
     */
    private fun markdownRuns(
        text: String,
        base: SimpleTextAttributes,
        matched: Boolean = false,
        linkAt: (Int) -> TaskLink? = { null },
    ): List<Run> {
        if (text.isEmpty()) return emptyList()

        val emphasis = arrayOfNulls<InlineMarkdown.Emphasis>(text.length)
        for (span in InlineMarkdown.parse(text)) {
            for (index in span.range) emphasis[index] = span.emphasis
        }

        val runs = mutableListOf<Run>()
        val pending = StringBuilder()
        var current: InlineMarkdown.Emphasis? = null

        fun flush() {
            if (pending.isEmpty()) return
            // El fondo del código en línea no puede acabar justo en la letra (2.32.0).
            val text = if (current?.code == true) "${Run.PAD}$pending${Run.PAD}" else pending.toString()
            runs += Run(text, emphasize(base, current), matched = matched)
            pending.setLength(0)
        }

        var index = 0
        while (index < text.length) {
            val link = linkAt(index)
            if (link != null) {
                flush()
                current = null
                runs += Run(link.display, linkStyle(base), link, matched = matched)
                index = link.range.last + 1
                continue
            }
            val at = emphasis[index]
            if (at == null) {
                // Una marca: cuenta para el estilo de lo que viene, no para lo que se pinta.
                index++
                continue
            }
            if (at != current) {
                flush()
                current = at
            }
            pending.append(text[index])
            index++
        }
        flush()
        return runs
    }

    /**
     * El estilo de la fila con el énfasis encima. Se suma y no se sustituye: una
     * tarea cerrada con una palabra en negrita tiene que salir tachada **y** en
     * negrita, no una cosa o la otra.
     */
    private fun emphasize(base: SimpleTextAttributes, emphasis: InlineMarkdown.Emphasis?): SimpleTextAttributes {
        if (emphasis == null || emphasis == InlineMarkdown.Emphasis.NONE) return base
        var style = base.style
        if (emphasis.bold) style = style or SimpleTextAttributes.STYLE_BOLD
        if (emphasis.italic) style = style or SimpleTextAttributes.STYLE_ITALIC
        if (emphasis.strike) style = style or SimpleTextAttributes.STYLE_STRIKEOUT

        // El código no puede cambiar de familia: `SimpleColoredComponent` deriva la
        // fuente del estilo del atributo, y ahí no hay nombre que poner. Se distingue
        // por el fondo, que además es como se ve en cualquier visor de Markdown.
        val background = codeColor.takeIf { emphasis.code }
            ?: return if (style == base.style) base else SimpleTextAttributes(style, base.fgColor)
        return SimpleTextAttributes(background, base.fgColor, null, style or SimpleTextAttributes.STYLE_OPAQUE)
    }

    private fun appendRuns(tree: JTree, target: SimpleColoredComponent, runs: List<Run>) {
        // Sólo se llama con líneas de tarjeta, así que el icono de la línea es de la
        // casilla o de nadie.
        target.icon = null
        lineChecks.remove(target)
        for ((run, hit) in marked(runs)) {
            when {
                run.style === CHECK_STYLE -> {
                    target.icon = if (run.text == CHECKED) CheckBoxIcon.CHECKED else CheckBoxIcon.UNCHECKED
                    run.tag?.let { lineChecks[target] = it }
                }
                // Con el estilo de coincidencia de la plataforma, que es el que se ve bien en
                // los dos temas y sobre una fila seleccionada. El trozo de un enlace sigue
                // llevando su enlace: resaltado, se pulsa igual.
                hit -> target.append(run.text, hitStyle(tree, run.style), run.link ?: run.tag)
                run.link != null -> target.append(run.text, run.style, run.link)
                run.tag != null -> target.append(run.text, run.style, run.tag)
                else -> target.append(run.text, run.style)
            }
        }
    }

    /**
     * La línea [runs] partida por donde casa la búsqueda, y cada trozo con si casa (2.20.0).
     *
     * Hasta la 2.17 esto lo hacía el matcher de la plataforma tramo a tramo: con acentos
     * —`autenticacion` encontraba `autenticación` y no la resaltaba—, con el texto libre
     * entero como un solo patrón y sin poder cruzar de un tramo a otro. Ahora se casa la
     * línea entera con [TermHits], que sigue las reglas del índice, y sólo se resalta dentro
     * de lo que es texto de la tarea —`matched`—: no la fecha, ni la ficha de un bloque.
     */
    private fun marked(runs: List<Run>): List<Pair<Run, Boolean>> {
        val terms = searchTerms
        if (terms.isEmpty() || runs.none { it.matched }) return runs.map { it to false }
        val hits = TermHits.find(runs.joinToString("") { it.text }, terms)
        if (hits.isEmpty()) return runs.map { it to false }

        val out = ArrayList<Pair<Run, Boolean>>(runs.size + 2 * hits.size)
        var at = 0
        for (run in runs) {
            val start = at
            at += run.text.length
            if (!run.matched || run.style === CHECK_STYLE) {
                out += run to false
                continue
            }
            var cursor = 0
            for (hit in hits) {
                val from = (hit.first - start).coerceIn(0, run.text.length)
                val to = (hit.last + 1 - start).coerceIn(0, run.text.length)
                if (from >= to) continue
                if (from > cursor) out += run.withText(run.text.substring(cursor, from)) to false
                out += run.withText(run.text.substring(from, to)) to true
                cursor = to
            }
            if (cursor == 0) out += run to false
            else if (cursor < run.text.length) out += run.withText(run.text.substring(cursor)) to false
        }
        return out
    }

    /** El de `SpeedSearchUtil`: el estilo del tramo con la marca de coincidencia encima. */
    private fun hitStyle(tree: JTree, base: SimpleTextAttributes): SimpleTextAttributes =
        SimpleTextAttributes(
            base.bgColor ?: RenderingUtil.getSelectionBackground(tree),
            base.fgColor,
            null,
            base.style or SimpleTextAttributes.STYLE_SEARCH_MATCH,
        )

    // --------------------------------------------------- selección de texto: pintado

    /**
     * La tarjeta con el tramo seleccionado marcado, si la selección es de esta tarea.
     *
     * El resalte se pinta como **fondo de los caracteres**, partiendo los tramos por
     * los bordes de la selección, y no como un rectángulo encima. Es el mismo truco
     * del fondo de los tramos de código, y tiene la misma ventaja: quien coloca los
     * píxeles es el componente que pinta las letras, así que el resalte no se puede
     * desalinear del texto por mucho que cambien la fuente o el tema.
     *
     * El color sale de la **letra** y no de una constante: así contrasta tanto sobre
     * la tarjeta como sobre una fila seleccionada, que ya trae su propio fondo. Es
     * translúcido, de modo que lo que se lee debajo sigue siendo el texto.
     *
     * Los límites se recortan a lo que hay: entre el arrastre y el repintado la tarea
     * puede haber cambiado de texto, y una posición vieja no debe tirar la fila.
     */
    private fun highlighted(
        tree: JTree,
        task: Task,
        card: List<List<Run>>,
        selected: Boolean,
    ): List<List<Run>> {
        val text = selection?.takeIf { it.id == task.id && !it.isEmpty } ?: return card
        val from = text.from
        val to = text.to
        val background = ColorUtil.withAlpha(RenderingUtil.getForeground(tree, selected), SELECTION_ALPHA)
        return card.mapIndexed { index, runs ->
            if (index < from.line || index > to.line) {
                runs
            } else {
                select(
                    runs,
                    if (index == from.line) from.offset else 0,
                    if (index == to.line) to.offset else Int.MAX_VALUE,
                    background,
                )
            }
        }
    }

    /**
     * Parte [runs] por los caracteres [start] y [end] y pinta el trozo de en medio
     * sobre [background].
     *
     * El trozo seleccionado sale del resaltado de la búsqueda —`matched = false`—: el
     * resaltado de la plataforma pone su propio fondo y se comería el de la selección,
     * y dentro de lo que el usuario acaba de marcar el subrayado ya no dice nada.
     */
    private fun select(runs: List<Run>, start: Int, end: Int, background: Color): List<Run> {
        val out = mutableListOf<Run>()
        var at = 0
        for (run in runs) {
            val text = run.text
            // La casilla es un icono: no se parte ni se le pone fondo.
            if (run.style === CHECK_STYLE) {
                at += text.length
                out += run
                continue
            }
            val from = (start - at).coerceIn(0, text.length)
            val to = (end - at).coerceIn(0, text.length)
            at += text.length
            if (from >= to) {
                out += run
                continue
            }
            if (from > 0) out += run.withText(text.substring(0, from))
            out += Run(
                text.substring(from, to),
                selectedStyle(run.style, background),
                run.link,
                code = run.code,
                tag = run.tag,
                filler = run.filler,
                copy = run.copy,
            )
            if (to < text.length) out += run.withText(text.substring(to))
        }
        return out
    }

    /** El estilo del tramo con el fondo de la selección encima. Conserva el resto. */
    private fun selectedStyle(base: SimpleTextAttributes, background: Color): SimpleTextAttributes =
        SimpleTextAttributes(
            background,
            base.fgColor,
            base.waveColor,
            base.style or SimpleTextAttributes.STYLE_OPAQUE,
        )

    /** Un enlace en una tarea cerrada sigue tachado: el estilo de enlace no lo reabre. */
    private fun linkStyle(base: SimpleTextAttributes): SimpleTextAttributes =
        if (base.style and SimpleTextAttributes.STYLE_STRIKEOUT == 0) {
            SimpleTextAttributes.LINK_ATTRIBUTES
        } else {
            SimpleTextAttributes(
                SimpleTextAttributes.STYLE_STRIKEOUT or SimpleTextAttributes.STYLE_UNDERLINE,
                SimpleTextAttributes.LINK_ATTRIBUTES.fgColor,
            )
        }

    // ------------------------------------------------------- línea de distintivos

    /**
     * Copia, vencimiento, etiquetas, repositorio y estado.
     *
     * Los contadores de enlaces e imágenes van aparte, en [renderDetail]. Cada
     * distintivo es su propio componente justo para poder llevar su icono: un
     * [SimpleColoredComponent] sólo tiene uno.
     */
    private fun renderChips(tree: JTree, node: TaskNode, selected: Boolean) {
        val task = node.task
        val foreground = RenderingUtil.getForeground(tree, selected)
        var next = 0
        fun chip(
            text: String,
            icon: javax.swing.Icon?,
            attributes: SimpleTextAttributes,
            /** Sólo los distintivos que se pueden pulsar la llevan. Ver [hotspotAt]. */
            tag: Any? = null,
            /** El de la pastilla, sólo en las etiquetas. Ver [Badge]. */
            fill: Color? = null,
        ) {
            val chip = chips.getOrNull(next++) ?: return
            chip.clear()
            chip.icon = icon
            chip.fill = fill
            chip.foreground = foreground
            chip.append(text, attributes, tag)
            chip.isVisible = true
        }

        // La prioridad va en **todas** las tarjetas, también en las de la de fábrica.
        // Mientras fue un distintivo de sólo lectura, la de fábrica se callaba: sería
        // la misma palabra repetida en toda la lista y la franja de la izquierda ya
        // lleva el color. Desde que **se pulsa** —abre la lista de prioridades—
        // callarla es esconder el control, y justo en las tarjetas que nadie ha tocado
        // todavía, que son las que más se cambian de prioridad.
        //
        // La etiqueta es la prioridad misma, igual que la del ancla es su
        // [CodeAnchor]; quien atiende el clic la reconoce en [hotspotAt].
        //
        // Desde la 2.31.0 es una pastilla rellena con su color, la misma que deja un
        // `!!!` en el diálogo: hasta entonces era un punto y el nombre en gris, y la
        // prioridad era lo único de la tarjeta que se leía distinto en cada sitio. Si no
        // cabe, se queda el punto, que es el mismo color.
        val priority = config.priorityOrDefault(task.priorityId)
        val look = look(TagColor(priority.colorLight, priority.colorDark))
        if (task.isNote) drop(priorityChip, priorityIcon)
        else keep(priorityChip, priorityIcon, priority.name, PriorityDot.chip(priority), look.style, priority, foreground, look.fill)

        // A subtask is listed under its parent whatever its state, so the tab no longer says
        // which one it is. Only when it differs: repeating the tab's name says nothing.
        val state = config.stateOrDefault(task.stateId)
        val named = !task.isNote && (node.isSubtask || picking) && state.id != listState
        // In a narrow window only its icon stays: it is what tells a subtask in progress apart.
        if (named) {
            keep(stateChip, stateIcon, state.name, StateIcons.of(state, config.states), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES, state, foreground)
        } else {
            drop(stateChip, stateIcon)
        }

        // El sitio del código, detrás de la prioridad. Se pinta con el color de enlace
        // porque se pulsa como un enlace: lo que parece pulsable, lo es.
        //
        // Rota (2.13.0), tachada y con el icono de aviso en vez del de fichero: el mismo
        // ancho, porque en la ventana estrecha no hay sitio para una palabra más, y el
        // icono es lo que queda cuando el distintivo se encoge. Se sigue pudiendo pulsar
        // —avisa de que el fichero no está— y el tooltip dice por qué.
        anchorChips.indices.forEach { index ->
            val anchor = task.anchors.getOrNull(index)
            when {
                anchor == null -> drop(anchorChips[index], anchorIcons[index])
                anchor.path in brokenAnchors ->
                    keep(anchorChips[index], anchorIcons[index], anchor.label, AllIcons.General.Warning, BROKEN_ANCHOR_STYLE, anchor, foreground)

                else -> keep(anchorChips[index], anchorIcons[index], anchor.label, AllIcons.FileTypes.Any_type, ANCHOR_STYLE, anchor, foreground)
            }
        }
        // Más anclas de las que tienen sitio garantizado: se cuentan, y se ven abriendo la tarea.
        (task.anchors.size - MAX_ANCHORS).takeIf { it > 0 }?.let {
            chip("+$it", AllIcons.FileTypes.Any_type, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
        }

        // El vencimiento lleva calendario propio: `AllIcons` no trae ninguno, y sin él
        // hacía falta escribir «Due» delante para que una fecha suelta no se
        // confundiera con la de modificación, que va justo al lado.
        task.dueDate?.let { due ->
            val style = if (task.isOverdue(now())) {
                SimpleTextAttributes(SimpleTextAttributes.STYLE_SMALLER, JBColor.RED)
            } else {
                SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES
            }
            chip(formatDate(due), TasklaneIcons.Calendar, style)
        }

        // Cuántas casillas van marcadas (2.11.0): plegada, la tarjeta enseña una línea
        // del cuerpo, y una lista de ocho se quedaría en la primera casilla.
        task.checklist.takeIf { it.second > 0 }?.let { (done, total) ->
            chip("$CHECKED$done/$total", null, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
        }

        // Se pulsan (P30): filtran la lista por la etiqueta. Desde la 2.29.0 son pastillas
        // rellenas con su color —antes el color iba sólo en la letra— y grises si no lo
        // tienen: el color sigue siendo la excepción que se busca con la vista. Ver [TagPill].
        for (tag in task.tags) {
            val look = look(config.tagColor(tag))
            chip("#$tag", null, look.style, TagChip(tag), look.fill)
        }

        chip(formatDate(task.completedAt ?: task.updatedAt), null, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)

        if (task.repo != activeRepo) {
            repoNames[task.repo]?.let { chip(it, null, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES) }
        }
        if (showStateName && !task.isNote && !named) {
            chip(config.stateOrDefault(task.stateId).name, null, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
        }

        copyButton.isVisible = !picking
        if (picking) {
            iconTags.remove(copyButton)
        } else {
            copyButton.clear()
            copyButton.icon = AllIcons.Actions.Copy
            copyButton.foreground = foreground
            iconTags[copyButton] = CopyTask(task)
        }

        for (index in next until chips.size) chips[index].isVisible = false
        // La prioridad está en todas: la línea también.
        meta.isVisible = true
    }

    /** See [subtaskChip]. In the regular text color and not in gray: it is a control. */
    private fun renderSubtasks(tree: JTree, node: TaskNode, selected: Boolean) {
        val progress = node.childProgress?.takeIf { it.total > 0 } ?: return drop(subtaskChip, subtaskIcon)
        val path = TreePath(node.path)
        val open = tree.isExpanded(path)
        val tag = SubtasksTag(path, progress, open)
        // The whole counter answers, also the gap between the arrow and the number.
        iconTags[subtaskChip] = tag
        keep(
            subtaskChip,
            subtaskIcon,
            "${progress.done}/${progress.total}",
            if (open) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight,
            SimpleTextAttributes(SimpleTextAttributes.STYLE_SMALLER, null),
            tag,
            RenderingUtil.getForeground(tree, selected),
        )
    }

    /** La letra y el relleno de la pastilla de [color]. Ver [tagLooks]. */
    private fun look(color: TagColor?): TagLook = tagLooks.getOrPut(color) {
        TagLook(SimpleTextAttributes(SimpleTextAttributes.STYLE_SMALLER, TagPill.text(color)), TagPill.fill(color))
    }

    /**
     * Rellena un distintivo que no se cae y su gemelo de sólo icono. Ver [priorityChip].
     * Con [fill] el entero es una pastilla sin icono: el icono queda para el gemelo.
     */
    private fun keep(
        full: Badge,
        compact: Badge,
        text: String,
        icon: javax.swing.Icon,
        attributes: SimpleTextAttributes,
        tag: Any,
        foreground: Color,
        fill: Color? = null,
    ) {
        full.clear()
        full.icon = icon.takeIf { fill == null }
        full.fill = fill
        full.foreground = foreground
        full.append(text, attributes, tag)
        full.isVisible = true
        compact.clear()
        compact.icon = icon
        compact.isVisible = true
        iconTags[compact] = tag
    }

    private fun drop(full: SimpleColoredComponent, compact: SimpleColoredComponent) {
        full.isVisible = false
        compact.isVisible = false
        iconTags.remove(compact)
    }

    /**
     * El marcador y el menú de la fila, y debajo el botón de estado y el asa.
     *
     * El marcador encendido se ve siempre: es el estado de la tarea, no un botón que
     * aparezca al pasar por encima. Apagado, el menú, el botón de estado y el asa sólo
     * bajo el ratón, que es cuando se pueden pulsar.
     *
     * Lo que **no** se hace es esconderlos: ocupan su sitio siempre, con un icono
     * vacío cuando no toca. Escondiéndolos, el título recuperaría esos píxeles y una
     * frase que cabe justa en una línea se partiría en dos al pasar el ratón por
     * encima — la fila entera dando un salto por acercarse a ella.
     */
    private fun renderActions(task: Task, hovered: Boolean, subtask: Boolean) {
        bookmarkActive = task.bookmarked || hovered
        menuActive = hovered
        bookmark.icon = when {
            task.bookmarked -> BOOKMARK_ON
            hovered -> BOOKMARK_OFF
            else -> EmptyIcon.ICON_16
        }
        more.icon = if (hovered) AllIcons.Actions.More else EmptyIcon.ICON_16
        // Una nota no tiene estado al que pasar: el botón no se enciende ni se pulsa.
        stateActive = hovered && !task.isNote
        state.icon = if (stateActive) StateIcons.of(config.stateOrDefault(task.stateId), config.states) else EmptyIcon.ICON_16
        // Subtasks order themselves by priority and date: a grip there would promise a place
        // the list is not going to respect. On the board it still carries them to a column.
        val grab = (reorderable && !subtask) || movable
        gripActive = grab
        grip.icon = if (grab && hovered) AllIcons.General.Drag else EmptyIcon.ICON_16
        grip.isVisible = grab
        handles.isVisible = true
        // El hueco del desplegable se reserva ya, aunque quién lo enciende sea
        // [showExpandIcon] más tarde: el ancho que le queda al texto se mide con esta
        // fila puesta, y decidirlo después de envolver cambiaría el resultado de la
        // medida que lo decidió.
        expandActive = false
        expand.icon = EmptyIcon.ICON_16
        actions.isVisible = !picking
        handles.isVisible = !picking
    }

    /**
     * El botón de desplegar la tarjeta.
     *
     * Desplegada se ve **siempre**: es estado, y esconderlo dejaría una tarjeta larga
     * sin forma evidente de volver a cerrarla. Plegada aparece sólo bajo el ratón,
     * como el menú, y sólo si [hidden] —una tarjeta que ya se ve entera no tiene nada
     * que desplegar, y un botón que no hace nada es peor que ninguno—.
     */
    private fun showExpandIcon(open: Boolean, hidden: Boolean, hovered: Boolean) {
        expandable = open || hidden
        expandActive = expandable && (open || hovered)
        expand.icon = when {
            !expandActive -> EmptyIcon.ICON_16
            open -> AllIcons.General.ArrowUp
            else -> AllIcons.General.ArrowDown
        }
    }

    /**
     * Los contadores de enlaces e imágenes. El de enlaces funciona esté donde esté el
     * enlace dentro del cuerpo, así que nunca hace falta entrar a editar para abrir uno
     * que viva en el detalle.
     *
     * El de imágenes también se pulsa (2.6.0): amplía las capturas de la tarea sin
     * desplegar la tarjeta ni abrir el diálogo. Cada contador responde entero, número e
     * icono: ver [tagIn].
     */
    private fun renderDetail(tree: JTree, task: Task, selected: Boolean) {
        val foreground = RenderingUtil.getForeground(tree, selected)
        fun count(target: Badge, count: Int, icon: javax.swing.Icon, tag: Any) {
            target.clear()
            target.isVisible = count > 0
            if (count == 0) return
            target.icon = icon
            target.foreground = foreground
            target.append(count.toString(), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES, tag)
        }
        count(linkCount, task.links.size, TasklaneIcons.FormatLink, LINKS)
        // Desplegada, las capturas están ahí abajo a la vista: repetir «3 🏞» justo
        // encima de ellas no cuenta nada que no se esté viendo ya.
        count(imageCount, if (pendingImagesShown) 0 else task.attachments.size, TasklaneIcons.FormatImage, IMAGES)
    }

    // ------------------------------------------------------------------ medida de la fila

    /**
     * Nunca más ancha que el hueco visible.
     *
     * La tarjeta se mide por trozos y uno de ellos no sabe encogerse: la línea de
     * distintivos pide el ancho de **todos** los suyos aunque al colocarlos vaya a
     * dejar fuera los que no quepan. Con unas cuantas etiquetas eso devolvía una fila
     * más ancha que la tool window, y el árbol crece hasta la fila más ancha que
     * tenga: la plataforma daba entonces por recortadas todas las tarjetas y al pasar
     * el ratón sacaba su ventanita de «fila completa» por fuera del panel, con los
     * botones de la derecha dentro. Ir a pulsarlos sacaba el ratón de la fila y la
     * ventanita se cerraba antes de llegar.
     *
     * El tope se pone aquí y no en cada trozo porque la regla es una sola —la tarjeta
     * ocupa lo que se ve— y así vale también para el trozo que pida de más mañana.
     * Recortada la medida, el que sobra se queda fuera por su cuenta: [ChipRow] ya
     * deja de colocar lo que no cabe, y lo hace por orden de importancia.
     */
    override fun getPreferredSize(): Dimension {
        val size = super.getPreferredSize()
        return if (widthLimit in 1 until size.width) Dimension(widthLimit, size.height) else size
    }


    // ------------------------------------------------------------------ pintado

    /**
     * La tarjeta: fondo redondeado y, recortada por él, la franja de prioridad.
     *
     * Seleccionada o bajo el ratón no se pinta fondo —lo pone el árbol— pero sí la
     * franja: es lo que identifica la prioridad y desaparecería justo en la fila que se
     * está mirando.
     */
    override fun paintComponent(g: Graphics) {
        val card = cardColor
        if (card != null) {
            val g2 = g.create() as Graphics2D
            try {
                GraphicsUtil.setupAAPainting(g2)
                val gap = JBUI.scale(CARD_GAP)
                val arc = JBUI.scale(CARD_ARC).toFloat()
                val shape = RoundRectangle2D.Float(
                    0f,
                    gap.toFloat(),
                    width.toFloat(),
                    (height - gap * 2).coerceAtLeast(1).toFloat(),
                    arc,
                    arc,
                )
                // Seleccionada o bajo el ratón, el fondo lo pone el árbol: ver la nota
                // de la clase.
                if (!pendingSelected && !pendingHovered) {
                    g2.color = card
                    g2.fill(shape)
                }
                stripeColor?.let { color ->
                    g2.clip(shape)
                    g2.color = color
                    g2.fillRect(0, gap, JBUI.scale(STRIPE), (height - gap * 2).coerceAtLeast(1))
                }
            } finally {
                g2.dispose()
            }
        }
        super.paintComponent(g)
    }

    /**
     * El fondo de la tarjeta, derivado del del propio árbol: un tono más claro en los
     * temas oscuros y uno más oscuro en los claros. Calcularlo así —y no fijar dos
     * colores— es lo que hace que se vea en cualquier tema, incluidos los de terceros.
     */
    private fun cardColorFor(tree: JTree): Color {
        val background = RenderingUtil.getBackground(tree)
        return if (ColorUtil.isDark(background)) ColorUtil.brighter(background, 1) else ColorUtil.darker(background, 1)
    }

    /** Lo mismo un paso más allá: el recuadro del código tiene que verse sobre la tarjeta. */
    private fun codeColorFor(tree: JTree): Color {
        val background = RenderingUtil.getBackground(tree)
        return if (ColorUtil.isDark(background)) ColorUtil.brighter(background, 3) else ColorUtil.darker(background, 3)
    }

    // ------------------------------------------------------------------- medida

    /**
     * Los píxeles que le quedan al texto de una fila: el ancho visible del árbol
     * menos la sangría de su nivel, la franja de prioridad y la casilla.
     *
     * Se mide contra el *viewport* y no contra el árbol porque el árbol crece hasta
     * la fila más ancha; usar su ancho haría que una fila larga ensanchara el árbol,
     * lo que a su vez le daría más sitio para no envolverse. La sangría se calcula
     * desde el nivel del nodo y no con `getRowBounds`, que durante la medida de las
     * filas devuelve el resultado anterior o ninguno.
     */
    private fun availableWidth(tree: JTree, node: TaskNode): Int {
        val total = visibleWidth(tree)
        if (total <= 0) return 0

        val indent = indentOf(tree, node)
        val insets = border?.getBorderInsets(this)
        val stripe = insets?.left ?: 0
        // `threeStateCheckBox` y no `checkbox`: el accesor viejo está deprecado y el
        // verificador del Marketplace lo cuenta. Es el mismo componente.
        val box = threeStateCheckBox.let { if (it.isVisible) it.preferredSize.width else 0 }
        val right = (insets?.right ?: 0) + if (actions.isVisible) actions.preferredSize.width else 0
        return total - indent - stripe - box - right - JBUI.scale(MARGIN)
    }

    /**
     * Lo que el árbol sangra a [node] por su nivel.
     *
     * `depthOffset` de `BasicTreeUI` con raíz oculta y sin manecillas: la sangría de un
     * nodo de nivel 1 es cero, y la de una tarea dentro de una cabecera de grupo, un
     * escalón.
     */
    private fun indentOf(tree: JTree, node: DefaultMutableTreeNode?): Int {
        val ui = tree.ui as? BasicTreeUI
        val step = (ui?.leftChildIndent ?: 0) + (ui?.rightChildIndent ?: 0)
        return step * ((node?.level ?: 1) - 1).coerceAtLeast(0)
    }

    /**
     * El hueco que se ve del árbol: el del viewport si está dentro de uno, y si no el
     * suyo. Contra el viewport y no contra el árbol porque el árbol crece hasta la
     * fila más ancha, y medir contra lo que ya ha crecido nunca dejaría de crecer.
     */
    private fun visibleWidth(tree: JTree): Int =
        (tree.parent as? JViewport)?.width?.takeIf { it > 0 } ?: tree.width

    /**
     * El ancho de un tramo con la fuente que le tocará al pintarlo.
     *
     * Repite la derivación de fuente de `SimpleColoredComponent` —estilo del atributo
     * y tamaño reducido si es de los pequeños— porque es la única forma de que la
     * medida y el pintado coincidan; medirlo todo con la fuente base cortaría las
     * líneas donde no toca en cuanto la fila mezcla tamaños.
     */
    private fun measure(text: String, style: SimpleTextAttributes): Int {
        if (style === CHECK_STYLE) return CheckBoxIcon.UNCHECKED.iconWidth + textRenderer.iconTextGap
        val base = textRenderer.font ?: return 0
        val size = if (style.isSmaller) UIUtil.getFontSize(UIUtil.FontSize.SMALL) else base.size.toFloat()
        val font = base.deriveFont(style.fontStyle and (Font.BOLD or Font.ITALIC), size)
        return textRenderer.getFontMetrics(font).stringWidth(text)
    }

    /** Lo mismo para un tramo: los de código se miden con la fuente con que se pintan. */
    private fun widthOf(run: Run, text: String): Int =
        if (run.code) measureCode(text) else measure(text, run.style)

    private fun measureCode(text: String): Int {
        val base = textRenderer.font ?: return 0
        return textRenderer.getFontMetrics(codeFontFor(base)).stringWidth(text)
    }

    /**
     * La fuente del editor al tamaño de la de la lista. La del editor y no una
     * `Monospaced` cualquiera porque es la que el usuario eligió para leer código, y a
     * su tamaño porque un bloque que sale más grande que el texto de al lado grita.
     */
    private fun codeFontFor(plain: Font): Font {
        codeFont?.takeIf { it.size2D == plain.size2D }?.let { return it }
        val editor = runCatching { EditorFontType.getGlobalPlainFont() }.getOrNull()
            ?: Font(Font.MONOSPACED, Font.PLAIN, plain.size)
        return editor.deriveFont(plain.size2D).also { codeFont = it }
    }

    private var codeFont: Font? = null

    /** La fuente de cada línea antes de pasarla a la de código, para devolvérsela. */
    private val plainFonts = IdentityHashMap<SimpleColoredComponent, Font>()

    /**
     * Pone o quita la fuente de código de una línea del pozo. Las líneas se reutilizan
     * de una tarjeta a otra, así que la que hoy pinta código mañana pinta prosa y tiene
     * que volver a su fuente.
     */
    private fun useCodeFont(line: SimpleColoredComponent, code: Boolean) {
        if (code) {
            val plain = plainFonts.getOrPut(line) { line.font }
            line.font = codeFontFor(plain)
        } else {
            plainFonts.remove(line)?.let { line.font = it }
        }
    }

    /**
     * Recorta con puntos suspensivos lo que no quepa en una línea.
     *
     * Trabaja sobre tramos y no sobre una cadena porque desde que la fila entiende
     * Markdown una línea puede mezclar estilos, y cada uno mide distinto: recortar
     * midiéndolo todo con la fuente base cortaría donde no toca en cuanto hubiera
     * una palabra en negrita.
     */
    private fun ellipsize(runs: List<Run>, available: Int): TitleWrap.Fit {
        if (runs.isEmpty()) return TitleWrap.Fit(emptyList(), false)
        if (available <= 0) return TitleWrap.Fit(listOf(runs), false)

        var used = 0
        val out = mutableListOf<Run>()
        for (run in runs) {
            val width = measure(run.text, run.style)
            if (used + width <= available) {
                out += run
                used += width
                continue
            }
            // Aquí es donde se sale: se recorta este tramo y se tiran los siguientes.
            val dots = measure(TitleWrap.ELLIPSIS, run.style)
            var end = run.text.length
            while (end > 0 && used + measure(run.text.substring(0, end), run.style) + dots > available) end--
            out += run.withText(run.text.substring(0, end).trimEnd() + TitleWrap.ELLIPSIS)
            return TitleWrap.Fit(listOf(out), true)
        }
        return TitleWrap.Fit(listOf(out), false)
    }

    // ------------------------------------------------------------ hit testing

    /**
     * Lo que hay bajo [point] y responde a **un** clic: el enlace —uno si el ratón
     * está sobre un fragmento del título, todos los de la tarea si está sobre el
     * indicador—, el ancla de código o el distintivo de prioridad.
     *
     * Es **una** consulta y no una por tipo porque resolverlo obliga a montar y medir
     * la fila, y esto corre en cada píxel que recorre el ratón. Medir la fila es
     * trabajo de [tagAt]; aquí sólo se traduce la etiqueta.
     *
     * Hubo aquí un descarte por modelo que se saltaba la medida en las tarjetas sin
     * nada pulsable. Ya no queda ninguna: **toda** tarea enseña su distintivo de
     * prioridad y toda tarea lo puede pulsar. Tampoco se echa de menos, porque el
     * mismo movimiento del ratón mide la fila de todas formas para el cursor de texto
     * —ver [caretAt] y [RowClicks]—.
     */
    fun hotspotAt(tree: JTree, point: Point): Hotspot? {
        val hit = taskAt(tree, point) ?: return null
        return tagAt(tree, hit, point)?.let { hotspotOf(hit.node.task, it) }
    }

    /** Lo que hace el fragmento etiquetado [tag] de la tarjeta de [task]. Ver [hotspotAt]. */
    private fun hotspotOf(task: Task, tag: Any): Hotspot? =
        when (tag) {
            LINKS -> Hotspot.Links(task.links)
            is TaskLink -> Hotspot.Links(listOf(tag))
            is CodeAnchor -> Hotspot.Anchor(tag)
            is BlockCaption -> Hotspot.Anchor(tag.anchor, caption = true)
            is TaskPriority -> Hotspot.Priority(task)
            IMAGES -> task.attachments.map { it.id }.distinct()
                .takeIf { it.isNotEmpty() }
                ?.let { Hotspot.Images(task.repo, it) }

            is AttachmentId -> Hotspot.Image(task.repo, tag)
            is CopyTask -> Hotspot.Copy(tag.task)
            is CodeCopy -> Hotspot.CopyCode(tag.text)
            is CheckTag -> Hotspot.Check(tag.task, tag.offset)
            is TagChip -> Hotspot.Tag(tag.name)
            is SubtasksTag -> Hotspot.Subtasks(tag.path, tag.progress, tag.open)
            else -> null
        }

    /** Un distintivo pulsable de una fila y dónde se pinta, en coordenadas del árbol. Ver [hotspots]. */
    class Placed(val hotspot: Hotspot, val bounds: Rectangle)

    /**
     * Lo pulsable de la fila [row] en el orden en que se lee: las líneas de arriba abajo y
     * cada una de izquierda a derecha, con la de distintivos al final. Es lo que recorre el
     * tabulador (P34).
     *
     * Se barre la fila montada píxel a píxel con la misma pregunta que contesta un clic
     * —[tagIn]— en vez de reconstruirlo por otro camino: así lo que se alcanza con el
     * teclado es, por construcción, lo que se alcanza con el ratón, y el foco se pinta justo
     * donde respondería el clic. Barrer cuesta, pero sólo se hace al pulsar una tecla o al
     * pintar el foco, nunca por cada fila de la lista.
     */
    fun hotspots(tree: JTree, row: Int): List<Placed> {
        val node = tree.getPathForRow(row)?.lastPathComponent as? TaskNode ?: return emptyList()
        val bounds = paintedRowBounds(tree, row) ?: return emptyList()
        prepare(tree, node, row, bounds)
        meta.doLayout()
        val buttons = codeButtons()

        val out = mutableListOf<Placed>()
        fun add(tag: Any?, x: Int, y: Int, width: Int, height: Int) {
            val hotspot = tag?.let { hotspotOf(node.task, it) } ?: return
            out += Placed(hotspot, Rectangle(bounds.x + lines.x + x, bounds.y + lines.y + y, width, height))
        }
        for (line in lines.components) {
            if (!line.isVisible || line.width <= 0) continue
            when {
                line is CardImageView -> add(line.attachment, line.x, line.y, line.width, line.height)
                // Por donde se ven y no por el orden en que se añadieron.
                line === meta -> for (chip in meta.components.sortedWith(compareBy({ it.y }, { it.x }))) {
                    if (!chip.isVisible || chip.width <= 0 || chip !is SimpleColoredComponent) continue
                    sweep(chip) { tag, from, to -> add(tag, meta.x + chip.x + from, meta.y + chip.y, to - from, chip.height) }
                }
                line is SimpleColoredComponent -> {
                    sweep(line) { tag, from, to -> add(tag, line.x + from, line.y, to - from, line.height) }
                    for (button in buttons) {
                        if (button.line !== line) continue
                        add(CodeCopy(button.text), button.bounds.x, button.bounds.y, button.bounds.width, button.bounds.height)
                    }
                }
            }
        }
        return out
    }

    /**
     * Los tramos etiquetados de [target], de izquierda a derecha: cada uno con su etiqueta y
     * de qué `x` a qué `x` va. Dos fragmentos seguidos con la misma etiqueta son un tramo: un
     * enlace partido por el resaltado de la búsqueda se sigue pulsando como uno.
     */
    private fun sweep(target: SimpleColoredComponent, span: (Any, Int, Int) -> Unit) {
        var current: Any? = null
        var from = 0
        for (x in 0..target.width) {
            val tag = if (x < target.width) tagIn(target, x) else null
            if (tag == current) continue
            current?.let { span(it, from, x) }
            current = tag
            from = x
        }
    }

    /** Lo pulsable de una fila. Ver [hotspotAt]. */
    sealed interface Hotspot {
        class Links(val links: List<TaskLink>) : Hotspot
        /**
         * [caption]: es la ficha que encabeza un bloque en la tarjeta desplegada (2.15.0), que
         * ya tiene el código debajo y no lo repite en el tooltip.
         */
        class Anchor(val anchor: CodeAnchor, val caption: Boolean = false) : Hotspot
        class Priority(val task: Task) : Hotspot
        class Image(val repo: RepoKey, val id: AttachmentId) : Hotspot

        /** El contador de capturas de la línea de distintivos: todas las de la tarea. */
        class Images(val repo: RepoKey, val ids: List<AttachmentId>) : Hotspot
        class Copy(val task: Task) : Hotspot

        /** El botón de un bloque de código (2.32.0): [text] son sus líneas, sin el relleno. */
        class CopyCode(val text: String) : Hotspot

        /** Una casilla de lista de comprobación: [offset] es dónde está su `x` en el cuerpo. */
        class Check(val task: Task, val offset: Int) : Hotspot

        /** Una etiqueta de la línea de distintivos (P30): filtra por ella. */
        class Tag(val name: String) : Hotspot

        /** The subtask counter: shows or hides the branch at [path]. */
        class Subtasks(val path: TreePath, val progress: ChildProgress, val open: Boolean) : Hotspot
    }

    private class SubtasksTag(val path: TreePath, val progress: ChildProgress, val open: Boolean)

    private class CopyTask(val task: Task)

    private class CodeCopy(val text: String)

    /** Un botón de copiar pintado: la línea en cuya esquina cae y dónde, en coordenadas de [lines]. */
    private class CodeButton(val line: SimpleColoredComponent, val text: String, val bounds: Rectangle)

    /**
     * Los botones de la tarjeta montada: uno por cada línea que lleve su [Run.copy], a la derecha
     * del recuadro y dentro de él. Lo usan quien pinta y quien resuelve el clic, así que el botón
     * responde exactamente donde se ve.
     */
    private fun codeButtons(): List<CodeButton> {
        if (pendingCard.none { runs -> runs.any { it.copy != null } }) return emptyList()
        val components = textComponents()
        val out = mutableListOf<CodeButton>()
        for ((index, runs) in pendingCard.withIndex()) {
            val text = runs.firstNotNullOfOrNull { it.copy } ?: continue
            val line = components.getOrNull(index)?.takeIf { it.isVisible && it.width > 0 } ?: continue
            val box = runs.sumOf { widthOf(it, it.text) }
            val x = line.x + textInset(line) + box - JBUI.scale(CODE_COPY_PAD) - CODE_COPY_ICON.iconWidth
            val y = if (runs.any { it.filler }) {
                line.y + JBUI.scale(CODE_COPY_TOP)
            } else {
                line.y + (line.height - CODE_COPY_ICON.iconHeight) / 2
            }
            out += CodeButton(line, text, Rectangle(x, y, CODE_COPY_ICON.iconWidth, CODE_COPY_ICON.iconHeight))
        }
        return out
    }

    private class TagChip(val name: String)

    /** La ficha encima de un bloque anclado. Ver [anchorLines]. */
    private class BlockCaption(val anchor: CodeAnchor)

    private class CheckTag(val task: Task, val offset: Int)

    /** Una fila de tarea resuelta: el nodo y su fila, que hacen falta los dos para medirla. */
    private class Hit(val node: TaskNode, val row: Int)

    private fun taskAt(tree: JTree, point: Point): Hit? {
        val row = rowAtHeight(tree, point.y)
        if (row < 0) return null
        val node = tree.getPathForRow(row)?.lastPathComponent as? TaskNode ?: return null
        return Hit(node, row)
    }

    /**
     * La etiqueta del fragmento que hay bajo [point]: es lo que identifica qué parte
     * de la fila se ha pulsado sin volver a medir texto a mano.
     *
     * Hay que preparar el renderer para esa fila antes de preguntarle: es **el mismo
     * objeto** el que pinta todas, así que sus fragmentos son los de la última que se
     * pintó.
     */
    private fun tagAt(tree: JTree, hit: Hit, point: Point): Any? {
        val bounds = paintedRowBounds(tree, hit.row) ?: return null
        prepare(tree, hit.node, hit.row, bounds)

        var x = point.x - bounds.x - lines.x
        var y = point.y - bounds.y - lines.y
        // Antes que las líneas: el botón está pintado encima de ellas.
        codeButtons().firstOrNull { it.bounds.contains(x, y) }?.let { return CodeCopy(it.text) }
        var line = childAt(lines, x, y) ?: return null
        // Una vista previa no lleva fragmentos: su «etiqueta» es la imagen misma, y
        // sólo cuando de verdad se está viendo — un marcador de carga no amplía nada.
        if (line is CardImageView) return line.attachment
        // La línea de distintivos es a su vez una fila de componentes, así que hay
        // que bajar un nivel más para dar con el que está bajo el ratón.
        if (line === meta) {
            meta.doLayout()
            x -= meta.x
            y -= meta.y
            line = childAt(meta, x, y) ?: return null
        }
        val target = line as? SimpleColoredComponent ?: return null
        return tagIn(target, x - target.x)
    }

    /** La etiqueta de lo que hay a [local] píxeles del borde izquierdo de [target]. Ver [tagAt]. */
    private fun tagIn(target: SimpleColoredComponent, local: Int): Any? {
        // Un distintivo reducido a su icono es entero el icono, y no lleva fragmento.
        iconTags[target]?.let { return it }
        if (local < 0) return null
        // Una pastilla responde entera, también por el relleno que rodea a la letra, y un
        // contador también: su icono va detrás del número y no es un fragmento.
        if (target is Badge && (target.fill != null || target.isIconOnTheRight) && local < target.width) return target.firstTag()
        // El icono no es un fragmento con etiqueta, pero es la mitad visible de un
        // distintivo pequeño, y muchas veces la mitad a la que se apunta: el punto de
        // color **es** la prioridad, y el indicador de enlaces es icono y contador.
        // Dejarlo fuera dejaba medio control sin responder.
        if (target.findFragmentAt(local) == SimpleColoredComponent.FRAGMENT_ICON) {
            lineChecks[target]?.let { return it }
            return target.firstTag()
        }
        return target.getFragmentTagAt(local)
    }

    /**
     * La etiqueta del primer tramo que lleve una: es la del distintivo entero, porque
     * cada uno es un componente con un solo tramo. Ver [renderChips].
     */
    private fun SimpleColoredComponent.firstTag(): Any? =
        (0 until fragmentCount).firstNotNullOfOrNull { getFragmentTag(it) }

    /**
     * Qué control de la fila hay bajo [point], si hay alguno. Mismo truco que
     * [hotspotAt]: se prepara el renderer para esa fila y se pregunta a la columna de la
     * derecha, que es donde viven todos.
     *
     * Se pregunta por lo que está **pintado**, no por lo que podría estarlo: los
     * controles dependen de [hoveredRow] y preparar la fila los deja visibles o no
     * exactamente igual que al pintarla. Sin eso, un clic acertaría en un menú que
     * nadie está viendo.
     */
    fun targetAt(tree: JTree, point: Point): RowTarget? {
        val row = rowAtHeight(tree, point.y)
        if (row < 0) return null
        val node = tree.getPathForRow(row)?.lastPathComponent as? TaskNode ?: return null
        val bounds = paintedRowBounds(tree, row) ?: return null

        getTreeCellRendererComponent(tree, node, tree.isRowSelected(row), false, true, row, false)
        setBounds(0, 0, bounds.width, bounds.height)
        doLayout()
        if (!actions.isVisible) return null
        east.doLayout()
        actions.doLayout()
        handles.doLayout()

        val x = point.x - bounds.x - east.x
        val y = point.y - bounds.y - east.y
        val child = childAt(actions, x - actions.x, y - actions.y)
            ?: childAt(handles, x - handles.x, y - handles.y)
        return when {
            child === expand && expandActive -> RowTarget.EXPAND
            child === bookmark && bookmarkActive -> RowTarget.BOOKMARK
            child === more && menuActive -> RowTarget.MENU
            child === state && stateActive -> RowTarget.STATE
            child === grip && gripActive -> RowTarget.GRIP
            else -> null
        }
    }

    /**
     * Si [point] cae en la banda de la casilla de completar. Se prepara la fila y se
     * mide igual que en [targetAt]; el componente que se busca aquí es el que pone la
     * plataforma.
     *
     * Es una **banda** —todo lo que quede a la izquierda del borde derecho de la
     * casilla— y no su rectángulo exacto, porque lo único que se decide con esto es
     * qué ignora el doble clic. `CheckboxTree` resuelve el clic simple con una cuenta
     * propia que no coincide píxel a píxel con ésta, y quedarse corto dejaría puntos
     * donde el primer clic marca la tarea y el segundo abre además el diálogo.
     */
    fun isOnCheckbox(tree: JTree, point: Point): Boolean {
        val row = rowAtHeight(tree, point.y)
        if (row < 0) return false
        val node = tree.getPathForRow(row)?.lastPathComponent as? TaskNode ?: return false
        val bounds = paintedRowBounds(tree, row) ?: return false

        getTreeCellRendererComponent(tree, node, tree.isRowSelected(row), false, true, row, false)
        setBounds(0, 0, bounds.width, bounds.height)
        doLayout()
        val box = threeStateCheckBox
        return box.isVisible && point.x - bounds.x < box.x + box.width
    }

    // ------------------------------------------- selección de texto: medida

    /**
     * El punto del texto que hay bajo [point], o `null` si ahí no hay texto de una
     * tarjeta —una cabecera, la línea de distintivos, el hueco de los controles—.
     *
     * Es el mismo procedimiento que [tagAt]: se prepara el renderer para esa fila
     * —es el mismo objeto el que pinta todas— y se mide sobre lo que acaba de quedar
     * montado. La diferencia es la resolución: aquí no basta con saber qué fragmento
     * hay debajo, hace falta el carácter.
     */
    fun caretAt(tree: JTree, point: Point): TextCaret? {
        val hit = taskAt(tree, point) ?: return null
        val bounds = paintedRowBounds(tree, hit.row) ?: return null
        prepare(tree, hit.node, hit.row, bounds)

        val x = point.x - bounds.x - lines.x
        val y = point.y - bounds.y - lines.y
        val components = textComponents()
        val index = components.indexOfFirst { y >= it.y && y < it.y + it.height }
        if (index < 0) return null
        // Los bordes de la línea cuentan: a su derecha empieza el hueco de los
        // controles, y un cursor de texto allí prometería marcar lo que no se puede.
        val component = components[index]
        if (x < component.x || x >= component.x + component.width) return null
        return TextCaret(hit.node.task.id, hit.row, TextPos(index, offsetAt(index, component, x)))
    }

    /**
     * El punto del texto de la fila [row] al que apunta [point], **pegado** a esa
     * tarjeta: por encima de su primera línea es el principio y por debajo de la
     * última es el final.
     *
     * Es lo que hace que arrastrar fuera de la tarjeta no se lleve la lista entera
     * por delante, y de paso lo que permite marcar hasta el final del cuerpo sin
     * tener que soltar justo detrás de la última letra.
     */
    fun caretTowards(tree: JTree, row: Int, point: Point): TextPos? {
        val node = tree.getPathForRow(row)?.lastPathComponent as? TaskNode ?: return null
        val bounds = paintedRowBounds(tree, row) ?: return null
        prepare(tree, node, row, bounds)

        val components = textComponents()
        if (components.isEmpty()) return null
        val last = components.size - 1
        val x = point.x - bounds.x - lines.x
        val y = point.y - bounds.y - lines.y

        if (y < components.first().y) return TextPos(0, 0)
        if (y >= components[last].y + components[last].height) return TextPos(last, lengthOf(last))

        val index = components.indexOfFirst { y >= it.y && y < it.y + it.height }.coerceAtLeast(0)
        return TextPos(index, offsetAt(index, components[index], x))
    }

    /**
     * El texto de la tarjeta [row], línea a línea y tal y como se está pintando. Es
     * lo que se copia: las líneas son las de la pantalla, así que lo que se pega es
     * exactamente lo que se marcó.
     */
    fun cardText(tree: JTree, row: Int): List<String> =
        paintedLines(tree, row).filterNotNull().map { it.replace(Run.PAD.toString(), "") }

    /**
     * Las líneas de la tarjeta [row] tal y como las cuentan las posiciones de una selección: con
     * el relleno [Run.PAD] y `null` en las líneas de relleno de un bloque, que no tienen texto.
     */
    fun paintedLines(tree: JTree, row: Int): List<String?> {
        val node = tree.getPathForRow(row)?.lastPathComponent as? TaskNode ?: return emptyList()
        val bounds = paintedRowBounds(tree, row) ?: return emptyList()
        prepare(tree, node, row, bounds)
        // El relleno de las líneas de código es para el recuadro, no parte del código.
        return pendingCard.map { runs ->
            val text = runs.joinToString("") { it.text }
            when {
                runs.any { it.filler } -> null
                runs.any { it.code } -> text.trimEnd()
                else -> text
            }
        }
    }

    /**
     * Lo que se resalta de la tarjeta [row], línea a línea: los trozos que se pintan como
     * coincidencia de la búsqueda (2.20.0). Es lo que miran los tests.
     */
    fun cardMatches(tree: JTree, row: Int): List<List<String>> {
        val node = tree.getPathForRow(row)?.lastPathComponent as? TaskNode ?: return emptyList()
        val bounds = paintedRowBounds(tree, row) ?: return emptyList()
        prepare(tree, node, row, bounds)
        return pendingCard.map { runs -> marked(runs).filter { it.second }.map { it.first.text } }
    }

    /**
     * Si la tarjeta de la fila [row] tiene algo que desplegar, o ya está desplegada: lo que
     * enseñaría el botón con el ratón encima. Es lo que pregunta *Expand Card* desde el
     * teclado (P34), que no tiene ratón que lo haga aparecer.
     */
    fun isExpandable(tree: JTree, row: Int): Boolean {
        val node = tree.getPathForRow(row)?.lastPathComponent as? TaskNode ?: return false
        val bounds = paintedRowBounds(tree, row) ?: return false
        prepare(tree, node, row, bounds)
        return expandable
    }

    /** Deja el renderer montado y medido para la fila [row], que es el único estado que tiene. */
    private fun prepare(tree: JTree, node: TaskNode, row: Int, bounds: Rectangle) {
        getTreeCellRendererComponent(tree, node, tree.isRowSelected(row), false, true, row, false)
        setBounds(0, 0, bounds.width, bounds.height)
        doLayout()
        lines.doLayout()
    }

    /** Las líneas de texto de la tarjeta montada, en el orden en que se leen. */
    private fun textComponents(): List<ColoredTreeCellRenderer> =
        (listOf(textRenderer) + extraLines).take(pendingCard.size)

    private fun lengthOf(line: Int): Int =
        pendingCard.getOrNull(line).orEmpty().sumOf { it.text.length }

    /**
     * El carácter de la línea [line] que hay a [x] píxeles del borde izquierdo de la
     * pila de líneas.
     *
     * Se mide con la misma función que envuelve el texto, así que el corte cae donde
     * cayeron las letras. Lo único que no se puede calcular es dónde empieza el texto
     * dentro del componente: eso lo pone la plataforma y lo contesta [textInset].
     */
    private fun offsetAt(line: Int, component: ColoredTreeCellRenderer, x: Int): Int {
        val runs = pendingCard.getOrNull(line).orEmpty()
        if (runs.isEmpty()) return 0
        val target = x - component.x - textInset(component)
        if (target <= 0) return 0

        var consumed = 0
        var offset = 0
        for (run in runs) {
            // El icono ya lo descuenta [textInset], que mide dónde empieza el texto.
            if (run.style === CHECK_STYLE) {
                offset += run.text.length
                continue
            }
            val width = widthOf(run, run.text)
            if (target > consumed + width) {
                consumed += width
                offset += run.text.length
                continue
            }
            return offset + nearestChar(run, target - consumed)
        }
        return offset
    }

    /** El borde entre caracteres de [run] más cercano a [x] píxeles de su principio. */
    private fun nearestChar(run: Run, x: Int): Int {
        var previous = 0
        for (index in 1..run.text.length) {
            val width = widthOf(run, run.text.substring(0, index))
            if (width >= x) return if (x - previous <= width - x) index - 1 else index
            previous = width
        }
        return run.text.length
    }

    /**
     * Dónde empieza el texto dentro de una línea: el relleno que `SimpleColoredComponent`
     * le pone por delante.
     *
     * Se **pregunta** en vez de calcularse, barriendo con `findFragmentAt` —la única
     * API pública que lo sabe— hasta dar con el primer fragmento. Reconstruirlo
     * sumando borde y relleno sería copiar las interioridades del componente, que es
     * justo lo que se rompe al actualizar la plataforma. El barrido cuesta, así que el
     * resultado se guarda por componente: sólo depende del borde y del relleno, no del
     * texto, y esos no cambian en la vida de la fila.
     */
    private fun textInset(component: SimpleColoredComponent): Int {
        // Con la casilla de icono el texto empieza más a la derecha: otra cifra, que
        // también se guarda, porque el icono mide siempre lo mismo.
        val cache = if (component.icon != null) iconInsets else insets
        cache[component]?.let { return it }
        for (x in 0..MAX_TEXT_INSET) {
            if (component.findFragmentAt(x) == 0) {
                cache[component] = x
                return x
            }
        }
        return 0
    }

    private val insets = IdentityHashMap<SimpleColoredComponent, Int>()
    private val iconInsets = IdentityHashMap<SimpleColoredComponent, Int>()

    private fun childAt(parent: Container, x: Int, y: Int): java.awt.Component? =
        parent.components.firstOrNull {
            it.isVisible && it.width > 0 &&
                y >= it.y && y < it.y + it.height && x >= it.x && x < it.x + it.width
        }

    /**
     * Una línea de la tarjeta: un renderer de la plataforma que se rellena con
     * [fill] cuando le piden su componente. Pasa por `ColoredTreeCellRenderer` y no
     * por un `SimpleColoredComponent` a secas porque es lo que le da los colores de
     * selección y de foco del tema.
     */
    private fun line(fill: SimpleColoredComponent.(JTree, Boolean) -> Unit) = object : CardLine() {
        override fun customizeCellRenderer(
            tree: JTree,
            value: Any?,
            selected: Boolean,
            expanded: Boolean,
            leaf: Boolean,
            row: Int,
            hasFocus: Boolean,
        ) {
            fill(tree, selected)
        }
    }

    /** Una línea del pozo. Con [filler] es el relleno de un bloque de código: mide lo que el relleno. */
    private abstract class CardLine : ColoredTreeCellRenderer() {
        var filler = false

        override fun getPreferredSize(): Dimension =
            super.getPreferredSize().also { if (filler) it.height = JBUI.scale(CODE_PAD_V) }
    }

    /** Un distintivo de la línea de metadatos. */
    private fun chip() = Badge()

    /** Un contador de la línea de metadatos: el número y, detrás, de qué. Ver [linkCount]. */
    private fun counter() = Badge().apply { isIconOnTheRight = true }

    /**
     * Un distintivo. Con [fill] es una pastilla rellena —las etiquetas, desde la 2.29.0, y
     * la prioridad desde la 2.31.0— y gana aire a los lados para que la letra no toque el
     * borde; sin él, como siempre: sin fondo. Los distintivos se reutilizan entre filas, así
     * que poner [fill] a `null` devuelve también el margen de fábrica.
     *
     * La pastilla se pinta del alto de la letra y no del componente, que mide lo que los
     * iconos de 16 de la línea: a toda altura se comía la línea y pesaba más que el título.
     */
    private class Badge : SimpleColoredComponent() {

        private val plain: Insets = ipad

        var fill: Color? = null
            set(value) {
                field = value
                ipad = if (value == null) plain else Insets(plain.top, JBUI.scale(PILL_PAD), plain.bottom, JBUI.scale(PILL_PAD))
            }

        init {
            isOpaque = false
        }

        override fun paintComponent(g: Graphics) {
            fill?.let { color ->
                val g2 = g.create() as Graphics2D
                try {
                    GraphicsUtil.setupAAPainting(g2)
                    g2.color = color
                    val metrics = getFontMetrics(font.deriveFont(UIUtil.getFontSize(UIUtil.FontSize.SMALL)))
                    val pill = minOf(height, metrics.ascent + metrics.descent + 2 * JBUI.scale(PILL_PAD_V))
                    val arc = JBUI.scale(PILL_ARC)
                    g2.fillRoundRect(0, (height - pill) / 2, width, pill, arc, arc)
                } finally {
                    g2.dispose()
                }
            }
            super.paintComponent(g)
        }
    }

    /** Un componente que sólo lleva icono: el marcador y el menú de la derecha. */
    private fun icon() = SimpleColoredComponent().apply {
        isOpaque = false
        ipad = JBUI.insets(0, ICON_PAD)
    }

    /** Los controles de una fila, para quien resuelve el clic. */
    enum class RowTarget { EXPAND, BOOKMARK, MENU, STATE, GRIP }

    private companion object {
        /** Lo que no pinta ninguna línea. */
        val NOTHING = TitleWrap.Fit(emptyList(), false)

        /**
         * El texto de la casilla. No se pinta —la pinta [CheckBoxIcon]—, pero es lo que
         * sale al copiar la línea, y lo que distingue marcada de sin marcar.
         */
        const val UNCHECKED = "\u2610 "
        const val CHECKED = "\u2611 "

        /** El botón de copiar de un bloque de código, el mismo icono que el de copiar la tarea. */
        val CODE_COPY_ICON: Icon get() = AllIcons.Actions.Copy

        /** El alto del relleno de arriba y de abajo de un bloque de código. */
        const val CODE_PAD_V = 6

        /** Lo que deja el botón de copiar a la derecha y por encima, dentro del recuadro. */
        const val CODE_COPY_PAD = 4
        const val CODE_COPY_TOP = 3

        /** Cuántas líneas hacen falta para pintar el relleno: arriba, una de código y abajo. */
        const val FRAMED_BUDGET = 3

        /** El estilo que identifica el tramo de la casilla. Se compara por identidad. */
        val CHECK_STYLE = SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, null)

        /**
         * Cuántas tarjetas desplegadas se recuerdan. Desplegar es un gesto suelto de
         * quien mira, así que el número real nunca se acerca a esto: el tope está para
         * que el conjunto no crezca durante una sesión larga, no para recortar nada
         * que el usuario vaya a echar de menos.
         */
        const val MAX_EXPANDED = 128

        /** Cuántas líneas de resumen se recuerdan buscando. Una búsqueda trae 200 como mucho. */
        const val MAX_FOCUSES = 256

        /** Etiqueta del contador de enlaces: representa *todos* los enlaces de la fila. */
        val LINKS = Any()

        /** Y ésta, *todas* sus capturas. Ver [renderDetail]. */
        val IMAGES = Any()

        /** El distintivo del ancla se pinta como enlace porque se pulsa como un enlace. */
        val ANCHOR_STYLE = SimpleTextAttributes(
            SimpleTextAttributes.STYLE_SMALLER,
            SimpleTextAttributes.LINK_ATTRIBUTES.fgColor,
        )

        /**
         * El de un ancla rota (2.13.0): gris y tachado, como lo que ya no vale. Sin el
         * color de enlace, que prometería llevar a un sitio que ya no existe.
         */
        val BROKEN_ANCHOR_STYLE = SimpleTextAttributes(
            SimpleTextAttributes.STYLE_SMALLER or SimpleTextAttributes.STYLE_STRIKEOUT,
            SimpleTextAttributes.GRAYED_ATTRIBUTES.fgColor,
        )

        /** Apagado es el mismo icono translúcido: la plataforma no trae variante hueca. */
        val BOOKMARK_ON = AllIcons.Nodes.Bookmark
        val BOOKMARK_OFF = IconLoader.getTransparentIcon(AllIcons.Nodes.Bookmark, 0.35f)

        /** Separación entre tarjetas, redondeo y franja. El punto de color, en [PriorityDot]. */
        const val CARD_GAP = 2
        const val CARD_ARC = 10
        const val STRIPE = 3
        const val STRIPE_GAP = 5
        const val PAD_V = 3
        const val PAD_H = 4
        const val ICON_PAD = 2

        /** El aire a cada lado de la letra de una pastilla, encima y debajo, y lo redondo. */
        const val PILL_PAD = 4
        const val PILL_PAD_V = 1
        const val PILL_ARC = 8

        /** Deja sitio a la franja y separa las tarjetas. El fondo lo pinta el renderer. */
        val cardBorder = JBUI.Borders.empty(CARD_GAP + PAD_V, STRIPE + STRIPE_GAP, CARD_GAP + PAD_V, PAD_H)

        /** Alinea la cabecera del grupo con el texto de las tarjetas de debajo. */
        val groupBorder = JBUI.Borders.empty(PAD_V, STRIPE + STRIPE_GAP, PAD_V, PAD_H)
        val emptyGroupBorder = JBUI.Borders.empty(PAD_V, STRIPE + STRIPE_GAP + INDENT, PAD_V, PAD_H)

        /** La fila de «no hay nada» va sangrada bajo su cabecera. */
        const val INDENT = 10

        /** Cuántas líneas puede ocupar el título antes de recortarse. */
        const val MAX_TITLE_LINES = 3

        /** Lo mínimo que se enseña de una línea de código, aunque haya que desbordar. */
        const val MIN_CODE_COLUMNS = 12

        /**
         * Tope de líneas de una tarjeta desplegada. No es un límite de diseño sino un
         * seguro: una tarea con un fichero entero pegado dentro crearía un componente
         * por línea, y a partir de cierto punto lo que hace falta es abrirla, no
         * desplegarla.
         */
        const val MAX_CARD_LINES = 120

        /**
         * Tope de vistas previas por tarjeta, y el mismo seguro que [MAX_CARD_LINES]:
         * una tarea con veinte capturas dentro no se lee desplegando la tarjeta, se
         * abre.
         */
        const val MAX_CARD_IMAGES = 20

        /**
         * Cuánto tiñe el fondo de la selección de texto. Bastante para verse sobre la
         * tarjeta y sobre una fila ya seleccionada, poco para no tapar la letra.
         */
        const val SELECTION_ALPHA = 0.28

        /** Hasta dónde se busca el principio del texto de una línea. Ver [textInset]. */
        const val MAX_TEXT_INSET = 48

        /**
         * Distintivos reutilizables. Se crean una vez y se muestran u ocultan: el
         * renderer pinta todas las filas, así que crear componentes por fila sería
         * basura en cada repintado.
         *
         * Nueve desde que la prioridad se enseña siempre: con ocho, la tarjeta de
         * fábrica con cuatro etiquetas perdía el último —el estado— sólo por haber
         * ganado el distintivo que antes se callaba.
         */
        const val MAX_CHIPS = 9

        /**
         * Anclas con sitio garantizado en la línea; las demás se cuentan en un «+N». Tres
         * iconos de fichero son lo que cabe junto a la prioridad al ancho mínimo, y una
         * tarea que apunta a más sitios que eso se lee abriéndola.
         */
        const val MAX_ANCHORS = 3

        /** Holgura para la barra de desplazamiento y el borde derecho. */
        const val MARGIN = 12
    }
}
