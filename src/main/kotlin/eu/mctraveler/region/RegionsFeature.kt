package eu.mctraveler.region

import eu.mctraveler.MCTraveler
import eu.mctraveler.text.Paint
import java.util.UUID
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level

/**
 * Wiring for the Region service: brings the service up with the server
 * (regions live in `regions.json` in the run directory, the Portal's path),
 * registers the `/region` + `/rg` commands, and starts the current-region
 * tracking ([RegionTracker]) and protection ([RegionProtection]) that hang
 * off it.
 */
object RegionsFeature {

    /** The live Region service; null until the first server starts. */
    var service: RegionService? = null
        private set

    /** The guards [regionAt] folds over the service's answer (see [addLookupGuard]). */
    private val lookupGuards = mutableListOf<(String, Int, Int, Int, Region?) -> Region?>()

    fun requireService(): RegionService =
        checkNotNull(service) { "the Region service is not started" }

    /**
     * Staff with admin mode on: an operator (vanilla `ops.json`, managed by `/op` and
     * `/deop`) or a Moderator who has run `/admin`. Off, they are ordinary players,
     * so every admin power in the mod — regions, vanish, chat, the store — follows
     * the switch. For the powers only operators have, see
     * [eu.mctraveler.admin.StaffAccess.isFullAdmin].
     */
    fun isAdmin(player: ServerPlayer): Boolean =
        eu.mctraveler.admin.StaffAccess.isActive(player)

    /**
     * Whether [player] may manage [region] (rename, extend, flags, ...): a resident, or an admin.
     * An `ADMIN` region has no residents as far as this goes, so only an admin may.
     */
    fun canManage(player: ServerPlayer, region: Region): Boolean =
        isAdmin(player) || (RegionFlags.ADMIN_REGION !in region.flags && region.isResident(player.uuid))

    /**
     * The refusal every admin-only command gives a player who is not one, or
     * null to let them through — the in-body gate the house rule asks for, so
     * a malformed invocation still gets its USAGE first. One copy, because the
     * refusal is a player-facing string and two of them would drift.
     */
    fun adminGate(player: ServerPlayer): Component? =
        if (isAdmin(player)) null
        else Paint.error("You must be an admin to use this command")

    /** [adminGate] for the powers moderators do not get: an operator with admin mode on. */
    fun fullAdminGate(player: ServerPlayer): Component? =
        if (eu.mctraveler.admin.StaffAccess.isFullAdmin(player)) null
        else Paint.error("You must be an admin to use this command")

    /**
     * The username behind a member uuid — the online player's, else the name
     * cache's (deviation 10: a real cache, so member lists are complete), else
     * vanilla's own `usercache.json`-backed name/id resolver, which covers
     * every player who has ever joined this server rather than only those the
     * mod's own cache happened to be tracking since it started up. Null only
     * when the name is genuinely unknown anywhere, in which case that member
     * is invisible to `/rg locate`, `/rg remove` and the sidebar, exactly as
     * in the Portal.
     */
    fun usernameFor(server: MinecraftServer, uuid: UUID): String? =
        server.playerList.getPlayer(uuid)?.gameProfile?.name
            ?: MCTraveler.persistence?.names?.usernameFor(uuid)
            ?: server.services().nameToIdCache().get(uuid).map { it.name() }.orElse(null)

    /**
     * Resolves a present player first, then a player recorded by [NameCache],
     * then vanilla's own name/id resolver — the same fallback order as
     * [usernameFor], so `/rg add` can find a player who has quit the server
     * (and so left the mod's own name cache never having seen them) as long as
     * they have ever joined it at all.
     *
     * This permits region membership changes for known offline players without
     * treating an arbitrary, never-seen username as an identity.
     */
    fun uuidForUsername(server: MinecraftServer, username: String): UUID? =
        server.playerList.getPlayerByName(username)?.uuid
            ?: MCTraveler.persistence?.names?.uuidFor(username)
            ?: server.services().nameToIdCache().get(username).map { it.id() }.orElse(null)

