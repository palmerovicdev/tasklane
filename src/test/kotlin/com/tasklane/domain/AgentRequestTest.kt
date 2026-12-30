package com.tasklane.domain

import com.tasklane.domain.agent.Agent
import com.tasklane.domain.agent.AgentRequest
import com.tasklane.domain.agent.Shell
import com.tasklane.domain.model.RepoKey
import com.tasklane.domain.model.StateId
import com.tasklane.domain.model.Task
import com.tasklane.domain.model.TaskId
import com.tasklane.domain.model.TasklaneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

class AgentRequestTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun task(body: String, state: StateId = TasklaneConfig.TODO, id: String = "t-1") = Task(
        id = TaskId(id),
        repo = RepoKey.ROOT,
        body = body,
        stateId = state,
        priorityId = TasklaneConfig.NORMAL,
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    )

    // ------------------------------------------------------------- petición

    @Test
    fun `la peticion de fabrica lleva el id y el titulo`() {
        val prompt = AgentRequest.prompt("", task("Arreglar el login\n\nEl detalle no va"))

        assertTrue(prompt, prompt.startsWith("Work on the Tasklane task t-1: \"Arreglar el login\"."))
        assertTrue(prompt, "tasklane_get_task" in prompt)
        assertTrue("el cuerpo no va en la peticion", "detalle" !in prompt)
    }

    @Test
    fun `la peticion de fabrica pide cerrarla sin pasar por otros estados`() {
        val prompt = AgentRequest.prompt("", task("Arreglar el login"))

        assertTrue(prompt, prompt.endsWith("Don't change its state while you work: when it is done, close it with tasklane_complete_task."))
    }

    @Test
    fun `la peticion propia sustituye sus marcadores`() {
        assertEquals(
            "Haz la tarea t-1 (Arreglar el login) de Tasklane",
            AgentRequest.prompt("Haz la tarea {id} ({title}) de Tasklane", task("Arreglar el login")),
        )
    }

    @Test
    fun `la peticion es una linea y sin caracteres de control`() {
        // Sin el ESC, lo que queda de la secuencia es texto: la terminal ya no lo interpreta.
        assertEquals(
            "Mira esto: uno[2J dos",
            AgentRequest.prompt("Mira\nesto:\t{title}", task("uno\u0003\u001b[2J dos")),
        )
    }

    @Test
    fun `un titulo con marcadores no se vuelve a sustituir`() {
        assertEquals(
            "t-1: Quitar {id} y {title} del correo",
            AgentRequest.prompt("{id}: {title}", task("Quitar {id} y {title} del correo")),
        )
    }

    // ---------------------------------------------------------------- orden

    @Test
    fun `la orden de fabrica entrecomilla la peticion`() {
        val t = task("Arreglar el login")

        assertEquals(
            "claude 'Hola, t-1'",
            AgentRequest.command(AgentRequest.DEFAULT_COMMAND, "Hola, t-1", t, Shell.POSIX),
        )
    }

    @Test
    fun `sin marcador la peticion va al final`() {
        assertEquals("codex --full-auto 'haz t-1'", AgentRequest.command("codex --full-auto", "haz t-1", task("x"), Shell.POSIX))
    }

    @Test
    fun `la orden tambien acepta id y titulo entrecomillados`() {
        assertEquals(
            "agent --name 'it'\\''s' --id 't-1' 'p'",
            AgentRequest.command("agent --name {title} --id {id} {prompt}", "p", task("it's"), Shell.POSIX),
        )
    }

    @Test
    fun `una orden en blanco no abre nada`() {
        assertNull(AgentRequest.command("   ", "p", task("x"), Shell.POSIX))
    }

    @Test
    fun `un titulo con el marcador no rompe las comillas`() {
        assumeTrue(File("/bin/sh").exists())
        val t = task("Quitar {title} y \$(echo PWNED)")
        val prompt = AgentRequest.prompt("{title}: {title}", t)

        val line = AgentRequest.command("printf %s {prompt}", prompt, t, Shell.POSIX)!!

        assertEquals("Quitar {title} y \$(echo PWNED): Quitar {title} y \$(echo PWNED)", run("/bin/sh", line))
    }

    /** Las comillas de la orden se abrirían y cerrarían con las que se ponen aquí, y lo de en medio se ejecuta. */
    @Test
    fun `un marcador entre comillas no llega a la shell`() {
        assumeTrue(File("/bin/sh").exists())
        val made = File(folder.root, "made")
        val t = task("Fix \$(touch $made) `touch $made` '; touch $made; ' \\'; touch $made; #")
        val prompt = AgentRequest.prompt("{title}", t)
        val bad = listOf(
            "printf %s \"{prompt}\"",
            "printf %s \"do: {title}\"",
            "printf %s '{prompt}'",
            "printf %s --ask=\"{prompt}\" -v",
            "sh -c \"printf %s {prompt}\"",
            "sh -c 'printf %s {prompt}'",
            "printf %s `printf %s {prompt}`",
            "printf %s \\{prompt}",
            "printf %s \$'a\\'{prompt}",
            "printf %s \${prompt}",
            "printf %s \$((1 + {prompt}))",
            "printf %s \$[1 + {prompt}]",
            "printf %s \"a \\\" b {prompt}\"",
            // Unas comillas dentro de otras.
            "printf %s \"\$(printf %s \"{prompt}\")\"",
            "printf %s \"\${x:-\"{prompt}\"}\"",
            "printf %s \"\${ echo } \"{prompt}\"; }\"",
            "printf %s \"\${| echo } \"{prompt}\"; }\"",
            "printf %s \"`printf %s \"{prompt}\"`\"",
            "printf %s \"\$(printf ')' \"{prompt}\")\"",
            "printf %s \"\$(printf \\) \"{prompt}\")\"",
            "printf %s \"\$(case a in a) printf %s \"{prompt}\";; esac)\"",
            "printf %s \"\$(date)\$(printf %s \"{prompt}\")\"",
            "printf %s \$(( ((1)) + {prompt} ))",
            "((1 + {prompt}))",
            "printf %s {prompt} \"a",
            // Sin marcador la petición va al final, que aquí es dentro.
            "printf %s \"a",
        )
        for (template in bad) {
            assertTrue(template, AgentRequest.isQuoted(template, Shell.POSIX))
            assertTrue(template, AgentRequest.isQuoted(template, windows = false))
            assertNull(template, AgentRequest.command(template, prompt, t, Shell.POSIX))
        }
        val good = listOf(
            "printf %s {prompt}",
            "printf %s",
            "printf %s \"it's\" 'a \"b' {prompt}",
            "printf %s --ask={prompt} \"\$HOME\"",
            "printf %s \"\\\"\" {prompt} {title} {id}",
            "printf %s \\' {prompt}",
            "FOO='a b' printf %s 'a\\b' {prompt}",
            "printf %s \"\$(printf hola)\" {prompt}",
            "printf %s \"\${HOME}\" \"a `printf b` c\" {prompt}",
            "printf %s \$((5*60)) {prompt}",
        )
        // Aquí la shell parte el texto en palabras, pero no ejecuta nada.
        val split = AgentRequest.command("printf %s \$(printf %s {prompt})", prompt, t, Shell.POSIX)!!
        assertTrue(split, "Fix" in run("/bin/sh", split))
        assertFalse(split, made.exists())
        for (template in good) {
            val line = AgentRequest.command(template, prompt, t, Shell.POSIX)!!
            for (shell in listOf("/bin/sh", "/bin/bash", "/bin/zsh").filter { File(it).exists() }) {
                assertTrue("$shell: $line", prompt in run(shell, line))
                assertFalse("$shell: $template", made.exists())
            }
        }
    }

    @Test
    fun `cada shell tiene sus comillas y su escape`() {
        fun quoted(template: String, shell: Shell) = AgentRequest.isQuoted(template, shell)
        for (shell in Shell.entries) {
            assertFalse(quoted(AgentRequest.DEFAULT_COMMAND, shell))
            assertFalse(quoted("codex", shell))
            assertFalse(quoted("", shell))
            assertTrue(quoted("claude \"{prompt}\"", shell))
        }
        assertTrue(quoted("echo 'a\\' {prompt}", Shell.FISH))
        assertTrue(quoted("claude '{prompt}'", Shell.POWERSHELL))
        assertTrue(quoted("claude \u201C{prompt}\u201D", Shell.POWERSHELL))
        assertTrue(quoted("claude `{prompt}", Shell.POWERSHELL))
        assertTrue(quoted("claude ^{prompt}", Shell.CMD))
        assertTrue(quoted("claude \"\$(echo \"{prompt}\")\"", Shell.POWERSHELL))
        assertTrue(quoted("claude --% {prompt}", Shell.POWERSHELL))
        assertFalse(quoted("claude \"\$(Get-Date)\" {prompt}", Shell.POWERSHELL))
        // En Windows la barra es la de las rutas, y para cmd la comilla simple es una letra.
        for (shell in listOf(Shell.POWERSHELL, Shell.CMD)) {
            assertFalse(quoted("agent --log C:\\logs\\{id} {prompt}", shell))
        }
        assertFalse(quoted("agent it's {prompt}", Shell.CMD))
        assertFalse(AgentRequest.isQuoted("C:\\bin\\claude.exe {prompt}", windows = true))
        assertTrue(AgentRequest.isQuoted("claude '{prompt}'", windows = true))
    }

    // --------------------------------------------------------- comillas

    @Test
    fun `posix deja pasar cualquier texto literal`() {
        assumeTrue(File("/bin/sh").exists())
        val nasty = "it's \$HOME `id` \$(date) !! \\n \"dobles\" ; & | > *"
        val line = "printf %s ${Shell.POSIX.quote(nasty)}"

        assertEquals(nasty, run("/bin/sh", line))
        if (File("/bin/zsh").exists()) assertEquals(nasty, run("/bin/zsh", line))
        if (File("/bin/bash").exists()) assertEquals(nasty, run("/bin/bash", line))
    }

    @Test
    fun `fish escapa la barra y la comilla`() {
        assertEquals("'a\\\\b \\'c\\''", Shell.FISH.quote("a\\b 'c'"))
    }

    @Test
    fun `powershell dobla tambien las comillas tipograficas`() {
        assertEquals("'it''s \u2019\u2019ok\u2019\u2019 \$HOME'", Shell.POWERSHELL.quote("it's \u2019ok\u2019 \$HOME"))
    }

    @Test
    fun `cmd no deja una comilla doble dentro`() {
        assertEquals("\"di 'hola' & adios\"", Shell.CMD.quote("di \"hola\" & adios"))
    }

    @Test
    fun `la shell sale del ejecutable`() {
        assertEquals(Shell.POSIX, Shell.of("/bin/zsh"))
        assertEquals(Shell.POSIX, Shell.of("C:\\Program Files\\Git\\bin\\bash.exe"))
        assertEquals(Shell.FISH, Shell.of("/opt/homebrew/bin/fish"))
        assertEquals(Shell.POWERSHELL, Shell.of("C:\\Program Files\\PowerShell\\7\\pwsh.exe"))
        assertEquals(Shell.POWERSHELL, Shell.of("powershell.exe"))
        assertEquals(Shell.CMD, Shell.of("C:\\Windows\\System32\\cmd.exe"))
        assertEquals(Shell.POSIX, Shell.of("nu"))
    }

    // ------------------------------------------------------------- pestaña

    @Test
    fun `la pestana lleva el nombre del agente y el titulo`() {
        assertEquals("Codex \u00b7 Arreglar el login", AgentRequest.tabName(Agent("Codex", "codex {prompt}"), task("Arreglar el login")))
        assertEquals("Claude Code \u00b7 x", AgentRequest.tabName(AgentRequest.DEFAULT_AGENTS.single(), task("x")))
    }

    @Test
    fun `sin nombre la pestana lleva el programa`() {
        assertEquals("claude \u00b7 Arreglar el login", AgentRequest.tabName(Agent("", "claude {prompt}"), task("Arreglar el login")))
        assertEquals("gemini \u00b7 x", AgentRequest.tabName(Agent("  ", "FOO=1 /usr/local/bin/gemini -i {prompt}"), task("x")))
        assertEquals("agent \u00b7 x", AgentRequest.tabName(Agent("", "{prompt}"), task("x")))
    }

    @Test
    fun `un titulo largo se corta en la pestana`() {
        val name = AgentRequest.tabName(Agent("", "claude"), task("a".repeat(100)))

        assertEquals("claude \u00b7 " + "a".repeat(39) + "\u2026", name)
    }

    // ------------------------------------------------------------ ayudas

    /**
     * Lo que imprime [line] ejecutada por [shell] de verdad: es la única forma de saber que la
     * shell lee lo entrecomillado como un solo argumento literal. En Windows no hay `/bin/sh` y
     * estos tests se saltan.
     */
    private fun run(shell: String, line: String): String {
        val process = ProcessBuilder(shell, "-c", line).redirectErrorStream(true).start()
        process.waitFor(10, TimeUnit.SECONDS)
        return process.inputStream.bufferedReader().readText()
    }
}
