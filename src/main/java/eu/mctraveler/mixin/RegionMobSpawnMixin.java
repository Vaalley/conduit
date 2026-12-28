package eu.mctraveler.mixin;

import eu.mctraveler.hooks.Hooks;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The region's {@code MOB_SPAWNING} flag: natural spawning and spawners (both ask
 * {@link SpawnPlacements#checkSpawnRules} before they place a mob) do not spawn inside a
 * region that has the flag off. Every other way a mob appears is left alone.
 */
@Mixin(SpawnPlacements.class)
public abstract class RegionMobSpawnMixin {

    @Inject(method = "checkSpawnRules", at = @At("HEAD"), cancellable = true)
    private static <T extends Entity> void mctraveler$keepMobsOutOfRegions(
            EntityType<T> type,
            ServerLevelAccessor level,
            EntitySpawnReason reason,
            BlockPos pos,
            RandomSource random,
            CallbackInfoReturnable<Boolean> cir) {
        if (!Hooks.allowsMobSpawn(level, pos, reason)) {
            cir.setReturnValue(false);
        }
    }
}
