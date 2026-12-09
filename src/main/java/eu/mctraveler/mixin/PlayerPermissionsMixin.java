package eu.mctraveler.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import eu.mctraveler.command.PlayerPermissions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Tags a player's permissions with the player, so the mod's command gates
 * ({@link eu.mctraveler.command.PlayerCheck}) can decide by rank and admin mode.
 */
@Mixin(ServerPlayer.class)
public abstract class PlayerPermissionsMixin {
    @ModifyReturnValue(method = "permissions", at = @At("RETURN"))
    private PermissionSet mctraveler$tagWithPlayer(PermissionSet permissions) {
        return new PlayerPermissions((ServerPlayer) (Object) this, permissions);
    }
}