    /**
     * The deepest region covering [pos] in [level], or null — the block-shaped
     * lookup protection is decided by ([RegionTracker.regionOf] is the
     * player-shaped one).
     */
    fun regionAt(level: Level, pos: BlockPos): Region? =
        regionAt(RegionWorlds.legacyName(level.dimension()), pos.x, pos.y, pos.z)

    /**
     * [regionAt] for a player: where regions overlap, the part they share belongs to the
     * region they may change, so someone who belongs to one of them is not turned away from
     * the shared blocks. Everything outside the overlap is still only its own region's.
     */
    fun regionAt(level: Level, pos: BlockPos, player: net.minecraft.server.level.ServerPlayer): Region? =
        regionAt(RegionWorlds.legacyName(level.dimension()), pos.x, pos.y, pos.z, player)

    fun regionAt(world: String, x: Int, y: Int, z: Int, player: net.minecraft.server.level.ServerPlayer): Region? {
        val all = service?.regionsAt(world, x, y, z).orEmpty()
        var found = if (all.size > 1) {
            all.firstOrNull { RegionProtection.canModifyRegion(player, it) } ?: all.first()
        } else {
            all.firstOrNull()
        }
        for (guard in lookupGuards) found = guard(world, x, y, z, found)
        return found
    }

    /**
     * The one region lookup, in the Portal's legacy world strings: the live
     * tree's answer, then each guard's chance to change it.
     *
     * A guard is how a dimension can own ground the tree knows nothing about —
     * the embassies void answers with its synthetic world region (ADR 0003),
     * mirroring Nucleus's `getRegionAtGuards`. Guards are registered once at
     * mod init and outlive the service, so a restart cannot lose them.
     */
    fun regionAt(world: String, x: Int, y: Int, z: Int): Region? {
        var found = service?.regionAt(world, x, y, z)
        for (guard in lookupGuards) found = guard(world, x, y, z, found)
        return found
    }

    /**
     * Whether any region — the live tree's or a guard's synthetic one —
     * intersects the x/z column range in [level]. Callers about to scan many
     * block positions (an explosion's block list, a piston's push) use this as
     * a one-probe early-out: false means [regionAt] would have answered null
     * for every block in the range.
     *
     * The embassies guard never yields null in its world — every position
     * there reports the whole-world region — so the probe answers true for the
     * whole dimension without asking the index.
     */
    fun anyRegionIntersecting(level: Level, minX: Int, maxX: Int, minZ: Int, maxZ: Int): Boolean {
        val service = service ?: return false
        val world = RegionWorlds.legacyName(level.dimension())
        return world == RegionWorlds.EMBASSIES ||
            service.anyRegionIntersecting(world, minX, maxX, minZ, maxZ)
    }

    /** Adds a guard to every [regionAt] from now on. */
    fun addLookupGuard(guard: (world: String, x: Int, y: Int, z: Int, found: Region?) -> Region?) {
        lookupGuards.add(guard)
    }

    fun register() {
        ServerLifecycleEvents.SERVER_STARTING.register { server ->
            service = RegionService(server.serverDirectory.resolve("regions.json"))
        }
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            RegionCommands.register(dispatcher)
        }
        RegionTracker.register()
        RegionBorders.register()
        RegionProtection.register()
        // The region-flags GUI is the mod's own menu (deviation 16, same as
        // the Teleportation Crystal's).
        RegionProtection.exemptMenu { it is RegionFlagsMenu.RegionFlagsChestMenu }
        RegionProtection.exemptMenu { it is eu.mctraveler.passport.PassportMenu.PassportChestMenu }
        RegionProtection.exemptMenu { it is eu.mctraveler.moderation.InvseeMenu.InvseeChestMenu }
        // The Portal kept start markers per connection; dropping them on
        // disconnect preserves that lifetime.
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
            RegionCommands.clearStartMarker(handler.player.uuid)
        }
    }
}
