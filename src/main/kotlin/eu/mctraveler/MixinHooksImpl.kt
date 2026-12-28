package eu.mctraveler

import com.mojang.authlib.GameProfile
import eu.mctraveler.away.AwayFeature
import eu.mctraveler.hooks.MixinHooks
import eu.mctraveler.crystal.CrystalCrafting
import eu.mctraveler.crystal.CrystalDamageDisplay
import eu.mctraveler.crystal.CrystalRequests
import eu.mctraveler.embassy.EmbassyAnchors
import eu.mctraveler.embassy.EmbassyOrigins
import eu.mctraveler.identity.IdentityRemaps
import eu.mctraveler.importer.OrphanedSaveClaimFeature
import eu.mctraveler.motd.Motd
import eu.mctraveler.notepad.NotepadFeature
import eu.mctraveler.region.RegionEnvironment
import eu.mctraveler.region.RegionInteractables
import eu.mctraveler.region.RegionProtection
import eu.mctraveler.tablist.SpectatorVisibility
import eu.mctraveler.tablist.TabListFeature
import eu.mctraveler.weather.NoRain
import java.util.UUID
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket
import net.minecraft.network.protocol.game.ClientboundGameEventPacket
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket
import net.minecraft.network.protocol.game.ClientboundSetScorePacket
import net.minecraft.network.protocol.status.ServerStatus
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.NameAndId
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.CraftingContainer
import net.minecraft.world.inventory.ResultContainer
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelReader
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.portal.TeleportTransition

/** The pure delegation table from mixins into the features. */
object MixinHooksImpl : MixinHooks {
    override fun isAliased(uuid: UUID): Boolean = IdentityRemaps.isAliased(uuid)

    override fun remapProfile(profile: GameProfile): GameProfile = IdentityRemaps.remap(profile)

    override fun onPlayerCommand(player: ServerPlayer) = AwayFeature.onPlayerCommand(player)

    override fun isAway(player: ServerPlayer): Boolean = AwayFeature.isAway(player)

    override fun profilePermissions(
        server: MinecraftServer,
        id: NameAndId,
        vanilla: net.minecraft.server.permissions.LevelBasedPermissionSet,
    ) = eu.mctraveler.admin.StaffAccess.profilePermissions(server, id, vanilla)

    override fun hidesCommand(node: com.mojang.brigadier.tree.CommandNode<*>, source: Any): Boolean =
        source is net.minecraft.server.permissions.PermissionSetSupplier &&
            eu.mctraveler.admin.StaffAccess.hidesCommand(node, source)

    override fun beforeCommand(player: ServerPlayer, command: String) =
        eu.mctraveler.admin.AdminFeature.beforeCommand(player, command)

    override fun afterCommand(player: ServerPlayer) = eu.mctraveler.admin.AdminFeature.afterCommand(player)

    override fun decorateStatus(status: ServerStatus, server: MinecraftServer): ServerStatus =
        Motd.decorate(status, server)

    override fun claimSaveBefore(nameAndId: NameAndId) = OrphanedSaveClaimFeature.claimBefore(nameAndId)

    override fun loginDenial(nameAndId: NameAndId): Component? =
        eu.mctraveler.moderation.ModerationFeature.loginDenial(nameAndId)

    override fun notepadHasSession(player: ServerPlayer): Boolean = NotepadFeature.hasSession(player)

    override fun notepadCompleteSession(player: ServerPlayer, pages: List<String>) =
        NotepadFeature.completeSession(player, pages)

    override fun notepadCancelSession(player: ServerPlayer) = NotepadFeature.cancelSession(player)

    override fun tabDisplayName(player: ServerPlayer): Component = TabListFeature.tabDisplayName(player)

