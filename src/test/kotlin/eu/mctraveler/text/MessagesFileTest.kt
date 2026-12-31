package eu.mctraveler.text

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Checks the real `messages.txt` and `help.txt`. Other tests read the frozen wording in
 * `src/test-wording`, so these are what stand between a slip in an edit and the players.
 */
class MessagesFileTest {

    private fun problems(check: (Lang.Source, Map<String, String>, Map<String, String>) -> List<String>) =
        Lang.Source.entries.flatMap { source ->
            val real = TextFile.parse(Lang.bundledContent(source))
            val frozen = TextFile.parse(Files.readString(Path.of("src/test-wording", source.fileName)))
            check(source, real, frozen)
        }

    private fun at(source: Lang.Source, key: String): String {
        val line = Lang.bundledContent(source).lines().indexOfFirst { it.substringBefore('=').trim() == key } + 1
        return "${source.fileName} line $line, $key"
    }

    @Test
    fun `no message has been lost or renamed`() {
        val missing = problems { source, real, frozen -> (frozen.keys - real.keys).map { "${source.fileName}: $it" } }
        assertEquals(emptyList<String>(), missing, "also in src/test-wording but gone from the real file")
    }

    @Test
    fun `placeholders are ones the server fills in`() {
        val unknown = problems { source, real, frozen ->
            real.flatMap { (key, value) ->
                val original = frozen[key] ?: return@flatMap emptyList()
                val extra = TextFile.placeholders(value) - TextFile.placeholders(original) - Lang.PREFIXES.toSet()
                extra.map { "${at(source, key)}: {$it}" }
            }
        }
        assertEquals(emptyList<String>(), unknown)
    }

    @Test
    fun `colour codes are written with a percent sign`() {
        val ampersand = Regex("&[0-9a-fk-or]")
        val wrong = problems { source, real, _ ->
            real.filterValues(ampersand::containsMatchIn).keys.map { at(source, it) }
        }
        assertEquals(emptyList<String>(), wrong, "players would see these codes as text; use % instead of &")
    }
}
