package eu.mctraveler.region

import com.mojang.brigadier.Command
import eu.mctraveler.command.suggestsOnServer
import net.minecraft.commands.arguments.StringArgument
import net.minecraft.commands.arguments.IntegerArgument
import eu.mctraveler.command.onlinePlayerNames
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import eu.mctraveler.rank.RankFeature
import eu.mctraveler.text.Paint
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.core.Direction
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.server.level.ServerPlayer

/**
 * The `/region` + `/rg` command family — the Portal's region lifecycle,
 * membership and admin commands, message-for-message (RegionFeature.ts; §2.8
 * of the feature inventory).
 *
 * Where the Portal read a region or position it had tracked from move packets,
 * these handlers read the player's live server-side state — same meaning,
 * never stale. Commands that change what a region's sidebar says tell
 * [RegionTracker] to redraw it for everyone standing inside. Malformed
 * invocations get USAGE messages (deviation 5).
 */
object RegionCommands {

    /** `/rg start` capture: position + the World it was taken in, per player. */
    private data class StartMarker(val x: Double, val y: Double, val z: Double, val world: String)

    private val startMarkers = HashMap<UUID, StartMarker>()

    private val NAME_REGEX = Regex("^[a-zA-Z0-9!_'?()#:,.+&@*\\- ]{3,30}$")

    /** Shown when hovering a region in a `/rg locate` result. */
    const val LOCATE_HINT = "Click to put the teleport command in your chat bar"

    private const val MAX_MEMBERS = 99

    /** The admin-only argument that lets `/rg end` and `/rg extend` overlap other regions. */
    private const val FORCE = "-force"
    private const val MIN_Y = -64
    private const val MAX_Y = 320
    private const val MIN_Y_SPAN = 16

    // The Portal's help panel (help always says /rg, whichever alias ran).
    private val HELP: Component = Paint(
        Paint.darkGray("--["), " ", Paint.green.bold("Region Commands"), " ", Paint.darkGray("]--"), "\n",
        Paint.gray(" - "), Paint.white("/rg rename <name>"), "\n",
        Paint.gray(" - "), Paint.white("/rg add <player>"), "\n",
        Paint.gray(" - "), Paint.white("/rg remove <player>"), "\n",
        Paint.gray(" - "), Paint.white("/rg delete"), "\n",
        Paint.gray(" - "), Paint.white("/rg start"), " ", Paint.gray("+ "), Paint.white("/rg end"), "\n",
        Paint.gray(" - "), Paint.white("/rg size"), "\n",
        Paint.gray(" - "), Paint.white("/rg extend <distance>"), "\n",
        Paint.gray(" - "), Paint.white("/rg shrink <distance>"), "\n",
        Paint.gray(" - "), Paint.white("/rg flags"), "\n",
        Paint.gray(" - "), Paint.white("/rg locate <name>"),
    )

    /** Tab-completes online player names, like the Portal's onlinePlayer parser. */
    private val onlinePlayerNames = SuggestionProvider<CommandSourceStack> { context, builder ->
        SuggestionContext.suggest(context.source.onlinePlayerNames, builder)
    }