    override fun packetForViewer(viewer: ServerPlayer, packet: Packet<*>): Packet<*> = when (packet) {
        is ClientboundPlayerInfoUpdatePacket -> SpectatorVisibility.maskFor(viewer, packet) ?: packet
        is ClientboundSetScorePacket -> SpectatorVisibility.maskScore(viewer, packet) ?: packet
        is ClientboundContainerSetSlotPacket, is ClientboundContainerSetContentPacket,
        is ClientboundSetCursorItemPacket, is ClientboundSetPlayerInventoryPacket,
        -> CrystalDamageDisplay.forViewer(viewer, packet)
        is ClientboundGameEventPacket -> NoRain.forViewer(viewer, packet)
        is net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket -> {
            // The editor opens on a sign that shows the colour codes the player typed.
            eu.mctraveler.text.SignEditCodes.beforeEditorOpens(viewer, packet, markdownLineFor(viewer, "") != null)
            packet
        }
        is ClientboundBlockEntityDataPacket, is ClientboundLevelChunkWithLightPacket ->
            eu.mctraveler.text.SignNames.personalizeSignsForViewer(viewer, packet)
        else -> packet
    }

    override fun isVanishedFromViewer(target: ServerPlayer, viewer: ServerPlayer): Boolean =
        eu.mctraveler.vanish.VanishFeature.isHiddenFrom(target, viewer)

    override fun markdownLineFor(editor: ServerPlayer, raw: String): Component? =
        if (eu.mctraveler.rank.RankFeature.hasDonatorPerks(editor) ||
            eu.mctraveler.region.RegionsFeature.isAdmin(editor)
        ) {
            eu.mctraveler.text.Markdown.parse(raw)
        } else {
            null
        }

    override fun onSignLoadedOrChanged(
        level: Level,
        pos: BlockPos,
        sign: net.minecraft.world.level.block.entity.SignBlockEntity,
    ) = eu.mctraveler.text.SignNames.onSignLoadedOrChanged(level, pos, sign)

    override fun onSignEdited(editor: ServerPlayer, sign: net.minecraft.world.level.block.entity.SignBlockEntity) {
        // A "<wilderness>" sign becomes a wilderness sign when staff in admin mode write it.
        val level = sign.level ?: return
        if (!eu.mctraveler.region.RegionsFeature.isAdmin(editor)) return
        try {
            if (eu.mctraveler.rtp.RtpSigns.convertToken(level, sign)) {
                eu.mctraveler.text.SignNames.onSignLoadedOrChanged(level, sign.blockPos, sign)
            }
        } catch (failure: Exception) {
            MCTraveler.LOGGER.warn("Could not turn the sign at {} into a wilderness sign", sign.blockPos, failure)
        }
    }

    override fun onSignRemoved(level: Level, pos: BlockPos) =
        eu.mctraveler.text.SignNames.onSignRemoved(level, pos)

    override fun beforeTeleport(player: ServerPlayer, destination: ResourceKey<Level>) =
        EmbassyOrigins.beforeTeleport(player, destination)

    override fun isArena(level: ServerLevel): Boolean =
        eu.mctraveler.dragonfight.DragonFightFeature.isArena(level)

    override fun arenaExitPortal(level: ServerLevel, entity: Entity): TeleportTransition? =
        eu.mctraveler.dragonfight.DragonFightFeature.arenaExitPortal(level, entity)

    override fun arenaGatewayBlocked(level: ServerLevel, entity: Entity) =
        eu.mctraveler.dragonfight.DragonFightFeature.arenaGatewayBlocked(level, entity)

    override fun isCrystalAcceptCommand(command: String): Boolean = CrystalRequests.isAcceptCommand(command)

    override fun crystalAccept(acceptor: ServerPlayer, command: String) = CrystalRequests.accept(acceptor, command)

    override fun crystalCraftingGuard(
        menu: AbstractContainerMenu,
        player: Player,
        craftSlots: CraftingContainer,
        resultSlots: ResultContainer,
    ) = CrystalCrafting.guard(menu, player, craftSlots, resultSlots)

    override fun isModOwnedMenu(menu: AbstractContainerMenu): Boolean =
        RegionProtection.isModOwnedMenu(menu)
    override fun isPersonalEnderChestMenu(menu: AbstractContainerMenu): Boolean =
        RegionProtection.isPersonalEnderChestMenu(menu)
    override fun isWorkstationMenu(menu: AbstractContainerMenu): Boolean =
        RegionInteractables.isWorkstationMenu(menu)

