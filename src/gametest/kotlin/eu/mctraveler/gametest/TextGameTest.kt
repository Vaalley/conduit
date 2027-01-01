package eu.mctraveler.gametest

import eu.mctraveler.text.Lang
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket
import eu.mctraveler.text.TextReload
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.gametest.framework.GameTestHelper

/** The unknown-command line, and the text half of `/reload`. */
class TextGameTest {

    @GameTest
    fun aDisconnectScreenCarriesTheWordingFromTheFile(helper: GameTestHelper) {
        val player = TestPlayer.join(helper.level.server, "TextKicked")
        player.player.connection.disconnect(Component.translatable("multiplayer.disconnect.idling"))
        helper.succeedWhen {
            val reasons = player.clientboundPackets()
                .filterIsInstance<ClientboundDisconnectPacket>()
                .map { it.reason() }
            check(reasons.any { it.string == Lang.plain("disconnect.idling") && it.contents !is TranslatableContents }) {
                "the disconnect screen was $reasons"
            }
        }
    }

    @GameTest
    fun anUnknownCommandGetsTheServersOwnLine(helper: GameTestHelper) {
        val player = MessageCapturingPlayer.join(helper, "TextTypo")
        try {
            player.messages.clear()
            helper.level.server.commands.performPrefixedCommand(player.createCommandSourceStack(), "/nosuchthing 5")
            helper.assertValueEqual(
                player.messages.map { it.string },
                listOf("ERROR Unknown command /nosuchthing. Use /help to see the commands you can use."),
                "the reply to a command that does not exist",
            )
            helper.succeed()
        } finally {
            player.leave()
        }
    }

    @GameTest
    fun reloadAppliesDownloadedTextAndRefusesABrokenFile(helper: GameTestHelper) {
        val player = MessageCapturingPlayer.join(helper, "TextReloader")
        val directory = Files.createTempDirectory("conduit-text")
        val download = TextReload.fetch
        try {
            // Everything happens within this tick, so no other test can see the changed text.
            fun reload(messages: String): String {
                TextReload.fetch = { source ->
                    CompletableFuture.completedFuture(if (source == Lang.Source.MESSAGES) messages else "")
                }
                player.messages.clear()
                TextReload.reload(player.createCommandSourceStack(), directory)
                return player.messages.joinToString("\n") { it.string }
            }

            helper.assertValueEqual(reload("reload.done = {SUCCESS} Fresh words"), "SUCCESS Fresh words", "the reply to a reload")
            Lang.reset()
            TextReload.restore(directory)
            helper.assertValueEqual(Lang.plain("reload.done"), "SUCCESS Fresh words", "the text after a restart")

            val refusal = reload("broken line")
            helper.assertTrue(refusal.contains("messages.txt: line 1"), "the refusal does not name the line: $refusal")
            helper.assertValueEqual(Lang.plain("reload.done"), "SUCCESS Fresh words", "the text after a refused reload")
            helper.succeed()
        } finally {
            TextReload.fetch = download
            Lang.reset()
            directory.toFile().deleteRecursively()
            player.leave()
        }
    }
}
