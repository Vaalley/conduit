package eu.mctraveler.discord

import com.mojang.brigadier.Command
import eu.mctraveler.text.Paint
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer

/**
 * `/discord` (issue #26): hands a player a personal, single-use Discord invite.
 *
 * Conduit never talks to Discord. A player's request is queued here, the Observer bot polls
 * for it over the HTTP interface, creates the invite and posts the link back, and the link is
 * then shown to the player. When they join through it, Observer gives them the Traveler role
 * and sets their nickname to their Minecraft username. Which Discord account belongs to which
 * player is Observer's to record, so nothing about the links is stored here.
 *
 * Asking again while the invite is still valid shows the same link instead of making another.
 */
object DiscordLink {
    /** How long Observer has to answer before the player is told it is not responding. */
    const val ANSWER_TIMEOUT_MILLIS = 20_000L

    /** What Observer answers a request with when the player has already joined. */
    const val REFUSED_ALREADY_JOINED = "already_joined"

    const val ALREADY_JOINED_MESSAGE =
        "You have already joined the server. If you believe this is an error, please contact an admin."

    private val INVITE_PREFIXES = listOf("https://discord.gg/", "https://discord.com/invite/")

    /** A player waiting for Observer; [claimed] once Observer has fetched it, so it is handed out once. */
    class Request(val uuid: UUID, val name: String, val at: Long, @Volatile var claimed: Boolean = false)

    class Invite(val url: String, val expiresAt: Long)

    /** What `/discord` did with a request. */
    sealed interface Outcome {
        /** The invite from an earlier request is still valid. */
        class Existing(val invite: Invite) : Outcome

        /** A new request is now waiting for Observer. */
        data object Queued : Outcome

        /** An earlier request is still waiting for Observer. */
        data object Waiting : Outcome
    }

    private val pending = ConcurrentHashMap<UUID, Request>()
    private val invites = ConcurrentHashMap<UUID, Invite>()

    fun register() {
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            dispatcher.register(
                Commands.literal("discord").executes { context ->
                    val player = context.source.playerOrException
                    val outcome = request(player.uuid, player.gameProfile.name, System.currentTimeMillis())
                    player.sendSystemMessage(
                        when (outcome) {
                            is Outcome.Existing -> inviteMessage(outcome.invite, again = true)
                            Outcome.Queued -> Paint.info("Creating your Discord invite link...")
                            Outcome.Waiting -> Paint.info("Your Discord invite link is still being created.")
                        },
                    )
                    Command.SINGLE_SUCCESS
                },
            )
        }
        ServerTickEvents.END_SERVER_TICK.register(::onTick)
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> pending.remove(handler.player.uuid) }
    }

    fun clear() {
        pending.clear()
        invites.clear()
    }

    /** Records that [uuid] wants an invite, unless they already have a live one or one is on its way. */
    fun request(uuid: UUID, name: String, now: Long): Outcome {
        invites[uuid]?.let { if (it.expiresAt > now) return Outcome.Existing(it) else invites.remove(uuid, it) }
        if (pending.putIfAbsent(uuid, Request(uuid, name, now)) != null) return Outcome.Waiting
        return Outcome.Queued
    }

    /** The requests Observer has not fetched yet; each is returned once. */
    fun claim(): List<Request> = pending.values.filter { !it.claimed }.onEach { it.claimed = true }

    /** What Observer sent back for a request. */
    sealed interface Answer {
        class Link(val invite: Invite) : Answer

        class Refused(val message: String) : Answer
    }

    /** Settles [uuid]'s waiting request with [answer]; false if nothing was waiting. */
    fun answer(uuid: UUID, answer: Answer): Boolean {
        if (pending.remove(uuid) == null) return false
        if (answer is Answer.Link) invites[uuid] = answer.invite
        return true
    }

    /** Whether [url] looks like a Discord invite; nothing else is ever shown to a player as a link. */
    fun isInviteUrl(url: String): Boolean =
        INVITE_PREFIXES.any { url.startsWith(it) && url.length > it.length } && url.none { it.isWhitespace() }

    /** The message that tells a player what Observer answered. */
    fun messageFor(answer: Answer): Component = when (answer) {
        is Answer.Link -> inviteMessage(answer.invite, again = false)
        is Answer.Refused -> Paint.error(answer.message)
    }

    /** Sends [answer] to [uuid] if they are still online. */
    fun deliver(server: MinecraftServer, uuid: UUID, answer: Answer) {
        server.playerList.getPlayer(uuid)?.sendSystemMessage(messageFor(answer))
    }

    /** Requests nobody answered in time, removed from the queue. */
    fun expireStale(now: Long): List<Request> {
        invites.values.removeIf { it.expiresAt <= now }
        val stale = pending.values.filter { now - it.at > ANSWER_TIMEOUT_MILLIS }
        stale.forEach { pending.remove(it.uuid, it) }
        return stale
    }

    private fun onTick(server: MinecraftServer) {
        if (server.tickCount % 20 != 0) return
        for (request in expireStale(System.currentTimeMillis())) {
            val player: ServerPlayer = server.playerList.getPlayer(request.uuid) ?: continue
            player.sendSystemMessage(
                Paint.error("Discord is not responding right now. Please try /discord again in a moment."),
            )
        }
    }

    private fun inviteMessage(invite: Invite, again: Boolean): Component {
        val minutes = maxOf(1L, (invite.expiresAt - System.currentTimeMillis() + 59_999L) / 60_000L)
        return Paint.success(
            if (again) "Your Discord invite is still valid: " else "Your Discord invite is ready: ",
            Paint.aqua.underline.opensUrl(invite.url).hover(Paint.gray("Opens ${invite.url}"))(invite.url),
            Paint.gray(
                "\nIt works once and expires in $minutes ${if (minutes == 1L) "minute" else "minutes"}. " +
                    "Joining gives you the Traveler role and sets your nickname to your Minecraft name.",
            ),
        )
    }
}
