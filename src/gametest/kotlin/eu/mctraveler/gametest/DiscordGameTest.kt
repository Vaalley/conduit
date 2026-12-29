package eu.mctraveler.gametest

import eu.mctraveler.discord.DiscordLink
import eu.mctraveler.discord.DiscordRelay
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.gametest.framework.GameTestHelper

/** `/discord` (issue #26): the player's side. Observer's side is its own repository. */
class DiscordGameTest {

    @GameTest
    fun theCommandQueuesARequestForObserver(helper: GameTestHelper) {
        DiscordLink.clear()
        val player = MessageCapturingPlayer.join(helper, "T26Queue")
        try {
            player.runCommand("discord")
            val queued = DiscordLink.claim()
            helper.assertTrue(queued.any { it.uuid == player.uuid && it.name == "T26Queue" }, "no request queued: $queued")
            helper.assertTrue(
                player.messages.any { it.string.contains("Creating your Discord invite link") },
                "no acknowledgement: ${player.messages.map { it.string }}",
            )
            player.runCommand("discord")
            helper.assertTrue(
                player.messages.last().string.contains("still being created"),
                "second ask said ${player.messages.last().string}",
            )
            helper.succeed()
        } finally {
            DiscordLink.clear()
            player.leave()
        }
    }

    @GameTest
    fun anInviteIsShownAndShownAgain(helper: GameTestHelper) {
        DiscordLink.clear()
        val player = MessageCapturingPlayer.join(helper, "T26Invite")
        try {
            player.runCommand("discord")
            val invite = DiscordLink.Invite("https://discord.gg/testinvite", System.currentTimeMillis() + 600_000)
            val answer = DiscordLink.Answer.Link(invite)
            helper.assertTrue(DiscordLink.answer(player.uuid, answer), "the request was not waiting")
            DiscordLink.deliver(helper.level.server, player.uuid, answer)
            helper.assertTrue(
                player.messages.last().string.contains("Your Discord invite is ready: https://discord.gg/testinvite"),
                "invite said ${player.messages.last().string}",
            )
            player.runCommand("discord")
            helper.assertTrue(
                player.messages.last().string.contains("still valid: https://discord.gg/testinvite"),
                "repeat said ${player.messages.last().string}",
            )
            helper.assertTrue(DiscordLink.claim().isEmpty(), "a repeat ask reached Observer")
            helper.succeed()
        } finally {
            DiscordLink.clear()
            player.leave()
        }
    }

    @GameTest
    fun aPlayerWhoAlreadyJoinedIsToldSo(helper: GameTestHelper) {
        DiscordLink.clear()
        val player = MessageCapturingPlayer.join(helper, "T26Joined")
        try {
            player.runCommand("discord")
            val answer = DiscordLink.Answer.Refused(DiscordLink.ALREADY_JOINED_MESSAGE)
            DiscordLink.answer(player.uuid, answer)
            DiscordLink.deliver(helper.level.server, player.uuid, answer)
            helper.assertTrue(
                player.messages.last().string.contains(
                    "You have already joined the server. If you believe this is an error, please contact an admin.",
                ),
                "refusal said ${player.messages.last().string}",
            )
            helper.succeed()
        } finally {
            DiscordLink.clear()
            player.leave()
        }
    }

    @GameTest
    fun aRelayedMessageHasTheDiscordTagAndFileLinks(helper: GameTestHelper) {
        val url = "https://discord.com/channels/1/2/3"
        val labels = listOf(DiscordRelay.label("image", "PNG"), DiscordRelay.label("video", "mp4"))
        val line = DiscordRelay.message("Sender", "look", false, url, labels)
        helper.assertTrue(line.string == "[ᴅɪѕᴄᴏʀᴅ] Sender: look [image.png] [video.mp4]", "line said ${line.string}")
        val clicks = clicks(line)
        helper.assertTrue(clicks["ᴅɪѕᴄᴏʀᴅ"] == ClickEvent.RunCommand("/discord"), "tag click: $clicks")
        helper.assertTrue(clicks["image.png"] == ClickEvent.OpenUrl(java.net.URI.create(url)), "file click: $clicks")

        val filesOnly = DiscordRelay.message("Sender", "", true, "https://example.com/", listOf("file.zip"))
        helper.assertTrue(filesOnly.string == "[ᴅɪѕᴄᴏʀᴅ] Sender: [file.zip]", "line said ${filesOnly.string}")
        helper.assertTrue(
            clicks(filesOnly).values.none { it is ClickEvent.OpenUrl },
            "a link outside Discord was made clickable",
        )
        helper.succeed()
    }

    /** The clickable pieces of [line]: their text and what clicking does. */
    private fun clicks(line: Component): Map<String, ClickEvent> {
        val own = line.style.clickEvent?.let { mapOf(line.string to it) }.orEmpty()
        return line.siblings.fold(own) { found, part -> found + clicks(part) }
    }
}
