package eu.mctraveler.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import eu.mctraveler.hooks.Hooks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.entity.raid.Raids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * No raid begins in a region with {@code MOB_SPAWNING} off: neither where the player set it
 * off nor with its village centre there. A raid already running is left alone.
 */
@Mixin(Raids.class)
public abstract class RegionRaidStartMixin {

    @Inject(
            method = "createOrExtendRaid",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/raid/Raids;getOrCreateRaid(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/entity/raid/Raid;"),
            cancellable = true)
    private void mctraveler$noRaidsInRegions(
            ServerPlayer player,
            BlockPos omenPos,
            CallbackInfoReturnable<Raid> cir,
            @Local(ordinal = 1) BlockPos centre) {
        ServerLevel level = player.level();
        if (level.getRaidAt(centre) == null
                && (!Hooks.allowsMobSpawn(level, omenPos, EntitySpawnReason.NATURAL)
                        || !Hooks.allowsMobSpawn(level, centre, EntitySpawnReason.NATURAL))) {
            cir.setReturnValue(null);
        }
    }
}
