package eu.mctraveler.seen

import com.google.common.net.InetAddresses
import eu.mctraveler.command.suggestsOnServer
import net.minecraft.commands.arguments.StringArgument
import com.mojang.brigadier.arguments.StringArgumentType
import eu.mctraveler.MCTraveler
import eu.mctraveler.passport.PassportFormatting
import eu.mctraveler.chat.ChatFeature
import eu.mctraveler.economy.Economy
import eu.mctraveler.geo.GeoIpFeature
import eu.mctraveler.moderation.ModerationFeature
import eu.mctraveler.text.Lang
import eu.mctraveler.vanish.VanishFeature
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands

/**
 * `/seen <player>`: anyone can see when a player was last on, when they first
 * joined, which country they last joined from and what they own. A vanished
 * admin reads as offline to everyone who is not an admin; the detailed,
 * admin-only view of a player is `/whois`.
 */
object SeenCommand {

    fun register() {
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            dispatcher.register(
                Commands.literal("seen").then(
                    Commands.argument("player", StringArgument.word())
                        .suggestsOnServer(ModerationFeature.playerSuggestions)
                        .executes { context -> seen(context.source, StringArgumentType.getString(context, "player")) },
                ),
            )
        }
    }

    private fun seen(source: CommandSourceStack, name: String): Int {
        val persistence = MCTraveler.persistence ?: return 0
        val online = source.server.playerList.getPlayerByName(name)
        val uuid = online?.uuid ?: persistence.names.uuidFor(name)
        if (uuid == null) {
            source.sendFailure(Lang.text("common.unknown-player", "player" to name))
            return 0
        }
        val displayName = online?.gameProfile?.name ?: persistence.names.usernameFor(uuid) ?: name
        val players = persistence.players
        val viewer = source.player
        val visibleOnline = online != null && (viewer == null || !VanishFeature.isHiddenFrom(online, viewer))
        val lastOff = players.lastLogoutAt(uuid) ?: players.lastLoginAt(uuid)
        if (!visibleOnline && lastOff == null) {
            source.sendFailure(Lang.text("seen.never-joined", "player" to displayName))
            return 0
        }

        val headline = if (visibleOnline) {
            Lang.text("seen.online", "player" to displayName)
        } else {
            Lang.text(
                "seen.last-seen",
                "player" to displayName,
                "time" to SeenFormat.elapsed(System.currentTimeMillis() - lastOff!!),
            )
        }
        val firstJoin = players.firstJoin(uuid)?.let(SeenFormat::date)
            ?: persistence.passports.get(uuid)?.let(PassportFormatting::joined)
        source.sendSystemMessage(headline)
        source.sendSystemMessage(line("first-joined", firstJoin ?: Lang.plain("seen.unknown")))
        source.sendSystemMessage(line("last-joined-from", countryOf(players.lastIp(uuid)) ?: Lang.plain("seen.unknown")))
        source.sendSystemMessage(line("balance", Economy.format(persistence.economy.balanceOf(uuid))))
        return 1
    }

    private fun line(label: String, value: String) =
        Lang.text("seen.line", "label" to Lang.plain("seen.$label"), "value" to value)

    private fun countryOf(ip: String?): String? {
        if (ip == null) return null
        val address = try {
            InetAddresses.forString(ip)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (ChatFeature.isPrivateAddress(address)) return null
        return GeoIpFeature.lookup(address)?.name
    }
}