    /**
     * Tab-completes the members of the region the sender is standing in, by
     * the prefix they have typed — `/rg remove`'s helper for names that are
     * often not online (and so never in the vanilla player suggestions).
     */
    private val regionMemberNames = SuggestionProvider<CommandSourceStack> { context, builder ->
        val typed = builder.remaining.lowercase()
        val player = context.source.player
        val region = player?.let(RegionTracker::regionOf)
        region?.members
            ?.mapNotNull { RegionsFeature.usernameFor(context.source.server, it) }
            ?.filter { it.lowercase().startsWith(typed) }
            ?.forEach(builder::suggest)
        builder.buildFuture()
    }

    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(tree("region"))
        dispatcher.register(tree("rg"))
    }

    /** Drops a player's `/rg start` marker (called when they disconnect). */
    fun clearStartMarker(uuid: UUID) {
        startMarkers.remove(uuid)
    }

    private fun tree(alias: String): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(alias)
            .executes { ctx -> reply(ctx) { HELP } }
            .then(
                Commands.literal("rename")
                    .executes { ctx -> reply(ctx) { Paint.usage("/$alias rename <name>") } }
                    .then(
                        Commands.argument("name", StringArgument.greedyString())
                            .executes { ctx -> reply(ctx) { rename(it, StringArgumentType.getString(ctx, "name")) } },
                    ),
            )
            .then(
                Commands.literal("add")
                    .executes { ctx -> reply(ctx) { Paint.usage("/$alias add <player>") } }
                    .then(
                        Commands.argument("player", StringArgument.word())
                            .suggestsOnServer(onlinePlayerNames)
                            .executes { ctx -> reply(ctx) { addMember(it, StringArgumentType.getString(ctx, "player")) } },
                    ),
            )
            .then(
                Commands.literal("remove")
                    .executes { ctx -> reply(ctx) { Paint.usage("/$alias remove <player>") } }
                    .then(
                        Commands.argument("player", StringArgument.word())
                            .suggestsOnServer(regionMemberNames)
                            .executes { ctx -> reply(ctx) { removeMember(it, StringArgumentType.getString(ctx, "player")) } },
                    ),
            )
            .then(Commands.literal("delete").executes { ctx -> reply(ctx) { delete(it) } })
            .then(Commands.literal("start").executes { ctx -> reply(ctx) { start(it) } })
            .then(
                Commands.literal("end")
                    .executes { ctx -> reply(ctx) { end(it, force = false) } }
                    // Admins only: anyone else gets the ordinary overlap refusal.
                    .then(Commands.literal(FORCE).executes { ctx -> reply(ctx) { end(it, force = true) } }),
            )
            .then(
                Commands.literal("extend")
                    .executes { ctx -> reply(ctx) { size(it) } }
                    .then(
                        Commands.argument("distance", IntegerArgument.integer())
                            .executes { ctx ->
                                reply(ctx) { extend(it, IntegerArgumentType.getInteger(ctx, "distance"), force = false) }
                            }
                            .then(
                                Commands.literal(FORCE).executes { ctx ->
                                    reply(ctx) { extend(it, IntegerArgumentType.getInteger(ctx, "distance"), force = true) }
                                },
                            ),
                    ),
            )
            .then(Commands.literal("size").executes { ctx -> reply(ctx) { size(it) } })
            .then(
                Commands.literal("shrink")
                    .executes { ctx -> reply(ctx) { Paint.usage("/$alias shrink <distance>") } }
                    .then(
                        Commands.argument("distance", IntegerArgument.integer())
                            .executes { ctx ->
                                reply(ctx) { shrink(it, IntegerArgumentType.getInteger(ctx, "distance"), force = false) }
                            }
                            .then(
                                Commands.literal(FORCE).executes { ctx ->
                                    reply(ctx) { shrink(it, IntegerArgumentType.getInteger(ctx, "distance"), force = true) }
                                },
                            ),
                    ),
            )
            .then(Commands.literal("flags").executes { ctx -> reply(ctx) { openFlagsGui(it) } })
            .then(Commands.literal("borders").executes { ctx -> reply(ctx) { RegionBorders.toggle(it) } })
            .then(
                Commands.literal("bounds")
                    .executes { ctx -> reply(ctx) { showBounds(it) } }
                    .then(
                        Commands.argument("min-y", IntegerArgument.integer())
                            .executes { ctx -> reply(ctx) { Paint.usage("/$alias bounds <min-y> <max-y>") } }
                            .then(
                                Commands.argument("max-y", IntegerArgument.integer())
                                    .executes { ctx ->
                                        reply(ctx) {
                                            setBounds(
                                                it,
                                                IntegerArgumentType.getInteger(ctx, "min-y"),
                                                IntegerArgumentType.getInteger(ctx, "max-y"),
                                                force = false,
                                            )
                                        }
                                    }
                                    .then(
                                        Commands.literal(FORCE).executes { ctx ->
                                            reply(ctx) {
                                                setBounds(
                                                    it,
                                                    IntegerArgumentType.getInteger(ctx, "min-y"),
                                                    IntegerArgumentType.getInteger(ctx, "max-y"),
                                                    force = true,
                                                )
                                            }
                                        },
                                    ),
                            ),
                    ),
            )
            .then(
                Commands.literal("locate")
                    .executes { ctx -> reply(ctx) { Paint.usage("/$alias locate <name>") } }
                    .then(
                        Commands.argument("name", StringArgument.greedyString())
                            .executes { ctx -> reply(ctx) { locate(it, StringArgumentType.getString(ctx, "name")) } },
                    ),
            )

    /**
     * Runs a handler for the sending player and sends them its reply, if any —
     * every Portal region command answered the sender with one message
     * (handlers that send more, like `/rg locate`'s list, reply null).
     */
    private inline fun reply(
        ctx: CommandContext<CommandSourceStack>,
        handler: (ServerPlayer) -> Component?,
    ): Int {
        val player = ctx.source.playerOrException
        handler(player)?.let(player::sendSystemMessage)
        return Command.SINGLE_SUCCESS
    }

    // ---- lifecycle commands ----

    private fun start(player: ServerPlayer): Component {
        val rank = eu.mctraveler.rank.RankFeature.rankOf(player)
        if (rank == eu.mctraveler.rank.Rank.NEWBIE && !RegionsFeature.isAdmin(player)) {
            return Paint.error("Newbies cannot create regions yet. Keep playing to become a Traveler!")
        }
        // The Portal captured the last move-packet position and errored with
        // "Position not available yet, please move first" before the first
        // packet; the server-side position always exists, so that error is
        // gone (see the ticket's deviation notes).
        val pos = player.position()
        startMarkers[player.uuid] = StartMarker(pos.x, pos.y, pos.z, legacyWorldOf(player))
        return Paint.success(
            "First point set!\n\nNow move over to the next point and do:\n",
            Paint.green("/rg end"),
        )
    }

    /**
     * [force] is `-force`: an admin may create a region that overlaps others, or one smaller
     * than the minimum (down to a single block). For anyone else it is ignored.
     */
    private fun end(player: ServerPlayer, force: Boolean): Component {
        val forced = force && RegionsFeature.isAdmin(player)
        val service = RegionsFeature.requireService()
        val start = startMarkers[player.uuid]
            ?: return Paint.error("You must start first. Use /rg start")

        val world = legacyWorldOf(player)
        if (start.world != world) {
            return Paint.error("Regions may only be created in the same world.")
        }
        // The Portal's second check here was its same-backend-server one, which
        // refused a Region spanning two Worlds. It went with the Worlds: a
        // validation step that can no longer fire says nothing about what the
        // command accepts, and one left standing reads as a rule (merge spec,
        // User Story 26).

        // Area on the raw positions, +1 per axis for inclusive block spans —
        // exactly the Portal's arithmetic.
        val end = player.position()
        val area = (abs(start.x - end.x) + 1) * (abs(start.z - end.z) + 1)
        // The Portal's exact comparison (`area <= 9` on the raw double), not a
        // rounded-up minimum: a fractional area like 9.5 is not "too small".
        if (area <= 9 && !forced) {
            return Paint.error("Region too small")
        }
        val areaCap = eu.mctraveler.rank.RankFeature.regionCap(player)
        if (area > areaCap && !RegionsFeature.isAdmin(player)) {
            return Paint.error(
                "Region too large (${floor(area).toInt()} blocks). " +
                    "Limit is $areaCap blocks. Ask an admin to create it.",
            )
        }

        // Through the guarded lookup: the embassies void is a region a player
        // is not a member of, so the parent checks below turn them away there
        // exactly as Nucleus did.
        val startRegion = RegionsFeature.regionAt(world, floorInt(start.x), floorInt(start.y), floorInt(start.z))
        val endRegion = RegionsFeature.regionAt(world, floorInt(end.x), floorInt(end.y), floorInt(end.z))
        // Both corners inside the same existing region ⇒ creating a sub-region
        // of it; that region and its ancestors are containers, not overlaps.
        val parent = startRegion?.takeIf { it === endRegion }

        val minX = minOf(floorInt(start.x), floorInt(end.x))
        val maxX = maxOf(floorInt(start.x), floorInt(end.x))
        val minZ = minOf(floorInt(start.z), floorInt(end.z))
        val maxZ = maxOf(floorInt(start.z), floorInt(end.z))
        val overlapped = service.allIntersecting(world, minX, maxX, minZ, maxZ, excluding = parent)
        if (overlapped.isNotEmpty() && !forced) {
            return Paint.error("Overlapping region ", Paint.red(overlapped.first().title), "!")
        }

        if (parent != null) {
            if (Region.EMBASSY_FLAG in parent.flags) {
                return Paint.error("You cannot create a region inside an embassy")
            }
            // Admin and public regions are not for claiming inside; only admins may.
            if (RegionFlags.PUBLIC in parent.flags && !RegionsFeature.isAdmin(player)) {
                return Paint.error("You cannot create a region inside a public region")
            }
            if (RegionFlags.ADMIN_REGION in parent.flags && !RegionsFeature.isAdmin(player)) {
                return Paint.error("You cannot create a region inside an admin region")
            }
            if (RegionFlags.ADMIN_REGION !in parent.flags && RegionFlags.PUBLIC !in parent.flags && !parent.isResident(player.uuid)) {
                return Paint.error("You are not a member of the parent region")
            }
        } else if ((startRegion != null || endRegion != null) && !forced) {
            // One corner inside an existing region (or the corners in two
            // different ones): unreachable now that the full-intersection scan
            // above catches every crossing, but kept as the Portal's fallback.
            return Paint.error("Overlapping region ", Paint.red((startRegion ?: endRegion)!!.title), "!")
        }

        val title = "${player.gameProfile.name}'s Place"
        val region = Region(
            title = title,
            world = world,
            startX = floorInt(start.x),
            startZ = floorInt(start.z),
            endX = floorInt(end.x),
            endZ = floorInt(end.z),
            // Full build height (deviation 2; the Portal wrote 255/15 here).
        )
        region.members.add(player.uuid)
        RegionFlags.seedDefaults(region)
        service.add(region, parent)
        startMarkers.remove(player.uuid)
        // The creator is standing in it: their sidebar comes up at once, rather
        // than on the next tick's sweep.
        RegionTracker.refresh(player)

        if (overlapped.isNotEmpty()) {
            return Paint.success(
                "Region ", Paint.green(title),
                " created!", overlapNote(overlapped), "\n\nYou can now rename the region:\n", Paint.green("/rg rename <name>"),
            )
        }
        return Paint.success(
            "Region ", Paint.green(title),
            " created!\n\nYou can now rename the region:\n", Paint.green("/rg rename <name>"),
        )
    }

    /**
     * Grows the region the player stands in outward by [distance] blocks along
     * the edge they are facing (their cardinal facing — N/S/E/W). Residents and
     * admins may; the new footprint must stay within the player's rank's area
     * cap ([eu.mctraveler.rank.RankFeature.regionCap], admins excepted), inside
     * the parent region if this is a sub-region, and clear of every other
     * region.
     */
    /** What an admin's `-force` tells them it overlaps, or nothing if it overlaps nothing. */
    private fun overlapNote(overlapped: List<Region>): Component {
        val names = overlapped.map { it.title }.distinct()
        return Paint.gray(" It now overlaps: ", Paint.red(names.joinToString(", ")), ".")
    }

    private fun extend(player: ServerPlayer, distance: Int, force: Boolean = false): Component {
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to extend")
        if (!RegionsFeature.canManage(player, region)) {
            return Paint.error("You are not a member of this region")
        }
        if (distance < 1) {
            return Paint.usage("/rg extend <distance>")
        }
        if (Region.EMBASSY_FLAG in region.flags) {
            return Paint.error("You cannot extend an embassy")
        }

        val facing = player.direction
        var minX = region.minX
        var maxX = region.maxX
        var minZ = region.minZ
        var maxZ = region.maxZ
        when (facing) {
            Direction.NORTH -> minZ -= distance
            Direction.SOUTH -> maxZ += distance
            Direction.WEST -> minX -= distance
            Direction.EAST -> maxX += distance
            else -> return Paint.usage("/rg extend <distance>")
        }

        val area = (maxX - minX + 1).toLong() * (maxZ - minZ + 1).toLong()
        val areaCap = eu.mctraveler.rank.RankFeature.regionCap(player)
        if (area > areaCap && !RegionsFeature.isAdmin(player)) {
            return Paint.error(
                "Region too large ($area blocks). Limit is $areaCap blocks. Ask an admin to extend it further.",
            )
        }

        val parent = region.parent
        if (parent != null &&
            (minX < parent.minX || maxX > parent.maxX || minZ < parent.minZ || maxZ > parent.maxZ)
        ) {
            return Paint.error("You cannot extend a region outside ", Paint.red(parent.title))
        }

        val service = RegionsFeature.requireService()
        val overlapped = service.allOverlappingExtension(region, minX, maxX, minZ, maxZ)
        val forced = force && RegionsFeature.isAdmin(player)
        if (overlapped.isNotEmpty() && !forced) {
            return Paint.error("Overlapping region ", Paint.red(overlapped.first().title), "!")
        }

        region.startX = minX
        region.endX = maxX
        region.startZ = minZ
        region.endZ = maxZ
        service.save()
        RegionTracker.afterBoundsChange(player.level().server)

        if (overlapped.isNotEmpty()) {
            return Paint.success(
                "Extended ", Paint.green(region.title),
                " ", Paint.white(distance), " blocks ", Paint.white(facing.getName()),
                overlapNote(overlapped),
            )
        }
        return Paint.success(
            "Extended ", Paint.green(region.title),
            " ", Paint.white(distance), " blocks ", Paint.white(facing.getName()),
        )
    }

    private fun size(player: ServerPlayer): Component {
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to view size for")
        if (!RegionsFeature.canManage(player, region)) {
            return Paint.error("You are not a member of this region")
        }
        val width = region.maxX - region.minX + 1
        val depth = region.maxZ - region.minZ + 1
        val area = width.toLong() * depth.toLong()
        return if (RegionsFeature.isAdmin(player)) {
            Paint("${region.title} is ${width}x${depth} = ${area} blocks (no limit for admins)")
        } else {
            val cap = RankFeature.regionCap(player)
            Paint("${region.title} is ${width}x${depth} = ${area} blocks (limit ${cap} blocks)")
        }
    }

    private fun shrink(player: ServerPlayer, distance: Int, force: Boolean): Component {
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to shrink")
        if (!RegionsFeature.canManage(player, region)) {
            return Paint.error("You are not a member of this region")
        }
        if (distance < 1) return Paint.usage("/rg shrink <distance>")
        if (Region.EMBASSY_FLAG in region.flags) {
            return Paint.error("You cannot shrink an embassy")
        }

        var minX = region.minX
        var maxX = region.maxX
        var minZ = region.minZ
        var maxZ = region.maxZ
        val facing = player.direction
        when (facing) {
            Direction.NORTH -> minZ += distance
            Direction.SOUTH -> maxZ -= distance
            Direction.WEST -> minX += distance
            Direction.EAST -> maxX -= distance
            else -> return Paint.usage("/rg shrink <distance>")
        }
        if (maxX < minX || maxZ < minZ) return Paint.error("Region too small")
        val area = (maxX - minX + 1).toLong() * (maxZ - minZ + 1).toLong()
        // An admin's `-force` goes below the minimum, but never below one block each way (checked above).
        if (area <= 9L && !(force && RegionsFeature.isAdmin(player))) return Paint.error("Region too small")
        region.subRegions.firstOrNull {
            it.minX < minX || it.maxX > maxX || it.minZ < minZ || it.maxZ > maxZ
        }?.let {
            return Paint.error(
                "You cannot shrink ", Paint.red(region.title), " past its sub-region ", Paint.red(it.title),
            )
        }
        region.startX = minX
        region.endX = maxX
        region.startZ = minZ
        region.endZ = maxZ
        RegionsFeature.requireService().save()
        RegionTracker.afterBoundsChange(player.level().server)
        return Paint.success(
            "Shrunk ", Paint.green(region.title), " ", Paint.white(distance),
            " blocks ", Paint.white(facing.getName()),
        )
    }

    private fun rename(player: ServerPlayer, name: String): Component {
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to rename")
        if (!RegionsFeature.canManage(player, region)) {
            return Paint.error("You are not a member of this region")
        }
        if (!name.matches(NAME_REGEX)) {
            return Paint.error("Invalid region name")
        }
        val oldTitle = region.title
        region.title = name
        RegionsFeature.requireService().save()
        RegionTracker.redraw(player.level().server, region)
        return Paint.success("Renamed ", Paint.green(oldTitle), " to ", Paint.green(name))
    }

    private fun delete(player: ServerPlayer): Component {
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to delete")
        if (!RegionsFeature.canManage(player, region)) {
            return Paint.error("You are not a member of this region")
        }
        if (Region.EMBASSY_FLAG in region.flags) {
            // The command it names is real now, so it is also one click away.
            return Paint.error(
                "You must use ",
                Paint.red.runs("/embassy delete")("/embassy delete"),
                " to delete an embassy",
            )
        }
        val title = region.title
        RegionsFeature.requireService().remove(region)
        RegionTracker.afterRemoval(player.level().server)
        return Paint.success("Deleted region ", Paint.green(title))
    }

    // ---- membership commands ----

    private fun addMember(player: ServerPlayer, targetName: String): Component {
        // The Portal resolved the online-player argument before the command
        // body ran, so an unknown target is answered ahead of every guard.
        val server = player.level().server
        val target = RegionsFeature.uuidForUsername(server, targetName)
            ?: return Paint.gray("Player ", Paint.red(targetName), " not found or is offline")
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to add a resident to")
        if (RegionFlags.ADMIN_REGION in region.flags) {
            return Paint.error("An admin region has no residents")
        }
        if (region.members.size >= MAX_MEMBERS) {
            return Paint.error("Regions may only have $MAX_MEMBERS members")
        }
        // Residents and admins may add — and so may a resident of the region
        // one level up, who is landlord to this sub-region.
        if (!region.isResident(player.uuid) &&
            !RegionsFeature.isAdmin(player) &&
            region.parent?.isResident(player.uuid) != true
        ) {
            return Paint.error("You are not a member of this region")
        }
        val name = RegionsFeature.usernameFor(server, target) ?: targetName
        if (region.isResident(target)) {
            return Paint.error(Paint.red(name), " is already a member of ", Paint.red(region.title))
        }
        region.members.add(target)
        RegionsFeature.requireService().save()
        RegionTracker.redraw(server, region)
        return Paint.success(Paint.green(name), " has been added to ", Paint.green(region.title))
    }

    private fun removeMember(player: ServerPlayer, targetName: String): Component {
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to remove a resident from")
        if (!RegionsFeature.canManage(player, region)) {
            return Paint.error("You are not a member of this region")
        }
        if (RegionFlags.ADMIN_REGION in region.flags) {
            return Paint.error("An admin region has no residents")
        }
        // Members are named, not picked from the online players: the target is
        // whichever member's name matches what was typed, in any casing.
        val server = player.level().server
        val target = region.members.firstOrNull {
            RegionsFeature.usernameFor(server, it).equals(targetName, ignoreCase = true)
        } ?: return Paint.error(Paint.red(targetName), " is not a member of ", Paint.red(region.title))
        if (region.members.size == 1) {
            return Paint.error(Paint.red(targetName), " is the only member of ", Paint.red(region.title))
        }
        region.members.remove(target)
        RegionsFeature.requireService().save()
        RegionTracker.redraw(server, region)
        return Paint.success(Paint.green(targetName), " has been removed from ", Paint.green(region.title))
    }

    /**
     * `/rg flags` opens the region-flags GUI ([RegionFlagsMenu]) for the
     * region the player stands in — resident or admin, same shape as
     * `rename`/`extend`; main-page flags are self-service now, unlike the
     * chat-based `/rg flag` this replaces, which was fully admin-gated.
     */
    private fun openFlagsGui(player: ServerPlayer): Component? {
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to view flags for")
        if (!RegionsFeature.canManage(player, region)) {
            return Paint.error("You are not a member of this region")
        }
        RegionFlagsMenu.openMain(player, region)
        return null
    }

    // ---- admin commands (and /rg bounds, which Travelers share) ----

    /**
     * `/rg bounds` is for admins and anyone who is not a Newbie, checked in the body so a
     * malformed line still gets its usage. What a Traveler may point it at is [boundsRefusal].
     */
    private fun boundsGate(player: ServerPlayer): Component? {
        if (RegionsFeature.isAdmin(player)) return null
        val traveler = runCatching { RankFeature.rankOf(player) != eu.mctraveler.rank.Rank.NEWBIE }.getOrDefault(false)
        return if (traveler) null else Paint.error("You must be a Traveler or an admin to use this command")
    }

    /** An admin may read and set any region's Y bounds; anyone else only those of a region they belong to. */
    private fun boundsRefusal(player: ServerPlayer, region: Region): Component? =
        if (RegionsFeature.canManage(player, region)) {
            null
        } else {
            Paint.error("You are not a member of this region")
        }

    private fun setBounds(player: ServerPlayer, rawMinY: Int, rawMaxY: Int, force: Boolean): Component {
        boundsGate(player)?.let { return it }
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in the region you want to set bounds for")
        boundsRefusal(player, region)?.let { return it }
        val minY = minOf(rawMinY, rawMaxY)
        val maxY = maxOf(rawMinY, rawMaxY)
        if (minY < MIN_Y || maxY > MAX_Y) {
            return Paint.error("Y bounds must be between $MIN_Y and $MAX_Y")
        }
        // With an admin's `-force` the two may be the same: a region one block tall.
        if (maxY - minY < MIN_Y_SPAN && !(force && RegionsFeature.isAdmin(player))) {
            return Paint.error("Y bounds must be at least $MIN_Y_SPAN blocks tall")
        }
        region.startY = maxY
        region.endY = minY
        RegionsFeature.requireService().save()
        return Paint.success(
            "Set Y bounds for ", Paint.green(region.title),
            " to ", Paint.white(minY), " - ", Paint.white(maxY),
        )
    }

    private fun showBounds(player: ServerPlayer): Component {
        boundsGate(player)?.let { return it }
        val region = RegionTracker.regionOf(player)
            ?: return Paint.error("You must stand in a region to view bounds")
        boundsRefusal(player, region)?.let { return it }
        return Paint(
            Paint.green(region.title),
            " bounds: Y ", Paint.white(region.minY), " to ", Paint.white(region.maxY),
        )
    }

    private fun locate(player: ServerPlayer, rawQuery: String): Component? {
        RegionsFeature.adminGate(player)?.let { return it }
        val server = player.level().server
        val service = RegionsFeature.requireService()
        val usernameLookup = { uuid: UUID -> RegionsFeature.usernameFor(server, uuid) }

        val (searchQuery, requestedPage) = parseLocateQuery(
            rawQuery,
            hasMatches = { service.search(it, usernameLookup).isNotEmpty() },
            maxPages = { (service.search(it, usernameLookup).size + 9) / 10 },
        )

        val found = service.search(searchQuery, usernameLookup)
        if (found.isEmpty()) {
            return Paint.error("No regions found matching \"$searchQuery\"")
        }
        if (found.size == 1) {
            val region = found.single()
            return Paint(
                locateLabel(Paint.yellow(region.title), region),
                " - ", locateCoordinates(region),
                "/", Paint.green(RegionWorlds.locateInfo(region.world)),
            )
        }

        val pageSize = 10
        val maxPages = (found.size + pageSize - 1) / pageSize
        val page = requestedPage.coerceIn(1, maxPages)
        val startIndex = (page - 1) * pageSize
        val endIndex = minOf(startIndex + pageSize, found.size)
        val pageRegions = found.subList(startIndex, endIndex)

        if (maxPages > 1) {
            val pageHeader = if (page < maxPages) {
                Paint.gray("[").append(
                    Paint.yellow.runs("/rg locate $searchQuery ${page + 1}")("Page $page/$maxPages")
                ).append(Paint.gray("]:"))
            } else if (page > 1) {
                Paint.gray("[").append(
                    Paint.yellow.runs("/rg locate $searchQuery 1")("Page $page/$maxPages")
                ).append(Paint.gray("]:"))
            } else {
                Paint.gray("[Page $page/$maxPages]:")
            }
            player.sendSystemMessage(
                Paint("Located regions (", Paint.yellow(found.size), ") ", pageHeader)
            )
        } else {
            player.sendSystemMessage(Paint("Located regions (", Paint.yellow(found.size), "):"))
        }

        for (region in pageRegions) {
            player.sendSystemMessage(
                Paint(
                    " - ", locateLabel(Paint.yellow(region.title), region), " ",
                    locateCoordinates(region, includeY = false), "/", Paint.gray(RegionWorlds.locateInfo(region.world)),
                ),
            )
        }

        if (maxPages > 1) {
            val prevBtn = if (page > 1) {
                Paint.yellow.bold.runs("/rg locate $searchQuery ${page - 1}")("[< Prev]")
            } else {
                Paint.darkGray("[< Prev]")
            }
            val nextBtn = if (page < maxPages) {
                Paint.yellow.bold.runs("/rg locate $searchQuery ${page + 1}")("[Next >]")
            } else {
                Paint.darkGray("[Next >]")
            }
            player.sendSystemMessage(
                Paint(prevBtn, " ", Paint.gray("Page $page/$maxPages"), " ", nextBtn)
            )
        }

        return null
    }
    internal fun parseLocateQuery(
        rawQuery: String,
        hasMatches: (String) -> Boolean,
        maxPages: (String) -> Int,
    ): Pair<String, Int> {
        val trimmed = rawQuery.trim()
        val lastSpace = trimmed.lastIndexOf(' ')
        if (lastSpace != -1) {
            val candidateQuery = trimmed.substring(0, lastSpace).trim()
            val candidatePage = trimmed.substring(lastSpace + 1).toIntOrNull()
            if (candidatePage != null && candidatePage >= 1 && candidateQuery.isNotEmpty()) {
                val candidateHasMatches = hasMatches(candidateQuery)
                val fullHasMatches = hasMatches(trimmed)
                val maxPagesForCandidate = maxPages(candidateQuery)
                if (candidateHasMatches && (!fullHasMatches || candidatePage <= maxPagesForCandidate)) {
                    return candidateQuery to candidatePage
                }
            }
        }
        return trimmed to 1
    }

    /**
     * A region's name in a locate result, clickable: it prefills the command bar with the
     * teleport to that region, ready for an admin to confirm (or adjust) with Enter. An old
     * saved world with no live dimension stays visible but has no click: there is nowhere
     * valid to teleport to.
     */
    private fun locateLabel(text: MutableComponent, region: Region): Component {
        val command = teleportCommand(region) ?: return text
        return text.withStyle(
            Style.EMPTY
                .withClickEvent(ClickEvent.SuggestCommand(command))
                .withHoverEvent(HoverEvent.ShowText(Component.literal(LOCATE_HINT))),
        )
    }

    /** The coordinates in a locate result: clickable the same way as the region's name. */
    private fun locateCoordinates(region: Region, includeY: Boolean = true): Component {
        val coordinates = if (includeY) "${centerX(region)}/~/${centerZ(region)}" else "${centerX(region)}/${centerZ(region)}"
        return locateLabel(Paint.white(coordinates), region)
    }

    /** The command that takes an admin to [region]'s centre, or null when its World is not live. */
    private fun teleportCommand(region: Region): String? {
        val dimension = RegionWorlds.dimensionFor(region.world)?.identifier() ?: return null
        return "/execute in $dimension run tp @s ${centerX(region)} ~ ${centerZ(region)}"
    }

    // ---- shared lookups ----

    private fun legacyWorldOf(player: ServerPlayer): String =
        RegionWorlds.legacyName(player.level().dimension())

    private fun floorInt(value: Double): Int = floor(value).toInt()

    // The Portal's center arithmetic: Math.floor of the (possibly .5) midpoint.
    private fun centerX(region: Region): Int = Math.floorDiv(region.startX + region.endX, 2)

    private fun centerZ(region: Region): Int = Math.floorDiv(region.startZ + region.endZ, 2)
}
