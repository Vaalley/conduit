package eu.mctraveler.crystal

import eu.mctraveler.command.Audience
import eu.mctraveler.command.suggestsOnServer
import net.minecraft.commands.arguments.StringArgument
import net.minecraft.commands.arguments.IntegerArgument
import eu.mctraveler.command.onlinePlayerNames
import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Paint
import eu.mctraveler.worlds.TeleportCountdown
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer

/**
 * `/set-teleportation-crystal-energy <energy> [player]` (spec User Story 37).
 * `/spawn1` and `/spawn2` teleport the sender to the free crystal spawns.
 *
 * Nucleus sent both the bounds error and the success line to the *target*,
 * leaving the sender staring at nothing after setting someone else's energy —
 * and the success line names the target in the third person, so it was plainly
 * written for the sender. Intent Parity: it all goes to the sender
 * (deviation 5).
 */
object CrystalCommands {

    private const val NAME = "set-teleportation-crystal-energy"

    private val onlinePlayerNames = SuggestionProvider<CommandSourceStack> { context, builder ->
        SuggestionContext.suggest(context.source.onlinePlayerNames, builder)
    }

    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal(NAME)
                .requires(Audience.STAFF.gate)
                // Wholly admin-only: the gate above hides the root from everyone else.
                // The in-body adminGate below stays as a second line.
                .executes { ctx -> reply(ctx) { Paint.usage("/$NAME <energy> [player]") } }
                .then(
                    Commands.argument("energy", IntegerArgument.integer())
                        .executes { ctx ->
                            reply(ctx) { sender -> setEnergy(sender, energyArg(ctx), sender.gameProfile.name) }
                        }
                        .then(
                            Commands.argument("player", StringArgument.word())
                                .suggestsOnServer(onlinePlayerNames)
                                .executes { ctx ->
                                    reply(ctx) { sender ->
                                        setEnergy(sender, energyArg(ctx), StringArgumentType.getString(ctx, "player"))
                                    }
                                },
                        ),
                ),
        )
        // Re-read first: registration runs on startup and on every `/reload`,
        // and the destination is looked up again when the command runs, so an
        // edited config never leaves a command pointing at stale coordinates.
        CrystalSpawns.reload().indices.forEach { index ->
            dispatcher.register(
                Commands.literal(CrystalSpawns.commandName(index))
                    .executes { ctx -> reply(ctx) { sender -> spawn(sender, index) } },
            )
        }
    }

    private fun energyArg(ctx: CommandContext<CommandSourceStack>): Int =
        IntegerArgumentType.getInteger(ctx, "energy")

    /**
     * Sets [targetName]'s energy on [sender]'s behalf, returning what the
     * sender should be told.
     */
    private fun setEnergy(sender: ServerPlayer, energy: Int, targetName: String): Component {
        RegionsFeature.adminGate(sender)?.let { return it }
        // Bounds before the lookup, so a typo in the energy is not reported as
        // a missing player.
        if (energy < 0 || energy > CrystalEnergy.MAX_ENERGY) {
            return Paint.error("Energy must be between 0 and ${CrystalEnergy.MAX_ENERGY}")
        }
        val target = exactPlayer(sender.level().server, targetName)
            ?: return notOnline(targetName)
        CrystalEnergy.setEnergy(target, energy)
        return Paint.success(
            Paint.green(target.gameProfile.name),
            " now has ",
            Paint.green(energy),
            " energy",
        )
    }

    private fun spawn(sender: ServerPlayer, index: Int): Component? {
        val definition = CrystalSpawns.definitions().getOrNull(index)
            ?: return Paint.error("That spawn is no longer configured")
        TeleportCountdown.begin(sender) {
            if (!CrystalSpawns.landing(sender, definition).send(sender)) return@begin
            sender.sendSystemMessage(Paint.success("Arrived at ", Paint.green(definition.name)))
        }
        return null
    }

    private inline fun reply(
        ctx: CommandContext<CommandSourceStack>,
        handler: (ServerPlayer) -> Component?,
    ): Int {
        val player = ctx.source.playerOrException
        handler(player)?.let(player::sendSystemMessage)
        return Command.SINGLE_SUCCESS
    }
}
