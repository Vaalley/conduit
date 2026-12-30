package eu.mctraveler.text

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Keeps wording in messages.txt and help.txt. Every string in the code that reads like text (two
 * words, a capitalised word or a colour code) has to be listed in `allowed-literals.txt`, so that a
 * new message written straight into the code fails here. A single lower-case word is not caught.
 */
class NoWordingInCodeTest {

    /** Strings and characters are kept, comments dropped. */
    private val token = Regex("\"\"\"[\\s\\S]*?\"\"\"|\"(?:[^\"\\\\\\n]|\\\\.)*\"|'(?:[^'\\\\\\n]|\\\\.)'|//[^\\n]*|/\\*[\\s\\S]*?\\*/")
    private val filled = Regex("\\$\\{[^}]*}|\\$\\w+|\\\\.")
    private val prose = Regex("[A-Za-z]{2,}[,.:]? [A-Za-z]{2,}|^\\W*[A-Z][a-z]+|%[0-9a-fk-or]")

    /** Lines whose strings only ever reach the log or a developer. */
    private val internal = Regex("LOGGER|logger\\.|^\\s*import |println|require\\(|check(NotNull)?\\(|error\\(\"|Exception\\(|@[A-Z]")

    private fun wording(): List<String> = listOf("src/main/kotlin", "src/main/java").flatMap { root ->
        Files.walk(Path.of(root)).use { paths ->
            paths.map { it.toString().replace('\\', '/') }
                .filter { it.endsWith(".kt") || it.endsWith(".java") }
                // The importer is an offline tool, text/ is what reads the files, and identity/ holds
                // account names rather than wording.
                .filter { "/importer/" !in it && "/eu/mctraveler/text/" !in it && "/identity/" !in it }
                .toList()
        }
    }.sorted().flatMap { file ->
        val code = token.replace(Files.readString(Path.of(file)).replace("\r", "")) {
            if (it.value.startsWith("/")) "" else it.value
        }
        val name = file.substringAfter("src/main/")
        code.lines().filterNot { internal.containsMatchIn(it) }
            .flatMap { line -> token.findAll(line).map { it.value }.toList() }
            .filter { it.startsWith("\"") }
            .map { it.trim('"') }
            .filter { prose.containsMatchIn(filled.replace(it, "")) }
            .map { "$name: $it" }
    }.distinct()

    @Test
    fun `no new wording is written straight into the code`() {
        val allowed = checkNotNull(javaClass.getResource("/allowed-literals.txt")).readText()
            .lines().filterNot { it.isBlank() || it.startsWith("#") }.toSet()
        val unlisted = wording().filterNot { it in allowed }
        Files.createDirectories(Path.of("build"))
        Files.write(Path.of("build/unlisted-literals.txt"), unlisted)
        assertEquals(
            emptyList<String>(),
            unlisted,
            "Put player-facing text in messages.txt. If no player ever reads these, add them to allowed-literals.txt",
        )
    }
}
