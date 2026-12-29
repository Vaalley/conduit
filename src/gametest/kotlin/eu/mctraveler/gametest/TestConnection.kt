package eu.mctraveler.gametest

import net.minecraft.network.Connection
import net.minecraft.network.DisconnectionDetails
import net.minecraft.network.protocol.PacketFlow

/**
 * A test player's serverbound connection. Until 26.4 a kick or ban handled the
 * disconnection on the spot (the server ran `handleDisconnection` itself); since 26.4
 * that is left to the network tick, which only polls real client connections. A test
 * player's connection is never polled, so this one handles its disconnection as soon as
 * it is told to disconnect — what the network tick does for a real client a moment later.
 */
open class TestConnection : Connection(PacketFlow.SERVERBOUND) {
    override fun disconnect(details: DisconnectionDetails) {
        super.disconnect(details)
        handleDisconnection()
    }
}
