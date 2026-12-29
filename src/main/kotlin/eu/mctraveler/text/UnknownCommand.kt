package eu.mctraveler.text

import com.mojang.brigadier.exceptions.CommandSyntaxException
import net.minecraft.commands.CommandSourceStack

/** The reply to a command nobody registered, or one the sender is not allowed to see. */
object UnknownCommand {

    /** Sends the server's line when [failure] is about an unknown command, and says whether it did. */
    @JvmStatic
    fun answer(failure: CommandSyntaxException, source: CommandSourceStack): Boolean {
        if (failure.type !== CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand()) return false
        val command = failure.input.orEmpty().trim().removePrefix("/").substringBefore(' ')
        source.sendFailure(Lang.error("common.unknown-command", "command" to command))
        return true
    }
}
