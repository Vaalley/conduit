package eu.mctraveler.gametest

import net.minecraft.commands.ServerPlayerSuggestionContext
import net.minecraft.server.level.ServerPlayer

/**
 * The tab-completions [player]'s client would be offered for [command] (no leading
 * slash), with the cursor at the end — answered by the 26.4 suggestion tree, the way
 * the server answers a client's request.
 */
fun suggestionsOf(player: ServerPlayer, command: String): List<String> =
    player.level().server.commands.suggestionBox()
        .parse(command, ServerPlayerSuggestionContext(player))
        .computeSuggestions()
        .join()
        .list
        .map { it.text }
