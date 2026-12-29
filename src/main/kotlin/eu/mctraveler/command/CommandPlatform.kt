package eu.mctraveler.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.serialization.MapCodec
import eu.mctraveler.mixin.CommandBoxAccessor
import java.util.function.Predicate
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.ParseContext
import net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.permissions.Permission
import net.minecraft.server.permissions.PermissionCheck
import net.minecraft.server.permissions.PermissionProviderCheck
import net.minecraft.server.permissions.PermissionSet
import net.minecraft.server.permissions.PermissionSetUnion

/*
 * Since Minecraft 26.4 a command tree is no longer kept as registered: it is converted
 * into a parse tree (sources are ParseContext) and a suggestion tree (sources are
 * SuggestionContext), and the conversion only accepts vanilla permission checks,
 * serializable argument types and custom-suggestion providers. This file adapts the
 * mod's player-centred gates and suggestion lambdas to that.
 */

/**
 * The permissions of an online [player]: vanilla's own ([vanilla]), carrying the player
 * along so a [PlayerCheck] can decide by who they are. Installed by
 * `PlayerPermissionsMixin` on `ServerPlayer.permissions()`, which is where a player's
 * command source, parse context and suggestion context all take their permissions from.
 */
class PlayerPermissions(val player: ServerPlayer, val vanilla: PermissionSet) : PermissionSet {
    override fun hasPermission(permission: Permission): Boolean = vanilla.hasPermission(permission)

    companion object {
        /** The player behind [permissions], or null when they are not a player's (console, command blocks). */
        fun playerOf(permissions: PermissionSet): ServerPlayer? = when (permissions) {
            is PlayerPermissions -> permissions.player
            is PermissionSetUnion -> permissions.permissions.firstNotNullOfOrNull(::playerOf)
            else -> null
        }
    }
}

/**
 * A permission check decided by the player whose permissions are checked. Sources that
 * are not a player (the console, command blocks) pass, the way the gates always did.
 * Never throws: it runs while the command tree is synced to a client.
 */
class PlayerCheck(private val test: (ServerPlayer) -> Boolean) : PermissionCheck {
    override fun check(permissions: PermissionSet): Boolean {
        val player = PlayerPermissions.playerOf(permissions) ?: return true
        return try {
            test(player)
        } catch (failure: Exception) {
            eu.mctraveler.MCTraveler.LOGGER.warn("Could not check ${player.gameProfile.name} against a command gate", failure)
            false
        }
    }

    // Only ever evaluated on the server; never sent or saved.
    override fun codec(): MapCodec<out PermissionCheck> = CODEC

    private companion object {
        val CODEC: MapCodec<PlayerCheck> = MapCodec.unit { PlayerCheck { false } }
    }
}

/** A `requires` predicate that lets in the players [test] accepts (and every non-player source). */
fun playerGate(test: (ServerPlayer) -> Boolean): Predicate<CommandSourceStack> =
    PermissionProviderCheck<CommandSourceStack>(PlayerCheck(test))

/**
 * Wraps a suggestion provider written against [CommandSourceStack] as a 26.4 server-side
 * suggestion: it runs with the asking player's own command source (or the server's when
 * no player asks), and with the arguments already parsed.
 */
fun serverSuggestions(provider: SuggestionProvider<CommandSourceStack>): SuggestionProvider<CommandSourceStack> =
    ServerOnlyCustomSuggestion { server, context, builder ->
        val source = (context.source.entity() as? ServerPlayer)?.createCommandSourceStack()
            ?: server.createCommandSourceStack()
        @Suppress("UNCHECKED_CAST")
        val adapted = (context as CommandContext<Any>).copyFor(source) as CommandContext<CommandSourceStack>
        provider.getSuggestions(adapted, builder)
    }.toBrigadier()

/** [RequiredArgumentBuilder.suggests] with a provider adapted by [serverSuggestions]. */
fun <T> RequiredArgumentBuilder<CommandSourceStack, T>.suggestsOnServer(
    provider: SuggestionProvider<CommandSourceStack>,
): RequiredArgumentBuilder<CommandSourceStack, T> = suggests(serverSuggestions(provider))

/** The online players' names, for suggestions. */
val CommandSourceStack.onlinePlayerNames: List<String> get() = server.playerNames.toList()

/** The tree commands are parsed (and their requirements checked) against. */
@Suppress("UNCHECKED_CAST")
val Commands.parseDispatcher: CommandDispatcher<ParseContext>
    get() = (parseBox() as CommandBoxAccessor).`mctraveler$dispatcher`() as CommandDispatcher<ParseContext>

/** The tree that answers tab-completion. */
@Suppress("UNCHECKED_CAST")
val Commands.suggestionDispatcher: CommandDispatcher<SuggestionContext>
    get() = (suggestionBox() as CommandBoxAccessor).`mctraveler$dispatcher`() as CommandDispatcher<SuggestionContext>
