package eu.mctraveler.region

import eu.mctraveler.text.Paint
import java.util.EnumMap
import java.util.IdentityHashMap
import java.util.UUID
import kotlin.math.floor
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.FloatTag
import net.minecraft.nbt.ListTag
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.ProblemReporter
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.storage.TagValueInput
import net.minecraft.world.phys.Vec3

/**
 * `/rg borders` (issue #119): a way for anyone to *see* region borders with nothing but
 * the vanilla client.
 *
 * Each border is a thin translucent glass wall — a vanilla block display entity that
 * exists only on the player's client (the server never adds it to the world, it just tells
 * that one connection about it). So only they see it, any number of regions show at
 * once, and it costs nothing while the player stands still.
 *
 * Walls are coloured by what they border: purple for admin regions, light blue for public ones,
 * green for sub-regions, lime for the rest, and yellow for the region the player is in. A
 * region with custom height bounds also gets a floor and a lid, making it a closed box.
 * They are drawn at full brightness so they read at night.
 *
 * Only the stretch near the player is drawn, snapped to a 16-block grid so the walls are
 * re-sent when the player crosses a grid line instead of at every step.
 */
object RegionBorders {

    /** Regions further than this (blocks, each axis) from the admin are not drawn. */
    private const val RADIUS = 64

    /** How far above and below the admin a wall reaches. */
    private const val HEIGHT_REACH = 48

    /** The grid the visible window snaps to. */
    private const val GRID = 16

    private const val REFRESH_TICKS = 20

    /** How thick a wall is, in blocks. */
    private const val THICKNESS = 0.1f

    /** Sent when someone turns borders on. */
    private val INTRO: Component
        get() = Paint.aqua.bold("INFO").let { prefix ->
            Component.empty().append(prefix).append(" ").append(
                Paint.gray(
                    "This feature is experimental and may not render properly.\n" +
                        "Region borders render in a radius of $RADIUS blocks around you. " +
                        "It updates once every second when you move. Type ",
                    Paint.darkGray("/region borders"),
                    " again to turn back off.",
                ),
            )
        }

    enum class Side { WEST, EAST, NORTH, SOUTH, TOP, BOTTOM }

    /** Where one wall goes and what it is made of; equal geometry means nothing needs re-sending. */
    data class Wall(
        val x: Double,
        val y: Double,
        val z: Double,
        val sx: Float,
        val sy: Float,
        val sz: Float,
        val block: String,
        /**
         * Where the entity itself sits. The client only draws a display entity if the section
         * its origin is in has been built, and sections deep underground never are — so a
         * wall whose own corner is below ground would vanish. The origin is instead placed
         * beside the admin, in a section they can see, and the model is shifted from there.
         */
        val ox: Double = x,
        val oy: Double = y,
        val oz: Double = z,
    )

    private class Shown(var world: String, val walls: IdentityHashMap<Region, MutableMap<Side, Pair<Wall, Int>>> = IdentityHashMap())

    private val watching = HashMap<UUID, Shown>()

