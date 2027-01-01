package eu.mctraveler.mixin;

import eu.mctraveler.hooks.Hooks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Where no raid may begin (see {@link RegionRaidStartMixin}), Bad Omen stays Bad Omen
 * rather than turning into a Raid Omen that would be spent for nothing.
 */
@Mixin(targets = "net.minecraft.world.effect.BadOmenMobEffect")
public abstract class RegionBadOmenMixin {

    @Inject(method = "applyEffectTick", at = @At("HEAD"), cancellable = true)
    private void mctraveler$keepBadOmen(
            ServerLevel level,
            LivingEntity entity,
            int amplifier,
            CallbackInfoReturnable<Boolean> cir) {
        if (entity instanceof ServerPlayer) {
            BlockPos pos = entity.blockPosition();
            if (level.getRaidAt(pos) == null && !Hooks.allowsMobSpawn(level, pos, EntitySpawnReason.NATURAL)) {
                cir.setReturnValue(true);
            }
        }
    }
}
