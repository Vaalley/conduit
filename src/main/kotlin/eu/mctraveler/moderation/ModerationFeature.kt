package eu.mctraveler.moderation

import eu.mctraveler.command.Audience
import eu.mctraveler.command.suggestsOnServer
import net.minecraft.commands.arguments.StringArgument
import net.minecraft.commands.arguments.IntegerArgument
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.suggestion.SuggestionProvider
import eu.mctraveler.MCTraveler
import eu.mctraveler.command.CommandTree
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.region.RegionWorlds
import eu.mctraveler.text.Lang
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import java.net.InetSocketAddress
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.PlayerChatMessage
import net.minecraft.server.players.NameAndId
import net.minecraft.server.level.ServerPlayer

object ModerationFeature {
    val playerSuggestions: SuggestionProvider<CommandSourceStack> = SuggestionProvider { context, builder ->
        val online = context.source.server.playerList.players.map { it.gameProfile.name }
        val known = MCTraveler.persistence?.names?.knownUsernames().orEmpty()
        SuggestionContext.suggest((online + known).distinct(), builder)
    }

    private val dateFormat = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC)
    private data class PendingLogin(val uuid: java.util.UUID, val at: Long, val ip: String?)
    private val pendingLogins = ArrayDeque<PendingLogin>()

    fun register() {
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register { _, sender, _ ->
            allowMuted(sender)
        }
        ServerMessageEvents.ALLOW_COMMAND_MESSAGE.register { _, source, _ ->
            source.player?.let(::allowMuted) ?: true
        }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
            ActionRecorder.clear(handler.player.uuid)
            try {
                MCTraveler.persistence?.players?.setLogoutMetadata(
                    handler.player.uuid,
                    System.currentTimeMillis(),
                    eu.mctraveler.region.RegionWorlds.legacyName(handler.player.level().dimension()),
                    handler.player.x,
                    handler.player.y,
                    handler.player.z,
                )
            } catch (failure: Exception) {
                MCTraveler.LOGGER.error("Failed to save logout metadata for ${handler.player.gameProfile.name}", failure)
            }
        }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ ->
            val ip = (handler.getRemoteAddress() as? InetSocketAddress)?.address?.hostAddress
            pendingLogins += PendingLogin(handler.player.uuid, System.currentTimeMillis(), ip)
        }
        ServerTickEvents.END_SERVER_TICK.register {
            val players = MCTraveler.persistence?.players ?: return@register
            while (true) {
                val pending = pendingLogins.removeFirstOrNull() ?: break
                try {
                    players.setLoginMetadata(pending.uuid, pending.at, pending.ip)
                } catch (failure: Exception) {
                    MCTraveler.LOGGER.error("Failed to save login metadata for ${pending.uuid}", failure)
                }
            }
        }
        ServerLifecycleEvents.SERVER_STOPPING.register {
            MCTraveler.persistence?.actions?.flush()
        }
        ActionRecorder.register()
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            CommandTree.removeRootCommands(dispatcher, "ban", "banlist", "kick", "pardon")
            registerCommands(dispatcher)
        }
    }

    fun isMuted(player: ServerPlayer): Boolean = MCTraveler.persistence?.punishments?.activeMute(player.uuid) != null

    fun authorized(source: CommandSourceStack): Boolean {
        val player = source.player ?: return true
        if (RegionsFeature.isAdmin(player)) return true
        source.sendFailure(Lang.text("common.admin-only"))
        return false
    }

    fun allowMuted(player: ServerPlayer): Boolean {
        val mute = MCTraveler.persistence?.punishments?.activeMute(player.uuid) ?: return true
        player.sendSystemMessage(
            Lang.text("moderation.muted-notice", "reason" to mute.reason, "time" to remaining(mute.expiresAt)),
        )
        return false
    }

    fun loginDenial(nameAndId: NameAndId): Component? {
        val punishment = MCTraveler.persistence?.punishments?.activeBan(nameAndId.id()) ?: return null
        return Lang.text(
            "moderation.banned-screen",
            "reason" to punishment.reason,
            "expiry" to expiryLine(punishment.expiresAt),
        )
    }

    private fun registerCommands(dispatcher: com.mojang.brigadier.CommandDispatcher<CommandSourceStack>) {
        val gate = Audience.STAFF.gate
        // Moderators are not given /mute (it is not on their list), only the admins.
        val adminGate = Audience.ADMIN.gate
        dispatcher.register(
            Commands.literal("ban").requires(gate)
                .then(target("player").then(tail("tail").executes { context -> ban(context.source, target(context), tail(context)) }))
                .then(target("player").executes { context -> ban(context.source, target(context), null) }),
        )
        dispatcher.register(
            Commands.literal("unban").requires(gate)
                .then(target("player").executes { context -> lift(context.source, target(context), PunishmentType.BAN) }),
        )
        dispatcher.register(
            Commands.literal("pardon").requires(gate)
                .then(target("player").executes { context -> lift(context.source, target(context), PunishmentType.BAN) }),
        )
        dispatcher.register(
            Commands.literal("banlist").requires(gate)
                .executes { context -> banList(context.source, 1) }
                .then(
                    Commands.argument("page", IntegerArgument.integer(1))
                        .executes { context -> banList(context.source, IntegerArgumentType.getInteger(context, "page")) },
                ),
        )
        dispatcher.register(
            Commands.literal("mute").requires(adminGate)
                .then(target("player").then(tail("tail").executes { context -> mute(context.source, target(context), tail(context)) }))
                .then(target("player").executes { context -> mute(context.source, target(context), null) }),
        )
        dispatcher.register(
            Commands.literal("unmute").requires(adminGate)
                .then(target("player").executes { context -> lift(context.source, target(context), PunishmentType.MUTE) }),
        )
        dispatcher.register(
            Commands.literal("kick").requires(gate)
                .then(target("player").then(tail("tail").executes { context -> kick(context.source, target(context), tail(context)) }))
                .then(target("player").executes { context -> kick(context.source, target(context), null) }),
        )
        dispatcher.register(
            Commands.literal("warn").requires(gate)
                .then(
                    target("player").then(
                        Commands.argument("reason", StringArgument.greedyString())
                            .executes { context -> warn(context.source, target(context), StringArgumentType.getString(context, "reason")) },
                    ),
                ),
        )
        dispatcher.register(
            Commands.literal("warnings").requires(gate)
                .then(target("player").executes { context -> warnings(context.source, target(context)) }),
        )
        dispatcher.register(
            Commands.literal("unwarn").requires(gate)
                .then(
                    Commands.argument("id", IntegerArgument.integer(1))
                        .executes { context -> unwarn(context.source, IntegerArgumentType.getInteger(context, "id")) },
                ),
        )
        dispatcher.register(
            Commands.literal("history").requires(gate)
                .then(target("player").executes { context -> history(context.source, target(context)) }),
        )
        dispatcher.register(
            Commands.literal("note").requires(gate)
                .then(
                    target("player").then(
                        Commands.argument("text", StringArgument.greedyString())
                            .executes { context -> note(context.source, target(context), StringArgumentType.getString(context, "text")) },
                    ),
                ),
        )
        WhoisCommand.register(dispatcher, gate)
        ActionRecorder.registerCommands(dispatcher, gate)
        InvseeMenu.registerCommand(dispatcher, gate)
    }

    private fun target(name: String) =
        Commands.argument(name, StringArgument.word()).suggestsOnServer(playerSuggestions)

    private fun tail(name: String) =
        Commands.argument(name, StringArgument.greedyString())

    private fun target(context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>): String =
        StringArgumentType.getString(context, "player")

    private fun tail(context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>): String =
        StringArgumentType.getString(context, "tail")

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

    private fun staff(source: CommandSourceStack): Pair<java.util.UUID?, String> =
        source.player?.let { it.uuid to it.gameProfile.name } ?: (null to Lang.plain("moderation.console"))

    private fun ban(source: CommandSourceStack, name: String, rawTail: String?): Int {
        if (!authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val parsed = parseTail(rawTail)
        val (staff, staffName) = staff(source)
        val punishment = store().add(
            PunishmentType.BAN, resolved.first, resolved.second, staff, staffName, parsed.reason,
            parsed.duration?.let { System.currentTimeMillis() + it },
        )
        if (parsed.duration == null) eu.mctraveler.guestbook.GuestbookFeature.erase(resolved.first)
        source.server.playerList.getPlayer(resolved.first)?.connection?.disconnect(
            checkNotNull(loginDenial(NameAndId(resolved.first, resolved.second))),
        )
        source.sendSystemMessage(
            Lang.text("moderation.banned", "player" to resolved.second, "duration" to durationText(parsed.duration), "reason" to parsed.reason),
        )
        return punishment.id
    }

    private fun mute(source: CommandSourceStack, name: String, rawTail: String?): Int {
        if (!authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val parsed = parseTail(rawTail)
        val (staff, staffName) = staff(source)
        store().add(
            PunishmentType.MUTE, resolved.first, resolved.second, staff, staffName, parsed.reason,
            parsed.duration?.let { System.currentTimeMillis() + it },
        )
        source.sendSystemMessage(
            Lang.text("moderation.muted", "player" to resolved.second, "duration" to durationText(parsed.duration), "reason" to parsed.reason),
        )
        return 1
    }

    private fun lift(source: CommandSourceStack, name: String, type: PunishmentType): Int {
        if (!authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val lifted = store().lift(type, resolved.first, staff(source).second)
            ?: run {
                source.sendFailure(Lang.text("moderation.nothing-to-lift", "type" to Lang.plain("moderation.type-lower.${type.name.lowercase()}"), "player" to resolved.second))
                return 0
            }
        source.sendSystemMessage(Lang.text("moderation.lifted", "type" to typeName(type), "player" to lifted.targetName))
        return 1
    }

    private fun kick(source: CommandSourceStack, name: String, rawReason: String?): Int {
        if (!authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val reason = rawReason?.trim()?.takeIf(String::isNotEmpty) ?: noReason()
        val target = source.server.playerList.getPlayer(resolved.first)
            ?: run {
                source.sendFailure(Lang.text("moderation.offline", "player" to resolved.second))
                return 0
            }
        val (staff, staffName) = staff(source)
        store().add(PunishmentType.KICK, resolved.first, resolved.second, staff, staffName, reason, null, active = false)
        target.connection.disconnect(Lang.text("moderation.kick-screen", "reason" to reason))
        source.sendSystemMessage(Lang.text("moderation.kicked", "player" to resolved.second, "reason" to reason))
        return 1
    }

    private fun warn(source: CommandSourceStack, name: String, reason: String): Int {
        if (!authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val text = reason.trim().ifEmpty { noReason() }
        val (staff, staffName) = staff(source)
        store().add(PunishmentType.WARN, resolved.first, resolved.second, staff, staffName, text, null)
        source.server.playerList.getPlayer(resolved.first)?.sendSystemMessage(Lang.text("moderation.you-were-warned", "reason" to text))
        source.sendSystemMessage(Lang.text("moderation.warned", "player" to resolved.second, "reason" to text))
        return 1
    }

    private fun warnings(source: CommandSourceStack, name: String): Int {
        if (!authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val warnings = store().history(resolved.first).filter { it.type == PunishmentType.WARN && it.active }
        if (warnings.isEmpty()) {
            source.sendSystemMessage(Lang.text("moderation.no-warnings", "player" to resolved.second))
            return 1
        }
        warnings.forEach {
            source.sendSystemMessage(
                Lang.text(
                    "moderation.warning-line",
                    "id" to it.id,
                    "date" to dateFormat.format(Instant.ofEpochMilli(it.createdAt)),
                    "staff" to it.staffName,
                    "reason" to it.reason,
                ),
            )
        }
        return 1
    }

    private fun unwarn(source: CommandSourceStack, id: Int): Int {
        if (!authorized(source)) return 0
        val punishment = store().byId(id)
        if (punishment == null || punishment.type != PunishmentType.WARN || !punishment.active) {
            source.sendFailure(Lang.text("moderation.unknown-warning", "id" to id))
            return 0
        }
        store().deactivate(id, staff(source).second)
        source.sendSystemMessage(Lang.text("moderation.warning-lifted", "id" to id))
        return 1
    }

    private fun history(source: CommandSourceStack, name: String): Int {
        if (!authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val history = store().history(resolved.first)
        if (history.isEmpty()) {
            source.sendSystemMessage(Lang.text("moderation.no-history", "player" to resolved.second))
            return 1
        }
        history.forEach { punishment ->
            source.sendSystemMessage(
                Lang.text(
                    "moderation.history-line",
                    "id" to punishment.id,
                    "type" to typeName(punishment.type),
                    "date" to dateFormat.format(Instant.ofEpochMilli(punishment.createdAt)),
                    "staff" to punishment.staffName,
                    "reason" to punishment.reason,
                    "status" to status(punishment),
                ),
            )
        }
        return 1
    }

    private fun note(source: CommandSourceStack, name: String, text: String): Int {
        if (!authorized(source)) return 0
        val resolved = resolve(source, name) ?: return 0
        val (staff, staffName) = staff(source)
        store().add(PunishmentType.NOTE, resolved.first, resolved.second, staff, staffName, text, null)
        source.sendSystemMessage(Lang.text("moderation.note-added", "player" to resolved.second))
        return 1
    }

    private fun banList(source: CommandSourceStack, page: Int): Int {
        if (!authorized(source)) return 0
        val bans = store().activeBans()
        val pageEntries = bans.drop((page - 1) * 10).take(10)
        if (pageEntries.isEmpty()) {
            source.sendSystemMessage(Lang.text("moderation.no-bans"))
            return 1
        }
        pageEntries.forEach {
            source.sendSystemMessage(
                Lang.text(
                    "moderation.ban-line",
                    "id" to it.id,
                    "player" to it.targetName,
                    "reason" to it.reason,
                    "staff" to it.staffName,
                    "expiry" to expiryLine(it.expiresAt),
                ),
            )
        }
        return 1
    }

    private fun parseTail(rawTail: String?): ParsedTail {
        val tail = rawTail?.trim().orEmpty()
        if (tail.isEmpty()) return ParsedTail(null, noReason())
        val first = tail.substringBefore(' ')
        val duration = runCatching { Durations.parse(first) }.getOrNull()
        return if (duration != null || first.equals("perm", true) || first.equals("permanent", true)) {
            val reason = tail.substringAfter(' ', "").trim().ifEmpty { noReason() }
            ParsedTail(duration, reason)
        } else {
            ParsedTail(null, tail)
        }
    }

    private fun store() = checkNotNull(MCTraveler.persistence).punishments

    private data class ParsedTail(val duration: Long?, val reason: String)

    private fun durationText(duration: Long?): String =
        duration?.let { Lang.plain("moderation.duration-for", "time" to formatDuration(it)) }
            ?: Lang.plain("moderation.duration-permanent")

    private fun remaining(expiresAt: Long?): String =
        expiresAt?.let { formatDuration((it - System.currentTimeMillis()).coerceAtLeast(0)) } ?: Lang.plain("moderation.permanent-mute")

    private fun expiryLine(expiresAt: Long?): String =
        expiresAt?.let { Lang.plain("moderation.expires", "date" to dateFormat.format(Instant.ofEpochMilli(it))) }
            ?: Lang.plain("moderation.permanent-ban")

    private fun noReason(): String = Lang.plain("moderation.no-reason")

    private fun formatDuration(millis: Long): String {
        val seconds = millis / 1_000
        return when {
            seconds % 604_800 == 0L -> Lang.plain("unit.weeks", "count" to seconds / 604_800)
            seconds % 86_400 == 0L -> Lang.plain("unit.days", "count" to seconds / 86_400)
            seconds % 3_600 == 0L -> Lang.plain("unit.hours", "count" to seconds / 3_600)
            seconds % 60 == 0L -> Lang.plain("unit.minutes", "count" to seconds / 60)
            else -> Lang.plain("unit.seconds", "count" to seconds)
        }
    }

    private fun typeName(type: PunishmentType): String = Lang.plain("moderation.type.${type.name.lowercase()}")

    private fun status(punishment: Punishment): String =
        when {
            punishment.active -> Lang.plain("moderation.status-active")
            punishment.liftedBy != null -> Lang.plain("moderation.status-lifted", "staff" to punishment.liftedBy)
            else -> Lang.plain("moderation.status-expired")
        }
}
