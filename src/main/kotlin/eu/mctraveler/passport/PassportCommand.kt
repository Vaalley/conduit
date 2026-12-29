package eu.mctraveler.passport

import com.mojang.brigadier.Command
import eu.mctraveler.command.suggestsOnServer
import net.minecraft.commands.arguments.StringArgument
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import eu.mctraveler.MCTraveler
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Lang
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.minecraft.commands.Commands
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.level.ServerPlayer

object PassportCommand {
    private val dateFormat = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC)

    fun register() {
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            dispatcher.register(
                Commands.literal("passport")
                    .executes { context -> show(context, context.source.playerOrException.gameProfile.name) }
                    .then(
                        Commands.literal("text")
                            .executes { context -> showText(context, context.source.playerOrException.gameProfile.name) }
                            .then(
                                Commands.argument("player", StringArgument.word())
                                    .suggestsOnServer { context, builder ->
                                        SuggestionContext.suggest(
                                            context.source.server.playerList.players.map { it.gameProfile.name },
                                            builder,
                                        )
                                    }
                                    .executes { context ->
                                        showText(context, StringArgumentType.getString(context, "player"))
                                    },
                            ),
                    )
                    .then(
                        Commands.argument("player", StringArgument.word())
                            .suggestsOnServer { context, builder ->
                                SuggestionContext.suggest(
                                    context.source.server.playerList.players.map { it.gameProfile.name },
                                    builder,
                                )
                            }
                            .executes { context -> show(context, StringArgumentType.getString(context, "player")) },
                    ),
            )
        }
    }

    private fun show(context: CommandContext<CommandSourceStack>, requested: String): Int {
        val server = context.source.server
        val persistence = MCTraveler.persistence ?: return 0
        val uuid = server.playerList.getPlayerByName(requested)?.uuid ?: persistence.names.uuidFor(requested)
        if (uuid == null) {
            context.source.sendFailure(Lang.error("common.unknown-player", "player" to requested))
            return 0
        }
        if (persistence.passports.get(uuid) == null) {
            context.source.sendFailure(Lang.error("passport.not-found", "player" to requested))
            return 0
        }
        PassportMenu.open(context.source.playerOrException, uuid)
        return Command.SINGLE_SUCCESS
    }

    private fun showText(context: CommandContext<CommandSourceStack>, requested: String): Int {
        val server = context.source.server
        val persistence = MCTraveler.persistence ?: return 0
        val uuid = server.playerList.getPlayerByName(requested)?.uuid
            ?: persistence.names.uuidFor(requested)
        if (uuid == null) {
            context.source.sendFailure(Lang.error("common.unknown-player", "player" to requested))
            return 0
        }
        val passport = persistence.passports.get(uuid)
        if (passport == null) {
            context.source.sendFailure(Lang.error("passport.not-found", "player" to requested))
            return 0
        }
        val name = persistence.names.usernameFor(uuid) ?: requested
        val regionService = RegionsFeature.requireService()
        val liveRegions = passport.regions.keys.count { regionService.byStableId(it) != null }
        val embassyCount = PassportJson.embassyCount(passport, regionService)
        context.source.sendSuccess(
            {
                Lang.text(
                    "passport.text-header",
                    "player" to name,
                    "date" to dateFormat.format(Instant.ofEpochMilli(passport.firstJoin)),
                )
            },
            false,
        )
        context.source.sendSuccess(
            {
                Lang.text(
                    "passport.text-places",
                    "biomes" to passport.biomes.size,
                    "dimensions" to passport.dimensions.size,
                    "regions" to liveRegions,
                    "embassies" to embassyCount,
                )
            },
            false,
        )
        context.source.sendSuccess(
            {
                Lang.text(
                    "passport.text-distance",
                    "walked" to PassportFormatting.formatDistance(passport.distance.walk),
                    "ridden" to PassportFormatting.formatDistance(passport.distance.ride),
                    "flown" to PassportFormatting.formatDistance(passport.distance.fly),
                    "swum" to PassportFormatting.formatDistance(passport.distance.swim),
                )
            },
            false,
        )
        context.source.sendSuccess(
            { Lang.text("passport.text-totals", "deaths" to passport.deaths, "mined" to passport.blocksMined) },
            false,
        )
        val recentStamps = passport.stamps.entries
            .sortedByDescending { it.value }
            .take(3)
            .map { (id, _) ->
                Stamps.byId(id)?.let { "${it.icon} ${it.title}" } ?: id
            }
            .joinToString(", ")
            .ifEmpty { Lang.plain("passport.no-stamps") }
        context.source.sendSuccess(
            {
                Lang.text("passport.text-stamps", "count" to passport.stamps.size, "total" to Stamps.ALL.size, "recent" to recentStamps)
            },
            false,
        )
        return Command.SINGLE_SUCCESS
    }
}
