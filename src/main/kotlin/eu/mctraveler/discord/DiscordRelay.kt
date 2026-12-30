package eu.mctraveler.discord

import eu.mctraveler.text.Lang
import eu.mctraveler.text.Paint
import net.minecraft.network.chat.Component

/**
 * How a message from the Discord channel reads in game (observer#19, observer#20): a clickable
 * `[ᴅɪѕᴄᴏʀᴅ]` tag, the sender's server nickname (gold for a Donator), their text, and one
 * `[image.png]`-style link per file, each opening the Discord message that carries it.
 */
object DiscordRelay {
    /** Discord's own limit on files per message. */
    const val MAX_ATTACHMENTS = 10

    private val KINDS = setOf("image", "audio", "video", "file")
    private val EXTENSION = Regex("[A-Za-z0-9]{1,10}")
    private val MESSAGE_URL = Regex("""https://discord\.com/channels/\d+/\d+/\d+""")

    /** `image.png`: the kind of file (`file` if unknown) and its extension, when it has a usable one. */
    fun label(kind: String?, extension: String?): String {
        val known = Lang.plain("discord.kind-${kind?.takeIf { it in KINDS } ?: "file"}")
        val suffix = extension?.takeIf(EXTENSION::matches) ?: return known
        return "$known.${suffix.lowercase()}"
    }

    /** [url] if it is a link to a Discord message, the only thing a file label may open. */
    fun messageUrl(url: String?): String? = url?.takeIf(MESSAGE_URL::matches)

    fun message(sender: String, content: String, donator: Boolean, url: String?, labels: List<String>): Component {
        val tag = Lang.text(
            "discord.relay-tag",
            "name" to Paint.runs("/discord").hover(Lang.text("discord.relay-hover"))(Lang.text("discord.relay-name")),
        )
        val line = Paint(tag, " ", (if (donator) Paint.gold else Paint.green)(sender), " ", content)
        val link = messageUrl(url)
        labels.forEachIndexed { index, label ->
            val text = if (link == null) {
                Paint(label)
            } else {
                Paint.opensUrl(link).hover(Lang.text("discord.file-hover"))(Lang.text("discord.file-link", "file" to label))
            }
            if (index > 0 || content.isNotEmpty()) line.append(" ")
            line.append(Paint("[", text, "]"))
        }
        return line
    }
}
