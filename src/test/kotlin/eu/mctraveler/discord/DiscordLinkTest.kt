package eu.mctraveler.discord

import java.util.UUID
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DiscordLinkTest {
    private val player = UUID.fromString("00000000-0000-4000-8000-000000000001")

    @AfterEach
    fun reset() = DiscordLink.clear()

    @Test
    fun aFirstRequestIsQueuedAndAnotherWhileItWaitsIsNot() {
        assertEquals(DiscordLink.Outcome.Queued, DiscordLink.request(player, "ExamplePlayer", 0))
        assertEquals(DiscordLink.Outcome.Waiting, DiscordLink.request(player, "ExamplePlayer", 1_000))
    }

    @Test
    fun observerGetsEachRequestOnce() {
        DiscordLink.request(player, "ExamplePlayer", 0)
        val first = DiscordLink.claim()
        assertEquals(listOf(player), first.map { it.uuid })
        assertEquals("ExamplePlayer", first.single().name)
        assertTrue(DiscordLink.claim().isEmpty(), "a request was handed out twice")
    }

    @Test
    fun anInviteIsShownAgainUntilItExpires() {
        DiscordLink.request(player, "ExamplePlayer", 0)
        val invite = DiscordLink.Invite("https://discord.gg/abc", expiresAt = 600_000)
        assertTrue(DiscordLink.answer(player, DiscordLink.Answer.Link(invite)))

        val again = DiscordLink.request(player, "ExamplePlayer", 300_000)
        assertSame(invite, (again as DiscordLink.Outcome.Existing).invite)
        // Expired: a fresh request goes to Observer again.
        assertEquals(DiscordLink.Outcome.Queued, DiscordLink.request(player, "ExamplePlayer", 600_001))
    }

    @Test
    fun aRefusalClearsTheRequestWithoutKeepingAnInvite() {
        DiscordLink.request(player, "ExamplePlayer", 0)
        assertTrue(DiscordLink.answer(player, DiscordLink.Answer.Refused("no")))
        assertEquals(DiscordLink.Outcome.Queued, DiscordLink.request(player, "ExamplePlayer", 1))
    }

    @Test
    fun answeringARequestNobodyMadeDoesNothing() {
        assertFalse(DiscordLink.answer(player, DiscordLink.Answer.Link(DiscordLink.Invite("https://discord.gg/x", 1))))
    }

    @Test
    fun aRequestNobodyAnswersExpires() {
        DiscordLink.request(player, "ExamplePlayer", 0)
        assertTrue(DiscordLink.expireStale(DiscordLink.ANSWER_TIMEOUT_MILLIS).isEmpty())
        assertEquals(listOf(player), DiscordLink.expireStale(DiscordLink.ANSWER_TIMEOUT_MILLIS + 1).map { it.uuid })
        assertEquals(DiscordLink.Outcome.Queued, DiscordLink.request(player, "ExamplePlayer", DiscordLink.ANSWER_TIMEOUT_MILLIS + 2))
    }

    @Test
    fun onlyDiscordInviteLinksAreAccepted() {
        assertTrue(DiscordLink.isInviteUrl("https://discord.gg/AbC123"))
        assertTrue(DiscordLink.isInviteUrl("https://discord.com/invite/AbC123"))
        assertFalse(DiscordLink.isInviteUrl("https://discord.gg/"))
        assertFalse(DiscordLink.isInviteUrl("https://evil.example/discord.gg/abc"))
        assertFalse(DiscordLink.isInviteUrl("http://discord.gg/abc"))
        assertFalse(DiscordLink.isInviteUrl("https://discord.gg/abc def"))
    }
}
