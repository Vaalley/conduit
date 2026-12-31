package eu.mctraveler.text

import java.nio.file.Files
import java.nio.file.Path
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor

/**
 * Every piece of text the mod shows, looked up by key in `messages.txt` and `help.txt`
 * (`src/main/resources/mctraveler/`).
 *
 * The files built into the jar are the fallback for every key; [apply] lays a newer copy
 * over them, which is how `/reload` changes wording without a new build.
 *
 * Values use the `%` colour codes of [Markdown]. Colours are read from the file only, never
 * from what fills a placeholder, so a player cannot style a message through their input.
 *
 * Look text up when it is shown, not once at startup, or a reload will not reach it.
 */
object Lang {

    enum class Source(val fileName: String) {
        MESSAGES("messages.txt"),
        HELP("help.txt"),
    }

    private val bundled: Map<Source, Map<String, String>> by lazy {
        // Set only by the tests, which expect frozen wording so that editing the real files
        // does not break them. See src/test-wording.
        val frozen = System.getProperty("mctraveler.testWordingDir")?.let { Path.of(it) }
        Source.entries.associateWith { source ->
            val entries = TextFile.parse(bundledContent(source))
            if (frozen == null) entries else entries + TextFile.parse(Files.readString(frozen.resolve(source.fileName)))
        }
    }

    @Volatile
    private var overrides: Map<Source, Map<String, String>> = emptyMap()

    /** The file as built into this jar. */
    fun bundledContent(source: Source): String {
        val path = "/mctraveler/${source.fileName}"
        val stream = checkNotNull(Lang::class.java.getResourceAsStream(path)) { "$path is missing from the jar" }
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /**
     * Uses [files] in place of the built-in text. Either all of them are taken or, when one
     * is broken, none are and [TextFile.Invalid] says why. Keys a file leaves out keep their
     * built-in wording; the returned names are keys no built-in text has.
     */
    fun apply(files: Map<Source, String>): List<String> {
        val unknown = mutableListOf<String>()
        val parsed = files.mapValues { (source, content) ->
            val entries = try {
                TextFile.parse(content)
            } catch (invalid: TextFile.Invalid) {
                throw TextFile.Invalid("${source.fileName}: ${invalid.message}")
            }
            val known = bundled.getValue(source)
            for ((key, value) in entries) {
                val original = known[key]
                if (original == null) {
                    unknown += key
                    continue
                }
                val extra = TextFile.placeholders(value) - TextFile.placeholders(original) - PREFIXES.toSet()
                if (extra.isNotEmpty()) {
                    throw TextFile.Invalid("${source.fileName}: '$key' has no placeholder {${extra.first()}}")
                }
            }
            entries
        }
        overrides = parsed
        return unknown
    }

    /** Goes back to the built-in text. */
    fun reset() {
        overrides = emptyMap()
    }

    /** The value of [key] as written in its file, or null when no file has it. */
    fun find(key: String, source: Source = Source.MESSAGES): String? =
        overrides[source]?.get(key) ?: bundled.getValue(source)[key]

    private fun template(key: String): String = find(key) ?: key

    /** [key] as a styled component, with each `{name}` replaced by its argument. */
    fun text(key: String, vararg args: Pair<String, Any?>): MutableComponent =
        render(template(key), args.toMap())

    /** [key] from help.txt as a styled component. */
    fun help(key: String, vararg args: Pair<String, Any?>): MutableComponent =
        render(find(key, Source.HELP) ?: key, args.toMap())

    /** [key] as bare text, for places that cannot hold colour. */
    fun plain(key: String, vararg args: Pair<String, Any?>): String = render(template(key), args.toMap()).string

    /** The first sixteen formats are the colours; the rest are the decorations and reset. */
    private const val COLOUR_COUNT = 16

    private val TOKEN = Regex("%([0-9a-fk-or%])|\\{([a-zA-Z]+)}")

    /** The tags a line can carry to show one of the `prefix.` entries, such as `{ERROR}`. */
    internal val PREFIXES = listOf("ERROR", "SUCCESS", "INFO", "WARNING", "USAGE", "BALANCE", "STORE")

    /** A tag opening a line, which gives it the house shape: prefix, a space, then gray text. */
    private val OPENING_PREFIX = Regex("^\\{(ERROR|SUCCESS|INFO|WARNING|USAGE|BALANCE|STORE)\\} ?")

    private fun prefix(tag: String): MutableComponent = text("prefix." + tag.lowercase())

    /** Renders [template]; see [text]. */
    fun render(template: String, args: Map<String, Any?>): MutableComponent {
        OPENING_PREFIX.find(template)?.let { opening ->
            val rest = render(template.substring(opening.range.last + 1), args)
            return Paint(prefix(opening.groupValues[1]), " ", Paint.gray(rest))
        }
        val parts = mutableListOf<MutableComponent>()
        // A message written in one opening colour, with no %r, takes it as its base: the whole line
        // carries it, so pieces filled into placeholders inherit it.
        val resets = TOKEN.findAll(template).any { it.groupValues[1] == "r" }
        val base = template.takeIf { !resets && it.length > 1 && it[0] == '%' }
            ?.let { ChatFormatting.getByCode(it[1]) }
            ?.takeIf { it.ordinal < COLOUR_COUNT }
            ?.let { Style.EMPTY.withColor(it) }
            ?: Style.EMPTY
        var style = Style.EMPTY
        fun inherited(): Style = if (style.color == base.color) style.withColor(null as TextColor?) else style
        val literal = StringBuilder()

        fun flush() {
            if (literal.isEmpty()) return
            parts += Component.literal(literal.toString()).withStyle(inherited())
            literal.setLength(0)
        }

        var end = 0
        for (match in TOKEN.findAll(template)) {
            literal.append(template, end, match.range.first)
            end = match.range.last + 1
            val code = match.groupValues[1]
            val name = match.groupValues[2]
            if (code == "%") {
                literal.append('%')
                continue
            }
            if (code.isNotEmpty()) {
                flush()
                val format = checkNotNull(ChatFormatting.getByCode(code[0]))
                style = when {
                    format == ChatFormatting.RESET -> Style.EMPTY
                    // A colour drops the decorations. Leaving them unset, not false, matches [Paint].
                    format.ordinal < COLOUR_COUNT -> Style.EMPTY.withColor(format)
                    else -> style.applyFormat(format)
                }
                continue
            }
            if (name in PREFIXES) {
                flush()
                parts += prefix(name)
                continue
            }
            when (val value = args[name]) {
                // A placeholder nothing fills stays readable rather than vanishing.
                null -> literal.append(if (name in args) "" else match.value)
                is Component -> {
                    flush()
                    parts += value.copy().also { it.style = it.style.applyTo(inherited()) }
                }
                // A number reads as part of its sentence; anything else is a run of its own.
                is Number -> literal.append(value)
                else -> {
                    flush()
                    literal.append(value)
                    flush()
                }
            }
        }
        literal.append(template, end, template.length)
        flush()
        return when (parts.size) {
            0 -> Component.empty()
            1 -> parts[0].also { it.style = it.style.applyTo(base) }
            else -> parts.fold(Component.empty().withStyle(base), MutableComponent::append)
        }
    }
}
