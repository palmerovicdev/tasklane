package com.tasklane

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * Compiling against a newer IDE than `sinceBuild` can bind a harmless looking call to something the
 * oldest supported IDE lacks: a Java class rewritten in Kotlin gains a `Companion`, a method gains a
 * default argument. It compiles, it runs here, and it crashes there.
 *
 * Those two shapes are the ones the compiler picks by itself, so each one in use is listed below,
 * checked against 2026.1.5. A new one fails here: look for it in the sources of the `sinceBuild` tag
 * before adding it, or write the call another way.
 */
class PlatformFloorTest {

    @Test
    fun `the plugin only reaches companions and defaults that the oldest supported IDE has`() {
        val marker = "com/tasklane/TasklaneBundle.class"
        val url = checkNotNull(TasklaneBundle::class.java.classLoader.getResource(marker))
        val found = sortedSetOf<String>()
        var read = 0
        if (url.protocol == "jar") {
            val jar = Path.of(URI(url.path.substringBefore("!/")))
            ZipFile(jar.toFile()).use { zip ->
                zip.entries().asSequence().filter { it.name.startsWith("com/tasklane/") && it.name.endsWith(".class") }
                    .forEach { read++; found += compilerPicked(zip.getInputStream(it).readBytes()) }
            }
        } else {
            Files.walk(Path.of(url.toURI()).parent).use { files ->
                files.filter { it.toString().endsWith(".class") }.forEach { read++; found += compilerPicked(Files.readAllBytes(it)) }
            }
        }
        assertTrue("No classes read from $url", read > 100)
        assertEquals("Not checked against the oldest supported IDE", emptySet<String>(), found - CHECKED)
    }

    /** The `Owner.member` references of a class whose owner is the platform and whose shape is the compiler's choice. */
    private fun compilerPicked(bytes: ByteArray): Set<String> {
        val input = DataInputStream(bytes.inputStream())
        input.skipBytes(8)
        val size = input.readUnsignedShort()
        val text = arrayOfNulls<String>(size)
        val first = IntArray(size)
        val second = IntArray(size)
        val members = mutableListOf<Int>()
        var i = 1
        while (i < size) {
            when (val tag = input.readUnsignedByte()) {
                1 -> text[i] = input.readUTF()
                3, 4 -> input.skipBytes(4)
                5, 6 -> { input.skipBytes(8); i++ }
                7, 8, 16, 19, 20 -> first[i] = input.readUnsignedShort()
                9, 10, 11, 12, 17, 18 -> {
                    first[i] = input.readUnsignedShort()
                    second[i] = input.readUnsignedShort()
                    if (tag in 9..11) members += i
                }
                15 -> input.skipBytes(3)
                else -> error("Unknown constant $tag")
            }
            i++
        }
        return members.mapNotNullTo(HashSet()) { at ->
            val owner = text[first[first[at]]].orEmpty()
            val name = text[first[second[at]]].orEmpty()
            val platform = owner.startsWith("com/intellij/") || owner.startsWith("kotlinx/coroutines/")
            if (platform && (name == "Companion" || name.endsWith("\$default") || name.startsWith("runBlocking"))) {
                "${owner.substringAfterLast('/')}.$name"
            } else {
                null
            }
        }
    }

    private companion object {
        val CHECKED = setOf(
            "BuildersKt.launch\$default",
            "Cell.comment\$default",
            "ChannelKt.Channel\$default",
            "ClientId.Companion",
            "ColorChooserService.Companion",
            "ColorChooserService.showPopup\$default",
            "CoroutineScopeKt.cancel\$default",
            "DataKey.Companion",
            "DumbService.Companion",
            "ExtensionPointName.Companion",
            "McpToolKt.mcpFail\$default",
            "MessageDialogBuilder.Companion",
            "MutexKt.Mutex\$default",
            "Panel.group\$default",
            "Panel.row\$default",
            "Row.comment\$default",
            "SharedFlowKt.MutableSharedFlow\$default",
            "SharingStarted.Companion",
            "SharingStarted\$Companion.WhileSubscribed\$default",
            "StatusBar\$Info.set\$default",
            "SupervisorKt.SupervisorJob\$default",
            "TerminalToolWindowTabsManager.Companion",
            "ToolWindowManager.Companion",
        )
    }
}
