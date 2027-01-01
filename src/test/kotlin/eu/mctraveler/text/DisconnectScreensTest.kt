package eu.mctraveler.text

import eu.mctraveler.MinecraftTestBootstrap
import net.minecraft.network.chat.Component
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

class DisconnectScreensTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrapMinecraft() = MinecraftTestBootstrap.ensure()
    }

    @AfterEach
    fun notRestarting() {
        DisconnectScreens.restarting = false
    }

    private fun reworded(key: String, vararg args: Any): String =
        DisconnectScreens.reword(Component.translatable(key, *args)).string

    @Test
    fun `a vanilla reason takes the line from the file`() {
        assertEquals("The server is full!", reworded("multiplayer.disconnect.server_full"))
        assertEquals("Timed out", reworded("disconnect.timeout"))
        assertEquals("Incompatible client! Please use 26.4", reworded("multiplayer.disconnect.outdated_client", "26.4"))
        assertEquals("Internal error", reworded("disconnect.genericReason", "Internal error"))
    }

    @Test
    fun `lines vanilla adds after a reason are reworded too`() {
        val reason = Component.translatable("multiplayer.disconnect.banned.reason", "griefing")
            .append(Component.translatable("multiplayer.disconnect.banned.expiration", "tomorrow"))
        assertEquals(
            "You are banned from this server.\nReason: griefing\nYour ban will be removed on tomorrow",
            DisconnectScreens.reword(reason).string,
        )
    }

    @Test
    fun `a restart says so instead of saying the server closed`() {
        assertEquals("Server closed", reworded("multiplayer.disconnect.server_shutdown"))
        DisconnectScreens.restarting = true
        assertEquals(Lang.plain("disconnect.server_restarting"), reworded("multiplayer.disconnect.server_shutdown"))
    }

    @Test
    fun `text the file has no line for is left alone`() {
        val unknown = Component.translatable("multiplayer.disconnect.not_in_the_file")
        assertSame(unknown, DisconnectScreens.reword(unknown))
        val written = Component.literal("You have been banned")
        assertSame(written, DisconnectScreens.reword(written))
    }
}
