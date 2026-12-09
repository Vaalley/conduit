package eu.mctraveler.mixin;

import com.mojang.authlib.GameProfile;
import eu.mctraveler.hooks.Hooks;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * The two aliased identities' login-time GameProfile swap (spec User Story 42),
 * the Fabric equivalent of the Portal's TravelPatchFeature remap.
 *
 * <p>Since 26.4 two methods store the login profile: {@code applyConnectionEncryption},
 * which the Mojang auth thread calls with the authenticated profile (i.e. after
 * Mojang auth), and {@code startOfflineClientVerification}, which the offline and
 * singleplayer paths call directly from {@code handleHello}. Swapping the profile
 * argument of both means the stored {@code resolvedUserProfile}, and with it everything built from it
 * downstream — the ServerPlayer, its playerdata file, tab-list entry, region
 * membership checks, and the mod's name cache — sees only the remapped
 * identity. The swap itself (table, case-sensitive match, log line) lives in
 * {@code IdentityRemaps}; every profile not in the table passes through
 * untouched.
 */
@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class ServerLoginPacketListenerImplMixin {

    @ModifyVariable(
        method = {
            "startOfflineClientVerification(Lcom/mojang/authlib/GameProfile;)V",
            "applyConnectionEncryption(Lcom/mojang/authlib/GameProfile;Lnet/minecraft/util/crypto/SessionKeys;)V"
        },
        at = @At("HEAD"),
        argsOnly = true,
        require = 2
    )
    private GameProfile mctraveler$remapAliasedIdentities(GameProfile profile) {
        return Hooks.remapProfile(profile);
    }
}
