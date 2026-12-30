package eu.mctraveler.text

import java.nio.file.Files
import java.nio.file.Path
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.TextColor
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LangTest {

    @AfterEach
    fun builtInText() = Lang.reset()

    @Test
    fun `a file holds one message per line, with comments and escapes`() {
        val entries = TextFile.parse("# comment\r\n\r\na.b = one\\ntwo\r\nc = \\s[Away]\\s\r\n")
        assertEquals(mapOf("a.b" to "one\ntwo", "c" to " [Away] "), entries)
    }

    @Test
    fun `a broken file says which line is wrong`() {
        for (content in listOf("ok = 1\nno separator", "ok = 1\nBad Key = 2", "ok = 1\nok = 2")) {
            val invalid = assertThrows(TextFile.Invalid::class.java) { TextFile.parse(content) }
            assertTrue(invalid.message!!.contains("line 2"), invalid.message)
        }
    }

    @Test
    fun `colour codes come from the text and never from what fills a placeholder`() {
        val line = Lang.render("%c{player}%r is 100%% here", mapOf("player" to "%aSteve"))
        assertEquals("%aSteve is 100% here", line.string)
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.RED), line.siblings.first().style.color)
    }

    @Test
    fun `newer text replaces the built-in wording and keeps what it leaves out`() {
        val unused = Lang.apply(mapOf(Lang.Source.MESSAGES to "crystal.bed = Home\nnot.a.key = x"))
        assertEquals("Home", Lang.plain("crystal.bed"))
        assertEquals("Player", Lang.plain("crystal.player"))
        assertEquals(listOf("not.a.key"), unused)
    }

    @Test
    fun `a file with an unknown placeholder is not applied at all`() {
        assertThrows(TextFile.Invalid::class.java) {
            Lang.apply(mapOf(Lang.Source.MESSAGES to "crystal.bed = Home\ncrystal.player = {nobody}"))
        }
        assertEquals("Bed", Lang.plain("crystal.bed"))
    }

    @Test
    fun `a line carries its own prefix, which can be swapped or removed`() {
        fun bed(line: String): String {
            Lang.apply(mapOf(Lang.Source.MESSAGES to "crystal.bed = $line"))
            return Lang.plain("crystal.bed")
        }
        assertEquals("ERROR Home", bed("{ERROR} Home"))
        assertEquals("INFO Home", bed("{INFO} Home"))
        assertEquals("Home", bed("Home"))
        assertEquals("Home STORE", bed("Home {STORE}"))
    }

    @Test
    fun `keys built at run time are in the file`() {
        val keys = (1..12).map { "date.month-$it" } +
            listOf("south", "west", "north", "east").map { "crystal.facing-$it" } +
            listOf("image", "audio", "video", "file").map { "discord.kind-$it" } +
            listOf("portal.corner-first", "portal.corner-second") +
            listOf("ban", "mute", "kick", "warn", "note").flatMap { listOf("moderation.type.$it", "moderation.type-lower.$it") }
        assertEquals(emptyList<String>(), keys.filter { Lang.find(it) == null })
    }

    @Test
    fun `every message key written in the code is in the file`() {
        val call = Regex("Lang\\.(?:text|plain)\\(\\s*\"([a-z0-9_.-]+)\"")
        val keys = Files.walk(Path.of("src/main/kotlin")).use { files ->
            files.filter { it.toString().endsWith(".kt") }
                .toList()
                .flatMap { file -> call.findAll(Files.readString(file)).map { it.groupValues[1] }.toList() }
        }
        assertTrue(keys.size > 300, "only ${keys.size} keys found")
        assertEquals(emptyList<String>(), keys.distinct().filter { Lang.find(it) == null })
    }
}
