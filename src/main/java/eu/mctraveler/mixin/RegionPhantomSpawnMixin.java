package eu.mctraveler.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import eu.mctraveler.hooks.Hooks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The region's {@code MOB_SPAWNING} flag for phantoms, which have a spawner of their own that
 * never asks {@code SpawnPlacements#checkSpawnRules} (see {@link RegionMobSpawnMixin}). They
 * appear well above the player they come for, so both places are asked: a region with a height
 * limit would otherwise still be visited.
 */
@Mixin(PhantomSpawner.class)
public abstract class RegionPhantomSpawnMixin {

    @WrapOperation(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/NaturalSpawner;isValidEmptySpawnBlock("
                            + "Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;"
                            + "Lnet/minecraft/world/level/block/state/BlockState;"
                            + "Lnet/minecraft/world/level/material/FluidState;"
                            + "Lnet/minecraft/world/entity/EntityType;)Z"))
    private boolean mctraveler$keepPhantomsOutOfRegions(
            BlockGetter level,
            BlockPos spawnPos,
            BlockState block,
            FluidState fluid,
            EntityType<?> type,
            Operation<Boolean> original,
            @Local ServerPlayer player) {
        if (level instanceof LevelReader reader
                && !(Hooks.allowsMobSpawn(reader, spawnPos, EntitySpawnReason.NATURAL)
                        && Hooks.allowsMobSpawn(reader, player.blockPosition(), EntitySpawnReason.NATURAL))) {
            return false;
        }
        return original.call(level, spawnPos, block, fluid, type);
    }
}
