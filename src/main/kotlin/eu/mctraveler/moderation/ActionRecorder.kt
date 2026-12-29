package eu.mctraveler.moderation

import com.mojang.brigadier.arguments.StringArgumentType
import eu.mctraveler.command.suggestsOnServer
import net.minecraft.commands.arguments.StringArgument
import com.mojang.brigadier.suggestion.SuggestionProvider
import eu.mctraveler.MCTraveler
import eu.mctraveler.region.RegionWorlds
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Lang
import java.time.Duration
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.BucketItem
import net.minecraft.world.level.Level
import net.minecraft.world.phys.BlockHitResult

object ActionRecorder {
    private const val FLUSH_INTERVAL_TICKS = 20

    private val lookupTargetSuggestions = SuggestionProvider<CommandSourceStack> { context, builder ->
        if (builder.remaining.startsWith("r:")) {
            builder.buildFuture()
        } else {
            ModerationFeature.playerSuggestions.getSuggestions(context, builder)
        }
    }

    private val inspecting = mutableSetOf<java.util.UUID>()
    private data class PendingPlacement(
        val player: ServerPlayer,
        val level: Level,
        val clicked: net.minecraft.core.BlockPos,
        val target: net.minecraft.core.BlockPos,
        val beforeClicked: net.minecraft.world.level.block.state.BlockState,
        val beforeTarget: net.minecraft.world.level.block.state.BlockState,
    )
    private val pendingPlacements = mutableListOf<PendingPlacement>()

