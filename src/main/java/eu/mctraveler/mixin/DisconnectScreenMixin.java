package eu.mctraveler.mixin;

import eu.mctraveler.hooks.Hooks;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Every disconnect screen, whichever stage of the connection sends it, leaves through here. */
@Mixin(Connection.class)
public abstract class DisconnectScreenMixin {
    @ModifyVariable(
        method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V",
        at = @At("HEAD"),
        argsOnly = true
    )
    private Packet<?> mctraveler$rewordDisconnect(Packet<?> packet) {
        return Hooks.disconnectScreen(packet);
    }
}
