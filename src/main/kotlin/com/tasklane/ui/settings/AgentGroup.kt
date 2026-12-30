package com.tasklane.ui.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.rows
import com.tasklane.TasklaneBundle
import com.tasklane.agent.AgentHandOff
import com.tasklane.agent.AgentTerminal
import com.tasklane.data.config.AgentSettings
import com.tasklane.domain.agent.Agent
import com.tasklane.domain.agent.AgentRequest

/**
 * El grupo *AI agent* de los ajustes (P26): los agentes —varios desde la 2.27.0, ver
 * [AgentsTable]—, la petición y el botón que copia las instrucciones para `CLAUDE.md` o
 * `AGENTS.md`.
 *
 * Va aparte de [TasklaneConfigurable] porque no comparte nada con el resto de la página: es
 * de la aplicación y no del proyecto —ver [AgentSettings]— y el `bind` del DSL se ocupa solo
 * de Apply, Cancel y de saber si hay cambios.
 *
 * Devuelve cómo preguntar qué impide aplicar, o `null` si nada: la página lo hace antes de tocar
 * nada, que es lo único que no puede hacer el `bind`.
 */
internal fun Panel.agentGroup(project: Project): () -> String? {
    val settings = AgentSettings.getInstance()
    val agentsTable = AgentsTable()
    group(TasklaneBundle.message("settings.agent.title")) {
        row { label(TasklaneBundle.message("settings.agent.agents")) }
        row {
            cell(agentsTable.component)
                .align(AlignX.FILL)
                .comment(TasklaneBundle.message("settings.agent.agents.comment"))
                // Se compara ya limpio —sin filas vacías ni espacios—, que es como se guarda:
                // una fila añadida y dejada en blanco no es un cambio.
                .onIsModified { saved(agentsTable.agents) != settings.agents }
                .onApply {
                    agentsTable.commitEdit()
                    settings.agents = agentsTable.agents
                }
                .onReset { agentsTable.agents = settings.agents }
        }
        // Sin el plugin Terminal la orden no se usa: que lo diga aquí, y no que la acción
        // desaparezca del menú sin explicación.
        if (AgentTerminal.find() == null) {
            row { comment(TasklaneBundle.message("settings.agent.noTerminal")) }
        }
        row(TasklaneBundle.message("settings.agent.prompt")) {
            textArea()
                .rows(PROMPT_ROWS)
                .applyToComponent {
                    lineWrap = true
                    wrapStyleWord = true
                }
                .bindText({ settings.prompt }, { settings.prompt = it })
                .align(AlignX.FILL)
                .comment(TasklaneBundle.message("settings.agent.prompt.comment"))
        }
        row {
            val status = JBLabel()
            button(TasklaneBundle.message("settings.agent.instructions")) {
                status.icon = null
                status.text = ""
                AgentHandOff.copyInstructions(project) { copied ->
                    status.icon = if (copied) AllIcons.General.InspectionsOK else AllIcons.General.Error
                    status.text = TasklaneBundle.message(if (copied) "settings.agent.instructions.copied" else "agent.copy.failed")
                }
            }
            cell(status)
        }
        row { comment(TasklaneBundle.message("settings.agent.instructions.comment")) }
        row { comment(TasklaneBundle.message("settings.agent.comment")) }
    }
    return {
        agentsTable.commitEdit()
        // Una que ya estaba así no impide cambiar lo demás: no se ejecuta, y al encargar se dice.
        saved(agentsTable.agents)
            .takeIf { it != settings.agents }.orEmpty()
            .firstOrNull { AgentRequest.isQuoted(it.command, SystemInfo.isWindows) }
            ?.let { "${it.label}: ${TasklaneBundle.message("agent.quoted")}" }
    }
}

/** Lo que guardaría [AgentSettings] de [agents]. */
private fun saved(agents: List<Agent>): List<Agent> = agents.map(Agent::trimmed).filter { it.command.isNotEmpty() }

private const val PROMPT_ROWS = 3