    override fun allowsContainerUse(player: ServerPlayer): Boolean = RegionProtection.allowsContainerUse(player)

    override fun allowsVillagerTrade(player: ServerPlayer): Boolean = RegionProtection.allowsVillagerTrade(player)

    override fun containerOpened(player: ServerPlayer) = RegionProtection.containerOpened(player)

    override fun containerClosed(player: ServerPlayer) = RegionProtection.containerClosed(player)

    override fun containerTitleFor(
        player: ServerPlayer,
        menu: AbstractContainerMenu,
        default: Component,
    ): Component = RegionProtection.containerTitleFor(player, menu, default)

    override fun allowsPressurePlate(state: BlockState, level: Level, pos: BlockPos, entity: Entity): Boolean =
        RegionProtection.allowsPressurePlate(state, level, pos, entity)

    override fun allowsEntityDamage(entity: Entity, source: DamageSource): Boolean =
        RegionProtection.allowsEntityDamage(entity, source)

    override fun allowsBlockChange(player: ServerPlayer, level: Level, pos: BlockPos): Boolean =
        RegionProtection.allowsBlockChange(player, level, pos)

    override fun allowsProjectileBlockChange(projectile: Projectile, level: Level, pos: BlockPos): Boolean =
        RegionProtection.allowsProjectileBlockChange(projectile, level, pos)

    override fun allowsExplosionEntityEffect(level: Level, source: Entity?, target: Entity): Boolean =
        RegionEnvironment.allowsExplosionEntityEffect(level, source, target)

    override fun allowsPotionEffect(level: Level, thrower: Entity?, target: LivingEntity): Boolean =
        RegionEnvironment.allowsPotionEffect(level, thrower, target)

    override fun allowsCreatureBlockChange(level: Level, pos: BlockPos, creature: Entity?): Boolean =
        RegionEnvironment.allowsCreatureBlockChange(level, pos, creature)

    override fun trapdoorKeepsSupporting(level: LevelReader, pos: BlockPos): Boolean =
        RegionEnvironment.trapdoorKeepsSupporting(level, pos)

    override fun allowsBoatPush(boat: net.minecraft.world.entity.vehicle.boat.AbstractBoat, pusher: Entity): Boolean =
        RegionProtection.allowsBoatPush(boat, pusher)

    override fun allowsExplosionDamage(level: Level, pos: BlockPos): Boolean =
        RegionEnvironment.allowsExplosionDamage(level, pos)

    override fun removeExplosionBlockedBlocks(level: Level, exploded: MutableList<BlockPos>, source: Entity?) =
        RegionEnvironment.removeExplosionBlockedBlocks(level, exploded, source)

    override fun allowsMobSpawn(level: net.minecraft.world.level.LevelReader, pos: BlockPos, reason: net.minecraft.world.entity.EntitySpawnReason): Boolean =
        RegionEnvironment.allowsMobSpawn(level, pos, reason)

    override fun allowsFireDamage(level: Level, pos: BlockPos): Boolean =
        RegionEnvironment.allowsFireDamage(level, pos)

    override fun allowsFluidSpread(level: Level, from: BlockPos, to: BlockPos): Boolean =
        RegionEnvironment.allowsFluidSpread(level, from, to)

    override fun allowsDecorationMove(level: Level, pos: BlockPos): Boolean =
        RegionEnvironment.allowsDecorationMove(level, pos)

    override fun respawnAnchorPlaced(level: Level, pos: BlockPos, state: BlockState) {
        EmbassyAnchors.onAnchorPlaced(level, pos, state)
    }

    override fun allowsPistonMove(
        level: Level,
        pistonPos: BlockPos,
        headPos: BlockPos?,
        toPush: List<BlockPos>,
        toDestroy: List<BlockPos>,
        pushDirection: Direction,
    ): Boolean = RegionEnvironment.allowsPistonMove(level, pistonPos, headPos, toPush, toDestroy, pushDirection)
}
