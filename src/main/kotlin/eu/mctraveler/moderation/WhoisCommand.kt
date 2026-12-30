package eu.mctraveler.moderation

import com.mojang.brigadier.arguments.StringArgumentType
import eu.mctraveler.command.suggestsOnServer
import net.minecraft.commands.arguments.StringArgument
import eu.mctraveler.MCTraveler
import eu.mctraveler.passport.PassportFormatting
import eu.mctraveler.crystal.CrystalEnergy
import eu.mctraveler.passport.Passport
import eu.mctraveler.rank.RankFeature
import eu.mctraveler.region.Region
import eu.mctraveler.region.RegionWorlds
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Lang
import eu.mctraveler.vanish.VanishFeature
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.server.level.ServerPlayer

object WhoisCommand {

    fun register(dispatcher: com.mojang.brigadier.CommandDispatcher<CommandSourceStack>, gate: java.util.function.Predicate<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("whois").requires(gate)
                .then(Commands.argument("player", StringArgument.word()).suggestsOnServer(ModerationFeature.playerSuggestions).executes { context ->
                    show(context.source, StringArgumentType.getString(context, "player"))
                }),
        )
    }

    private fun show(source: CommandSourceStack, name: String): Int {
        if (!ModerationFeature.authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val (uuid, displayName) = resolved
        val online = source.server.playerList.getPlayer(uuid)
        val players = MCTraveler.persistence?.players ?: return 0
        source.sendSystemMessage(Lang.text("whois.title", "player" to displayName))
        line(source, "name", displayName)
        line(source, "uuid", uuid)
        line(source, "rank", online?.let { RankFeature.rankOf(it) } ?: players.rank(uuid) ?: unavailable())
        line(source, "online", online != null)
        if (online != null) {
            line(source, "world", worldName(RegionWorlds.legacyName(online.level().dimension())))
            line(source, "position", blockPosition(online.blockPosition()))
            line(source, "vanished", VanishFeature.isVanished(online))
        } else {
            line(source, "last-seen", players.lastLogoutAt(uuid)?.let(::relative) ?: unavailable())
            line(source, "world", players.lastLocationWorld(uuid)?.let(::worldName))
            line(source, "position", position(players.lastX(uuid), players.lastY(uuid), players.lastZ(uuid)))
        }
        line(source, "first-join", MCTraveler.persistence?.passports?.get(uuid)?.let(PassportFormatting::joined) ?: unavailable())
        line(source, "ip", players.lastIp(uuid) ?: unavailable())
        line(source, "energy", CrystalEnergy.energyOf(players, uuid))
        val regions = residentRegions(uuid)
        line(source, "regions", regions.joinToString(", ").ifEmpty { Lang.plain("whois.none") })
        val passport = MCTraveler.persistence?.passports?.get(uuid)
        if (passport != null) {
            line(
                source,
                "passport",
                Lang.plain(
                    "whois.passport-value",
                    "biomes" to passport.biomes.size,
                    "dimensions" to passport.dimensions.size,
                    "regions" to passport.regions.size,
                    "deaths" to passport.deaths,
                    "mined" to passport.blocksMined,
                    "stamps" to passport.stamps.size,
                ),
            )
        }
        val history = MCTraveler.persistence?.punishments?.history(uuid).orEmpty()
        fun active(type: PunishmentType) = history.count { it.type == type && it.active }
        line(
            source,
            "punishments",
            Lang.plain(
                "whois.punishments-value",
                "bans" to active(PunishmentType.BAN),
                "mutes" to active(PunishmentType.MUTE),
                "warnings" to active(PunishmentType.WARN),
                "notes" to active(PunishmentType.NOTE),
            ),
        )
        return 1
    }

    private fun resolve(source: CommandSourceStack, name: String): Pair<java.util.UUID, String>? {
        val persistence = MCTraveler.persistence ?: return null
        val online = source.server.playerList.getPlayerByName(name)
        val uuid = online?.uuid ?: persistence.names.uuidFor(name)
        if (uuid == null) {
            source.sendFailure(Lang.text("common.unknown-player", "player" to name))
            return null
        }
        return uuid to (online?.gameProfile?.name ?: persistence.names.usernameFor(uuid) ?: name)
    }

    private fun residentRegions(uuid: java.util.UUID): List<String> {
        val result = mutableListOf<String>()
        fun walk(regions: List<Region>) {
            regions.forEach {
                if (it.isResident(uuid)) result += it.title
                walk(it.subRegions)
            }
        }
        walk(RegionsFeature.requireService().roots)
        return result
    }

    private fun line(source: CommandSourceStack, label: String, value: Any?) {
        val shown = when (value) {
            null -> unavailable()
            true -> Lang.plain("whois.true")
            false -> Lang.plain("whois.false")
            else -> value
        }
        source.sendSystemMessage(Lang.text("whois.line", "label" to Lang.plain("whois.$label"), "value" to shown))
    }

    /** A world's name as staff read it: the file can rename it, the stored name is left alone. */
    private fun worldName(world: String): String = Lang.find("whois.world-name.$world") ?: world

    private fun unavailable(): String = Lang.plain("whois.unavailable")

    private fun position(x: Double?, y: Double?, z: Double?): String =
        if (x == null || y == null || z == null) unavailable() else "${x.toInt()} ${y.toInt()} ${z.toInt()}"

    private fun blockPosition(position: net.minecraft.core.BlockPos): String =
        "${position.x} ${position.y} ${position.z}"

    private fun relative(value: Long?): String {
        val millis = (System.currentTimeMillis() - (value ?: System.currentTimeMillis())).coerceAtLeast(0)
        val seconds = millis / 1_000
        return when {
            seconds < 60 -> Lang.plain("unit.seconds", "count" to seconds)
            seconds < 3_600 -> Lang.plain("unit.minutes", "count" to seconds / 60)
            seconds < 86_400 -> Lang.plain("unit.hours", "count" to seconds / 3_600)
            else -> Lang.plain("unit.days", "count" to seconds / 86_400)
        }
    }
}
