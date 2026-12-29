package eu.mctraveler.dragonfight

import eu.mctraveler.MCTraveler
import eu.mctraveler.mixin.EnderDragonFightAccessor
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Lang
import eu.mctraveler.text.Paint
import eu.mctraveler.worlds.Landing
import java.util.UUID
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.stats.Stats
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature
import net.minecraft.util.Prediction
import net.minecraft.world.level.dimension.end.EnderDragonFight
import net.minecraft.world.level.portal.TeleportTransition

/**
 * Owns the runtime arenas, command flow, and cleanup work for dragon fights.
 */
class DragonFightService(
    private val server: MinecraftServer,
    val state: DragonFightState,
) {
    data class Arena(
        val owner: UUID,
        val level: ServerLevel,
        val createdAt: Long,
        val guests: MutableSet<UUID>,
    )

    private val arenas = LinkedHashMap<UUID, Arena>()
    private val pendingConfirm = HashMap<UUID, Int>()
    private val pendingDeletion = LinkedHashSet<UUID>()
    private val gatewayMessages = HashMap<UUID, Int>()
    private val pendingEggs = HashMap<UUID, ItemStack>()

    fun requirementsGate(player: ServerPlayer): Component? {
        val settings = DragonFightConfig.settings()
        val endermen = player.stats.getValue(Stats.ENTITY_KILLED.get(entityType("enderman")))
        val blazes = player.stats.getValue(Stats.ENTITY_KILLED.get(entityType("blaze")))
        if (endermen >= settings.requiredEndermanKills && blazes >= settings.requiredBlazeKills) return null
        return Lang.error(
            "dragon.requirements",
            "endermen" to endermen,
            "endermen_needed" to settings.requiredEndermanKills,
            "blazes" to blazes,
            "blazes_needed" to settings.requiredBlazeKills,
        )
    }

    fun start(player: ServerPlayer): Component? {
        val currentOwner = ArenaLevels.owner(player.level().dimension())
        if (currentOwner != null) {
            return if (currentOwner == player.uuid) {
                Lang.error("dragon.already-yours")
            } else {
                Lang.error("dragon.leave-first")
            }
        }
        val own = arenas[player.uuid]
        if (own != null) {
            return enter(player, own)
        }
        if (state.isCompleted(player.uuid)) {
            return Lang.error("dragon.already-freed")
        }
        requirementsGate(player)?.let { return it }
        pendingConfirm[player.uuid] = server.tickCount
        player.sendSystemMessage(
            Lang.text(
                "dragon.intro",
                "warning" to Lang.warning("dragon.intro-warning"),
                "confirm" to Paint.runs("/dragonfight confirm")(Lang.text("dragon.confirm")),
            ),
        )
        return null
    }

    fun confirm(player: ServerPlayer): Component? {
        val started = pendingConfirm[player.uuid]
            ?: return Lang.usage("common.usage", "command" to "/dragonfight")
        pendingConfirm.remove(player.uuid)
        if (server.tickCount - started > 1200) return Lang.usage("common.usage", "command" to "/dragonfight")
        if (ArenaLevels.owner(player.level().dimension()) != null) {
            return Lang.error("dragon.leave-first")
        }
        if (state.isCompleted(player.uuid)) {
            return Lang.error("dragon.already-freed")
        }
        val existing = arenas[player.uuid]
        if (existing != null) {
            enter(player, existing)
            return null
        }
        val settings = DragonFightConfig.settings()
        val level = ArenaLevels.create(server, player.uuid, settings.borderRadius)
        val arena = Arena(player.uuid, level, System.currentTimeMillis(), LinkedHashSet())
        arenas[player.uuid] = arena
        state.putArena(player.uuid, DragonFightState.ArenaRecord(arena.createdAt, emptySet()))
        enter(player, arena)
        return null
    }

    fun enter(player: ServerPlayer, arena: Arena): Component? {
        val currentOwner = ArenaLevels.owner(player.level().dimension())
        if (currentOwner != null) return Lang.error("dragon.leave-first")
        if (player.uuid != arena.owner && player.uuid !in arena.guests) {
            return Lang.error("dragon.not-invited")
        }
        val pos = ServerLevel.END_SPAWN_POINT
        EndPlatformFeature.createEndPlatform(arena.level, pos.below(), true)
        Landing(arena.level, pos.x + 0.5, pos.y - 1.0, pos.z + 0.5, Direction.WEST.toYRot(), 0.0f).send(player)
        return null
    }

    fun leave(player: ServerPlayer): Component? {
        ArenaLevels.owner(player.level().dimension())
            ?: return Lang.error("dragon.not-in-fight")
        respawn(player)
        return null
    }

    fun invite(owner: ServerPlayer, target: ServerPlayer): Component? {
        val arena = arenas[owner.uuid] ?: return Lang.error("dragon.no-fight")
        if (target.uuid == owner.uuid) return Lang.error("dragon.invite-self")
        arena.guests += target.uuid
        state.putArena(owner.uuid, DragonFightState.ArenaRecord(arena.createdAt, arena.guests.toSet()))
        target.sendSystemMessage(
            Lang.text("dragon.invitation", "player" to owner.gameProfile.name),
        )
        return Lang.success("dragon.invited", "player" to target.gameProfile.name)
    }

    fun join(player: ServerPlayer, ownerName: String): Component? {
        val owner = server.playerList.getPlayerByName(ownerName)?.uuid
            ?: MCTraveler.persistence?.names?.uuidFor(ownerName)
            ?: return Lang.error("common.unknown-player", "player" to ownerName)
        val arena = arenas[owner] ?: return Lang.error("dragon.no-such-fight")
        if (player.uuid !in arena.guests) return Lang.error("dragon.not-invited")
        return enter(player, arena)
    }

    fun reset(admin: ServerPlayer, name: String): Component {
        val target = server.playerList.getPlayerByName(name)
        val uuid = target?.uuid ?: MCTraveler.persistence?.names?.uuidFor(name)
            ?: return Lang.error("common.unknown-player", "player" to name)
        pendingConfirm.remove(uuid)
        state.forgetCompleted(uuid)
        val arena = arenas[uuid]
        if (arena != null) {
            pendingDeletion.remove(uuid)
            arena.level.players().toList().forEach { evict(it) }
            if (arena.level.players().isEmpty()) {
                deleteArena(uuid, arena)
            } else {
                pendingDeletion += uuid
            }
        }
        return Lang.success(
            "dragon.reset",
            "player" to (target?.gameProfile?.name ?: MCTraveler.persistence?.names?.usernameFor(uuid) ?: name),
        )
    }

    fun exitPortal(level: ServerLevel, entity: Entity): TeleportTransition? {
        if (entity !is ServerPlayer) return null
        val owner = ArenaLevels.owner(level.dimension()) ?: return null
        val transition = entity.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING)
        if (arenas[owner] == null) return transition
        if (entity.uuid != owner) return transition
        state.markCompleted(owner)
        takeDragonEgg(level, entity)
        pendingDeletion += owner
        entity.sendSystemMessage(Lang.success("dragon.freed"))
        return transition
    }

    fun gatewayBlocked(level: ServerLevel, entity: Entity) {
        val player = entity as? ServerPlayer ?: return
        val now = server.tickCount
        if (now - (gatewayMessages[player.uuid] ?: Int.MIN_VALUE) < 60) return
        gatewayMessages[player.uuid] = now
        player.sendSystemMessage(Lang.error("dragon.gateways-sealed"))
    }

    fun tick() {
        if (pendingDeletion.isNotEmpty()) {
            pendingDeletion.toList().forEach { owner ->
                val arena = arenas[owner] ?: return@forEach
                arena.level.players().toList().forEach { player ->
                    evict(player)
                    player.sendSystemMessage(Lang.error("dragon.over"))
                }
                if (arena.level.players().isEmpty()) deleteArena(owner, arena)
            }
        }
        pendingEggs.entries.removeIf { (uuid, stack) ->
            val player = server.playerList.getPlayer(uuid) ?: return@removeIf false
            if (ArenaLevels.owner(player.level().dimension()) != null) return@removeIf false
            if (!player.inventory.add(stack)) player.drop(stack, false, Prediction.SERVER_ONLY)
            true
        }
        if (server.tickCount % 1200 != 0) return
        val expiry = System.currentTimeMillis() - DragonFightConfig.settings().arenaTtlMillis
        arenas.values.filter { it.createdAt < expiry && it.level.players().isEmpty() }
            .forEach { pendingDeletion += it.owner }
    }

    fun clear() {
        arenas.clear()
        pendingConfirm.clear()
        pendingDeletion.clear()
        gatewayMessages.clear()
        pendingEggs.clear()
    }

    private fun respawn(player: ServerPlayer) {
        player.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING)?.let(player::teleport)
    }

    private fun evict(player: ServerPlayer) = respawn(player)

    private fun deleteArena(owner: UUID, arena: Arena) {
        ArenaLevels.delete(server, arena.level)
        arenas.remove(owner)
        pendingDeletion.remove(owner)
        state.removeArena(owner)
    }

    private fun takeDragonEgg(level: ServerLevel, player: ServerPlayer) {
        val fight = level.dragonFight ?: return
        val origin = (fight as EnderDragonFightAccessor).`mctraveler$exitPortalLocation`()
            ?: level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, EnderDragonFight.getPodiumLocation(BlockPos.ZERO)).below()
        for (x in origin.x - 2..origin.x + 2) {
            for (z in origin.z - 2..origin.z + 2) {
                for (y in origin.y..origin.y + 12) {
                    val pos = BlockPos(x, y, z)
                    if (!level.getBlockState(pos).`is`(Blocks.DRAGON_EGG)) continue
                    level.removeBlock(pos, false)
                    val egg = ItemStack(Items.DRAGON_EGG)
                    if (!player.inventory.add(egg)) pendingEggs[player.uuid] = egg
                    return
                }
            }
        }
    }

    private fun entityType(path: String): EntityType<*> =
        BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace(path))
}
