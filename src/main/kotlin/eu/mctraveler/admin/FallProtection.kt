package eu.mctraveler.admin

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.DamageTypeTags

/**
 * Ten seconds without fall damage for someone coming out of admin mode, who may well be
 * in mid-air. A player who left the server in admin mode gets it when they next join.
 */
object FallProtection {
    const val TICKS = 200

    /** Kept on the player, so it is saved with them and survives a restart. */
    private const val OWED_TAG = "mctraveler.fall_protection"

    /** The server tick each protection runs out on. */
    private val until = ConcurrentHashMap<UUID, Int>()

    fun register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { entity, source, _ ->
            !(entity is ServerPlayer && source.`is`(DamageTypeTags.IS_FALL) && isProtected(entity))
        }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ ->
            if (handler.player.removeTag(OWED_TAG)) start(handler.player)
        }
        ServerLifecycleEvents.SERVER_STOPPED.register { until.clear() }
    }

    fun start(player: ServerPlayer) {
        until[player.uuid] = player.level().server.tickCount + TICKS
    }

    /** For a player who is on the way out: protects them once they are back. */
    fun oweOnNextJoin(player: ServerPlayer) {
        player.addTag(OWED_TAG)
    }

    fun isProtected(player: ServerPlayer): Boolean =
        player.level().server.tickCount < (until[player.uuid] ?: return false)
}