    fun register() {
        ServerTickEvents.END_SERVER_TICK.register(::onTick)
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> watching.remove(handler.player.uuid) }
        // The client forgets every entity when it changes level; so does our record.
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register { player, _, _ ->
            watching[player.uuid]?.walls?.clear()
        }
    }

    /** Flips [player]'s toggle. */
    fun toggle(player: ServerPlayer): Component {
        val shown = watching.remove(player.uuid)
        if (shown != null) {
            removeAll(player, shown)
            return Paint.success("Region borders ", Paint.green("off"))
        }
        val fresh = Shown(RegionWorlds.legacyName(player.level().dimension()))
        watching[player.uuid] = fresh
        refresh(player, fresh)
        return Component.empty().append(Paint.success("Region borders ", Paint.green("on"))).append("\n").append(INTRO)
    }

    private fun onTick(server: MinecraftServer) {
        if (watching.isEmpty() || server.tickCount % REFRESH_TICKS != 0) return
        for ((uuid, shown) in watching.entries.toList()) {
            val player = server.playerList.getPlayer(uuid)
            if (player == null) {
                watching.remove(uuid)
                continue
            }
            refresh(player, shown)
        }
    }

    private fun removeAll(player: ServerPlayer, shown: Shown) {
        val ids = shown.walls.values.flatMap { it.values.map { (_, id) -> id } }
        if (ids.isNotEmpty()) player.connection.send(ClientboundRemoveEntitiesPacket(*ids.toIntArray()))
        shown.walls.clear()
    }

    /** Brings what [player] sees in line with the regions around them: add, move and remove walls. */
    private fun refresh(player: ServerPlayer, shown: Shown) {
        val service = RegionsFeature.service ?: return
        val level = player.level() as? ServerLevel ?: return
        val world = RegionWorlds.legacyName(level.dimension())
        if (world != shown.world) {
            shown.world = world
            shown.walls.clear()
        }
        val here = RegionsFeature.regionAt(level, player.blockPosition())
        val px = floor(player.x).toInt()
        val py = floor(player.y).toInt()
        val pz = floor(player.z).toInt()

        val wanted = IdentityHashMap<Region, Map<Side, Wall>>()
        fun collect(region: Region) {
            if (region.world == world) {
                val walls = wallsFor(region, px, py, pz, colourOf(region, here))
                if (walls.isNotEmpty()) wanted[region] = walls
            }
            region.subRegions.forEach(::collect)
        }
        service.roots.forEach(::collect)

        val removed = ArrayList<Int>()
        for (region in shown.walls.keys.toList()) {
            val have = shown.walls.getValue(region)
            val want = wanted[region].orEmpty()
            for (side in have.keys.toList()) {
                val (wall, id) = have.getValue(side)
                if (want[side] != wall) {
                    removed += id
                    have.remove(side)
                }
            }
            if (have.isEmpty()) shown.walls.remove(region)
        }
        if (removed.isNotEmpty()) player.connection.send(ClientboundRemoveEntitiesPacket(*removed.toIntArray()))

        for ((region, sides) in wanted) {
            val have = shown.walls.getOrPut(region) { EnumMap(Side::class.java) }
            for ((side, wall) in sides) {
                if (have.containsKey(side)) continue
                val entity = displayOf(level, wall)
                have[side] = wall to entity.id
                player.connection.send(
                    ClientboundAddEntityPacket(
                        entity.id, entity.uuid, entity.x, entity.y, entity.z, 0f, 0f,
                        EntityTypes.BLOCK_DISPLAY, 0, Vec3.ZERO, 0.0,
                    ),
                )
                player.connection.send(ClientboundSetEntityDataPacket(entity.id, entity.entityData.nonDefaultValues!!))
            }
        }
    }

    /** The block a wall is made of: yellow where the admin stands, otherwise by what the region is. */
    private fun colourOf(region: Region, here: Region?): String {
        val block: Block = when {
            region === here -> Blocks.STAINED_GLASS.yellow()
            RegionFlags.ADMIN_REGION in region.flags -> Blocks.STAINED_GLASS.purple()
            RegionFlags.PUBLIC in region.flags -> Blocks.STAINED_GLASS.lightBlue()
            region.parent != null -> Blocks.STAINED_GLASS.green()
            else -> Blocks.STAINED_GLASS.lime()
        }
        return BuiltInRegistries.BLOCK.getKey(block).toString()
    }

    /**
     * The walls of [region] that fall inside the window around ([px], [py], [pz]), or none if
     * the region is out of reach. A region wall sits on the outer face of its edge blocks.
     */
    fun wallsFor(region: Region, px: Int, py: Int, pz: Int, block: String): Map<Side, Wall> {
        val x0 = snap(px - RADIUS, down = true)
        val x1 = snap(px + RADIUS, down = false)
        val z0 = snap(pz - RADIUS, down = true)
        val z1 = snap(pz + RADIUS, down = false)
        val y0 = maxOf(region.minY, snap(py - HEIGHT_REACH, down = true))
        val y1 = minOf(region.maxY + 1, snap(py + HEIGHT_REACH, down = false))
        val west = region.minX
        val east = region.maxX + 1
        val north = region.minZ
        val south = region.maxZ + 1
        // Clip each edge to the window; an edge wholly outside it is not drawn.
        val zFrom = maxOf(north, z0)
        val zTo = minOf(south, z1)
        val xFrom = maxOf(west, x0)
        val xTo = minOf(east, x1)
        if (y1 <= y0) return emptyMap()
        val height = (y1 - y0).toFloat()
        val walls = LinkedHashMap<Side, Wall>()
        val half = THICKNESS / 2.0
        // The centre of the admin's grid cell, pulled onto each wall: near them, so in view.
        val cx = Math.floorDiv(px, GRID) * GRID + GRID / 2.0
        val cy = Math.floorDiv(py, GRID) * GRID + GRID / 2.0
        val cz = Math.floorDiv(pz, GRID) * GRID + GRID / 2.0
        fun wall(x: Double, y: Double, z: Double, sx: Float, sy: Float, sz: Float) =
            Wall(x, y, z, sx, sy, sz, block, cx.coerceIn(x, x + sx), cy.coerceIn(y, y + sy), cz.coerceIn(z, z + sz))
        if (zTo > zFrom) {
            if (west in x0..x1) walls[Side.WEST] = wall(west - half, y0.toDouble(), zFrom.toDouble(), THICKNESS, height, (zTo - zFrom).toFloat())
            if (east in x0..x1) walls[Side.EAST] = wall(east - half, y0.toDouble(), zFrom.toDouble(), THICKNESS, height, (zTo - zFrom).toFloat())
        }
        if (xTo > xFrom) {
            if (north in z0..z1) walls[Side.NORTH] = wall(xFrom.toDouble(), y0.toDouble(), north - half, (xTo - xFrom).toFloat(), height, THICKNESS)
            if (south in z0..z1) walls[Side.SOUTH] = wall(xFrom.toDouble(), y0.toDouble(), south - half, (xTo - xFrom).toFloat(), height, THICKNESS)
        }
        // A region with custom height bounds is a box: close it with a floor and a lid, where they are in reach.
        val custom = region.startY != Region.DEFAULT_START_Y || region.endY != Region.DEFAULT_END_Y
        if (custom && xTo > xFrom && zTo > zFrom) {
            val wy0 = snap(py - HEIGHT_REACH, down = true)
            val wy1 = snap(py + HEIGHT_REACH, down = false)
            val top = region.maxY + 1
            val bottom = region.minY
            val w = (xTo - xFrom).toFloat()
            val d = (zTo - zFrom).toFloat()
            if (top in wy0..wy1) walls[Side.TOP] = wall(xFrom.toDouble(), top - half, zFrom.toDouble(), w, THICKNESS, d)
            if (bottom in wy0..wy1) walls[Side.BOTTOM] = wall(xFrom.toDouble(), bottom - half, zFrom.toDouble(), w, THICKNESS, d)
        }
        return walls
    }

    private fun snap(value: Int, down: Boolean): Int {
        val base = Math.floorDiv(value, GRID) * GRID
        return if (down || base == value) base else base + GRID
    }

    /** A block display for [wall], built the way `/summon` would, but never added to the world. */
    fun displayOf(level: ServerLevel, wall: Wall): Display.BlockDisplay {
        val entity = EntityTypes.BLOCK_DISPLAY.create(level, EntitySpawnReason.COMMAND) as Display.BlockDisplay
        val tag = CompoundTag()
        tag.putString("block_state", wall.block)
        tag.put(
            "transformation",
            CompoundTag().also {
                // The model starts at the wall's own corner, wherever the entity itself sits.
                it.put("translation", floats((wall.x - wall.ox).toFloat(), (wall.y - wall.oy).toFloat(), (wall.z - wall.oz).toFloat()))
                it.put("left_rotation", floats(0f, 0f, 0f, 1f))
                it.put("scale", floats(wall.sx, wall.sy, wall.sz))
                it.put("right_rotation", floats(0f, 0f, 0f, 1f))
            },
        )
        // Full brightness, and visible from further away than the default.
        tag.put("brightness", CompoundTag().also { it.putInt("block", 15); it.putInt("sky", 15) })
        tag.putFloat("view_range", 4f)
        // Culling box, centred on the origin and reaching up from it: wide enough to cover the
        // wall's furthest end, and up to its top.
        val reach = maxOf(wall.ox - wall.x, wall.x + wall.sx - wall.ox, wall.oz - wall.z, wall.z + wall.sz - wall.oz)
        tag.putFloat("width", (2 * reach).toFloat())
        tag.putFloat("height", maxOf(1.0, wall.y + wall.sy - wall.oy).toFloat())
        entity.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag))
        entity.setPos(wall.ox, wall.oy, wall.oz)
        return entity
    }

    private fun floats(vararg values: Float): ListTag = ListTag().also { list -> values.forEach { list.add(FloatTag.valueOf(it)) } }
}
