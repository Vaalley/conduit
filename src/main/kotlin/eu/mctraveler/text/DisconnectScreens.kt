package eu.mctraveler.text

import eu.mctraveler.MCTraveler
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket

/**
 * Puts the `disconnect.` lines of `messages.txt` on the screen a player is shown when the
 * server turns them away or lets them go. Vanilla sends a translation key that the player's
 * game words by itself; here the key is swapped for our text on the way out.
 *
 * `multiplayer.disconnect.server_full` and `disconnect.timeout` are the file's
 * `disconnect.server_full` and `disconnect.timeout`. A reason with no line stays vanilla's.
 */
object DisconnectScreens {

    /** Set by `/restart`, so the closing server says it will be back. */
    @Volatile
    var restarting = false

    private val PREFIXES = listOf("multiplayer.disconnect.", "disconnect.")
    private val CAPITAL = Regex("[A-Z]")

    /** [packet] with its reason reworded, or [packet] itself when it is not a disconnect. */
    fun rewrite(packet: Packet<*>): Packet<*> = try {
        when (packet) {
            is ClientboundDisconnectPacket -> ClientboundDisconnectPacket(reword(packet.reason()))
            is ClientboundLoginDisconnectPacket -> ClientboundLoginDisconnectPacket(reword(packet.reason()))
            else -> packet
        }
    } catch (failure: Exception) {
        MCTraveler.LOGGER.warn("Could not reword a disconnect reason", failure)
        packet
    }

    fun reword(reason: Component): Component {
        val contents = reason.contents
        val siblings = reason.siblings.map(::reword)
        val key = (contents as? TranslatableContents)?.let(::messageKey)
        if (key == null) {
            if (siblings == reason.siblings) return reason
            val copy = reason.plainCopy().setStyle(reason.style)
            siblings.forEach(copy::append)
            return copy
        }
        val argument = (contents as TranslatableContents).args.firstOrNull()
        val value = if (argument is Component) reword(argument) else argument
        val line = Lang.text(key, *listOfNotNull(value?.let { placeholder(key) to it }).toTypedArray())
        val out = Component.empty().setStyle(reason.style).append(line)
        siblings.forEach(out::append)
        return out
    }

    /** The `messages.txt` key for [contents], or null when the file has no line for it. */
    private fun messageKey(contents: TranslatableContents): String? {
        val prefix = PREFIXES.firstOrNull { contents.key.startsWith(it) } ?: return null
        var name = contents.key.removePrefix(prefix).replace(CAPITAL) { "_" + it.value.lowercase() }
        if (name == "server_shutdown" && restarting) name = "server_restarting"
        return "disconnect.$name".takeIf { Lang.find(it) != null }
    }

    /** What the one thing vanilla fills into a reason is called in the file. */
    private fun placeholder(key: String): String = when {
        key.endsWith(".expiration") -> "date"
        key.endsWith("outdated_client") || key.endsWith("incompatible") -> "version"
        else -> "reason"
    }
}