    fun register() {
        PlayerBlockBreakEvents.AFTER.register { level, player, pos, state, _ ->
            if (player is ServerPlayer) record(player, ActionType.BREAK, level, pos, state.block)
        }
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            if (player !is ServerPlayer) return@register InteractionResult.PASS
            if (inspecting.contains(player.uuid)) {
                show(player, level, hit.blockPos)
                return@register InteractionResult.FAIL
            }
            if (level.getBlockEntity(hit.blockPos) is Container) {
                record(player, ActionType.CONTAINER, level, hit.blockPos, level.getBlockState(hit.blockPos).block)
            }
            val stack = player.getItemInHand(hand)
            if (stack.item is BucketItem) {
                val type = if ((stack.item as BucketItem).content == net.minecraft.world.level.material.Fluids.EMPTY) {
                    ActionType.BUCKET_FILL
                } else {
                    ActionType.BUCKET_EMPTY
                }
                record(player, type, level, hit.blockPos, level.getBlockState(hit.blockPos).block)
            } else {
                queuePlacement(player, level, hit)
            }
            InteractionResult.PASS
        }
        AttackBlockCallback.EVENT.register { player, level, _, pos, _ ->
            if (player is ServerPlayer && inspecting.contains(player.uuid)) {
                show(player, level, pos)
                InteractionResult.FAIL
            } else {
                InteractionResult.PASS
            }
        }
        UseItemCallback.EVENT.register { player, level, hand ->
            if (player is ServerPlayer && inspecting.contains(player.uuid)) {
                show(player, level, player.blockPosition())
                InteractionResult.FAIL
            } else {
                InteractionResult.PASS
            }
        }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> clear(handler.player.uuid) }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            flushPendingPlacements()
            // The disk append is batched once a second rather than on every
            // tick someone is breaking blocks — the placement comparison
            // above still runs every tick because it inspects live state.
            if (server.tickCount % FLUSH_INTERVAL_TICKS == 0) {
                MCTraveler.persistence?.actions?.flush()
            }
        }
    }

    fun clear(uuid: java.util.UUID) {
        inspecting.remove(uuid)
    }

    fun queuePlacement(player: ServerPlayer, level: Level, hit: BlockHitResult) {
        val clicked = hit.blockPos
        val target = clicked.relative(hit.direction)
        pendingPlacements += PendingPlacement(
            player,
            level,
            clicked,
            target,
            level.getBlockState(clicked),
            level.getBlockState(target),
        )
    }

    fun flushPendingPlacements() {
        val pending = pendingPlacements.toList()
        pendingPlacements.clear()
        pending.forEach { placement ->
            val candidates = if (placement.beforeClicked.canBeReplaced()) {
                listOf(placement.clicked to placement.beforeClicked, placement.target to placement.beforeTarget)
            } else {
                listOf(placement.target to placement.beforeTarget, placement.clicked to placement.beforeClicked)
            }
            candidates.firstOrNull { (pos, before) ->
                val after = placement.level.getBlockState(pos)
                before.block != after.block &&
                    !after.isAir &&
                    (before.isAir || before.canBeReplaced())
            }?.let { (pos, _) ->
                record(
                    placement.player,
                    ActionType.PLACE,
                    placement.level,
                    pos,
                    placement.level.getBlockState(pos).block,
                )
            }
        }
    }

    fun registerCommands(
        dispatcher: com.mojang.brigadier.CommandDispatcher<CommandSourceStack>,
        gate: java.util.function.Predicate<CommandSourceStack>,
    ) {
        dispatcher.register(
            Commands.literal("inspect").requires(gate).executes { context ->
                val player = context.source.playerOrException
                if (!ModerationFeature.authorized(context.source)) return@executes 0
                if (!inspecting.add(player.uuid)) {
                    inspecting.remove(player.uuid)
                    player.sendSystemMessage(Lang.success("inspect.disabled"))
                } else {
                    player.sendSystemMessage(Lang.success("inspect.enabled"))
                }
                1
            },
        )
        dispatcher.register(
            Commands.literal("lookup").requires(gate)
                .then(
                    Commands.argument("tail", StringArgument.greedyString())
                        .suggestsOnServer(lookupTargetSuggestions)
                        .executes { context ->
                            lookupTail(context.source, StringArgumentType.getString(context, "tail"))
                        },
                ),
        )
    }

    private fun lookupTail(source: CommandSourceStack, raw: String): Int {
        val args = raw.trim().split(Regex("\\s+"), limit = 3)
        return lookup(source, args[0], args.getOrNull(1), args.getOrNull(2))
    }

    private fun record(player: ServerPlayer, type: ActionType, level: Level, pos: net.minecraft.core.BlockPos, block: net.minecraft.world.level.block.Block) {
        MCTraveler.persistence?.actions?.record(
            type, player.uuid, player.gameProfile.name, RegionWorlds.legacyName(level.dimension()),
            pos.x, pos.y, pos.z, BuiltInRegistries.BLOCK.getKey(block).toString(),
        )
    }

    private fun show(player: ServerPlayer, level: Level, pos: net.minecraft.core.BlockPos) {
        val world = RegionWorlds.legacyName(level.dimension())
        val history = MCTraveler.persistence?.actions?.at(world, pos.x, pos.y, pos.z).orEmpty().take(10)
        if (history.isEmpty()) {
            player.sendSystemMessage(Lang.text("inspect.no-history", "x" to pos.x, "y" to pos.y, "z" to pos.z))
            return
        }
        history.forEach {
            player.sendSystemMessage(
                Lang.text("inspect.line", "time" to relative(it.t), "player" to it.playerName, "action" to verb(it.type), "block" to it.block),
            )
        }
    }

    private fun lookup(source: CommandSourceStack, raw: String, rawTime: String?, action: String?): Int {
        if (!ModerationFeature.authorized(source)) return 0
        val player = source.player ?: run {
            source.sendFailure(Lang.error("lookup.players-only"))
            return 0
        }
        val since = System.currentTimeMillis() - (rawTime?.let {
            runCatching { Durations.parse(it) ?: Long.MAX_VALUE }.getOrElse {
                source.sendFailure(Lang.error("lookup.bad-duration", "duration" to rawTime))
                return 0
            }
        } ?: 86_400_000L)
        val type = when (action?.lowercase()) {
            null -> null
            "place" -> ActionType.PLACE
            "break" -> ActionType.BREAK
            "container" -> ActionType.CONTAINER
            "bucket" -> null
            else -> {
                source.sendFailure(Lang.error("lookup.unknown-action", "action" to action))
                return 0
            }
        }
        val targetUuid = if (!raw.startsWith("r:")) {
            source.server.playerList.getPlayerByName(raw)?.uuid
                ?: MCTraveler.persistence?.names?.uuidFor(raw)
                ?: run {
                    source.sendFailure(Lang.error("common.unknown-player", "player" to raw))
                    return 0
                }
        } else null
        val matching = MCTraveler.persistence?.actions?.all(since, type).orEmpty().filter {
            if (raw.startsWith("r:")) {
                val radius = raw.removePrefix("r:").toDoubleOrNull() ?: return@filter false
                val world = RegionWorlds.legacyName(player.level().dimension())
                it.world == world && player.distanceToSqr(it.x + .5, it.y + .5, it.z + .5) <= radius * radius
            } else {
                it.player == targetUuid
            }
        }.filter {
            action?.lowercase() != "bucket" || it.type == ActionType.BUCKET_FILL || it.type == ActionType.BUCKET_EMPTY
        }
        if (matching.isEmpty()) {
            source.sendSystemMessage(Lang.text("lookup.none"))
            return 1
        }
        matching.take(15).forEach {
            source.sendSystemMessage(
                Lang.text(
                    "lookup.line",
                    "time" to relative(it.t),
                    "player" to it.playerName,
                    "action" to verb(it.type),
                    "block" to it.block,
                    "x" to it.x,
                    "y" to it.y,
                    "z" to it.z,
                ),
            )
        }
        if (matching.size > 15) {
            source.sendSystemMessage(Lang.text("lookup.more", "count" to matching.size - 15))
        }
        return 1
    }

    private fun verb(type: ActionType) = when (type) {
        ActionType.PLACE -> Lang.plain("lookup.placed")
        ActionType.BREAK -> Lang.plain("lookup.broke")
        ActionType.CONTAINER -> Lang.plain("lookup.opened")
        ActionType.BUCKET_FILL -> Lang.plain("lookup.filled")
        ActionType.BUCKET_EMPTY -> Lang.plain("lookup.emptied")
    }

    private fun relative(time: Long): String {
        val seconds = Duration.ofMillis((System.currentTimeMillis() - time).coerceAtLeast(0)).seconds
        return when {
            seconds < 60 -> Lang.plain("lookup.seconds-ago", "count" to seconds)
            seconds < 3_600 -> Lang.plain("lookup.minutes-ago", "count" to seconds / 60)
            seconds < 86_400 -> Lang.plain("lookup.hours-ago", "count" to seconds / 3_600)
            else -> Lang.plain("lookup.days-ago", "count" to seconds / 86_400)
        }
    }
}
