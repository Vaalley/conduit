package eu.mctraveler.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import eu.mctraveler.hooks.Hooks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.NetherPortalBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The region's {@code MOB_SPAWNING} flag for the zombified piglins a nether portal lets
 * through. The game spawns them as part of a structure, without asking the placement check
 * (see {@link RegionMobSpawnMixin}), so they are judged here as a natural spawn.
 */
@Mixin(NetherPortalBlock.class)
public abstract class RegionPortalPiglinMixin {

    @WrapOperation(
            method = "randomTick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/EntityType;spawn(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/EntitySpawnReason;)Lnet/minecraft/world/entity/Entity;"))
    private Entity mctraveler$keepPiglinsOutOfRegions(
            EntityType<?> type,
            ServerLevel level,
            BlockPos pos,
            EntitySpawnReason reason,
            Operation<Entity> original) {
        if (!Hooks.allowsMobSpawn(level, pos, EntitySpawnReason.NATURAL)) {
            return null;
        }
        return original.call(type, level, pos, reason);
    }
}
