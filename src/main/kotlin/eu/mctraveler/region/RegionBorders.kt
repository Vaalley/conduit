package eu.mctraveler.region

import eu.mctraveler.text.Paint
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundGameTestHighlightPosPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer

/**
 * `/rg borders` (issue #119): an admin-only way to *see* region borders, using nothing
 * but the vanilla client.
 *
 * It borrows the game-test highlight packet, which makes the client draw a translucent
 * green cube on one block for ten seconds. A border is just a ring of those, so this
 * is a first, rough version — see the limits below — rather than the final look:
 *
 * - the colour and the lifetime are fixed by the client, so every region looks the same;
 * - each cube carries a small coordinate label, which is what the packet's second
 *   position is shown as (here: the block's offset from the region's north-west corner);
 * - one cube per sampled block, so only the stretch near the admin is drawn, and not
 *   every block of it.
 *
 * Cubes live ten seconds on the client, so they are simply re-sent while the toggle is
 * on and left to fade once it is off.
 */
object RegionBorders {

    /** How far from the admin (in blocks, each axis) borders are drawn. */
    private const val RADIUS = 48

    /** Every Nth block of an edge gets a cube; corners always do. */
    private const val STEP = 2

    /** The client keeps a cube for 200 ticks; resend well inside that. */
    private const val REFRESH_TICKS = 100

    /** A hard cap on cubes per refresh, so a huge cluster of regions cannot flood a connection. */
    private const val MAX_CUBES = 800

    private val watching = HashSet<UUID>()

    fun register() {
        ServerTickEvents.END_SERVER_TICK.register(::onTick)
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> watching.remove(handler.player.uuid) }
    }

    /** Flips [player]'s toggle; admins in admin mode only. */
    fun toggle(player: ServerPlayer): Component {
        if (!RegionsFeature.isAdmin(player)) return Paint.error("Only admins can show region borders")
        if (!watching.add(player.uuid)) {
            watching.remove(player.uuid)
            return Paint.success("Region borders ", Paint.green("off"), " (the markers fade within ten seconds)")
        }
        draw(player)
        return Paint.success("Region borders ", Paint.green("on"))
    }

    private fun onTick(server: MinecraftServer) {
        if (watching.isEmpty() || server.tickCount % REFRESH_TICKS != 0) return
        for (uuid in watching.toList()) {
            val player = server.playerList.getPlayer(uuid)
            if (player == null || !RegionsFeature.isAdmin(player)) {
                watching.remove(uuid)
                continue
            }
            draw(player)
        }
    }

    private fun draw(player: ServerPlayer) {
        val service = RegionsFeature.service ?: return
        val world = RegionWorlds.legacyName(player.level().dimension())
        val px = floor(player.x).toInt()
        val py = floor(player.y).toInt()
        val pz = floor(player.z).toInt()
        var sent = 0

        fun send(region: Region, x: Int, z: Int) {
            if (sent >= MAX_CUBES || abs(x - px) > RADIUS || abs(z - pz) > RADIUS) return
            val y = py.coerceIn(region.minY, region.maxY)
            player.connection.send(
                ClientboundGameTestHighlightPosPacket(BlockPos(x, y, z), BlockPos(x - region.minX, 0, z - region.minZ)),
            )
            sent++
        }

        fun ring(region: Region) {
            if (region.world == world &&
                region.minX - RADIUS <= px && px <= region.maxX + RADIUS &&
                region.minZ - RADIUS <= pz && pz <= region.maxZ + RADIUS
            ) {
                for (x in region.minX..region.maxX step STEP) {
                    send(region, x, region.minZ)
                    send(region, x, region.maxZ)
                }
                for (z in region.minZ..region.maxZ step STEP) {
                    send(region, region.minX, z)
                    send(region, region.maxX, z)
                }
                // Step can skip the far corner.
                send(region, region.maxX, region.maxZ)
                send(region, region.maxX, region.minZ)
                send(region, region.minX, region.maxZ)
            }
            region.subRegions.forEach(::ring)
        }
        service.roots.forEach(::ring)
    }
}
