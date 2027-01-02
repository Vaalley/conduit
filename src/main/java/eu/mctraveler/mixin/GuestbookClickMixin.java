package eu.mctraveler.mixin;

import eu.mctraveler.guestbook.GuestbookFeature;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hands the guestbook its button clicks. At the end, where vanilla is on the server thread. */
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class GuestbookClickMixin {

    @Inject(method = "handleCustomClickAction", at = @At("TAIL"))
    private void mctraveler$guestbookClick(ServerboundCustomClickActionPacket packet, CallbackInfo ci) {
        if ((Object) this instanceof ServerGamePacketListenerImpl game) {
            ServerPlayer player = game.player;
            GuestbookFeature.clicked(player, packet.id(), packet.payload());
        }
    }
}
