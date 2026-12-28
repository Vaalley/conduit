package eu.mctraveler.crystal

import eu.mctraveler.text.Paint
import eu.mctraveler.passport.PassportFeature
import eu.mctraveler.worlds.Landing
import eu.mctraveler.worlds.TeleportCountdown
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import eu.mctraveler.command.playerGate
import eu.mctraveler.command.suggestsOnServer
import java.util.UUID
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.StringArgument
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.MutableComponent
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer

/**
 * Teleport requests between players (spec User Stories 34-35; Nucleus's
 * `teleportationRequests` and `TeleportationCrystalListener.onCommand`).
 *
 * Clicking a head in the crystal's player menu asks someone to let you come to
 * them. They accept by clicking the message, and the requester spends a point
 * of energy when the teleport happens,
 * which runs [ACCEPT_COMMAND]. That command is registered, but only visible
 * to a player with a request open to them, so it neither clutters tab
 * completion nor makes the client stop to confirm an unknown command.
 *
 * The energy is spent on *arriving*, not on asking.
 */
object CrystalRequests {

    /**
     * How long a request stands. Nucleus used five wall-clock minutes; this is
     * the same span in server ticks, per the house all-timing-is-ticks rule
     * (spec deviation 4).
     */
    const val TIMEOUT_TICKS = 6000

    /** The command that accepts a request. */
    const val ACCEPT_COMMAND = "tpaccept"

    /** Who a player asked, and when. */
    private class Request(
        val target: UUID,
        val targetName: String,
        var createdAtTick: Int,
    )

    /** Outstanding requests, keyed by the player who asked. One each, as in Nucleus. */
    private val requests = HashMap<UUID, Request>()

    /**
     * [requester] clicked [head] (spec story 34). A target who has left in the
     * meantime costs nothing. The requester's energy is checked and spent only
     * if the target accepts while the request is still valid.
     */
    fun send(requester: ServerPlayer, head: CrystalMenu.Head) {
        val server = requester.level().server
        val target = server.playerList.getPlayer(head.uuid)
        if (target == null) {
            requester.sendSystemMessage(notOnline(head.name))
            return
        }
        val previous = requests.put(requester.uuid, Request(target.uuid, target.gameProfile.name, server.tickCount))
        // /tpaccept shows up for the target now, and goes from anyone this replaced.
        refreshCommands(server, target.uuid)
        if (previous != null && previous.target != target.uuid) refreshCommands(server, previous.target)
        target.sendSystemMessage(Paint.info(invitation(requester.gameProfile.name)))
        requester.sendSystemMessage(
            Paint.success("Request sent to ", Paint.green(head.name)),
        )
    }

    /**
     * The whole clickable line the target sees. The click event sits on the
     * root, so anywhere on the line accepts — Nucleus set it on its builder,
     * which had the same effect.
     */
    private fun invitation(requesterName: String): MutableComponent =
        Paint(
            Paint.aqua(requesterName),
            " wants to teleport to you. Click ",
            Paint.aqua("here"),
            " to accept",
        ).withStyle { style ->
            style.withClickEvent(ClickEvent.RunCommand("/$ACCEPT_COMMAND $requesterName"))
        }

    /**
     * Registers `/tpaccept [player]`. It is a real command, so the client knows
     * it and runs the invitation's click straight away instead of asking the
     * player to confirm an unknown command — but it is only *visible* (and
     * runnable) for a player with a request open to them, which is why the tree
     * is re-sent whenever that changes ([refreshCommands]).
     */
    fun registerCommand(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal(ACCEPT_COMMAND)
                .requires(playerGate { hasOpenRequest(it.uuid) })
                .executes { ctx ->
                    ctx.source.player?.let { acceptAll(it) }
                    1
                }
                .then(
                    Commands.argument("player", StringArgument.word())
                        .suggestsOnServer { ctx, builder ->
                            val me = ctx.source.player?.uuid
                            SuggestionContext.suggest(
                                requests.entries.filter { it.value.target == me }
                                    .mapNotNull { ctx.source.server.playerList.getPlayer(it.key)?.gameProfile?.name },
                                builder,
                            )
                        }
                        .executes { ctx ->
                            ctx.source.player?.let { accept(it, StringArgumentType.getString(ctx, "player")) }
                            1
                        },
                ),
        )
    }

    /** Whether anyone has asked to teleport to [uuid] and not yet been answered. */
    fun hasOpenRequest(uuid: UUID): Boolean = requests.values.any { it.target == uuid }

    /** Re-sends [uuid]'s command tree, so `/tpaccept` appears or disappears for them. */
    private fun refreshCommands(server: MinecraftServer, uuid: UUID) {
        val player = server.playerList.getPlayer(uuid) ?: return
        server.commands.sendCommands(player)
    }

    /**
     * `/tpaccept` with no name: accepts every request open to [acceptor] (spec
     * story 35), each validated on its own.
     */
    @JvmStatic
    fun acceptAll(acceptor: ServerPlayer) {
        val server = acceptor.level().server
        val mine = requests.entries.filter { it.value.target == acceptor.uuid }.map { it.key }
        if (mine.isEmpty()) {
            acceptor.sendSystemMessage(Paint.error("No request found"))
            return
        }
        for (requesterUuid in mine) {
            val requester = server.playerList.getPlayer(requesterUuid) ?: continue
            acceptFrom(acceptor, requester)
        }
    }

    /**
     * `/tpaccept <player>`: accepts just that player's request, validating in
     * Nucleus's order. Server thread only.
     */
    @JvmStatic
    fun accept(acceptor: ServerPlayer, requesterName: String) {
        val requester = exactPlayer(acceptor.level().server, requesterName)
        if (requester == null) {
            acceptor.sendSystemMessage(notOnline(requesterName))
            return
        }
        acceptFrom(acceptor, requester)
    }

    private fun acceptFrom(acceptor: ServerPlayer, requester: ServerPlayer) {
        val server = acceptor.level().server
        val request = requests[requester.uuid]
        if (request == null || request.target != acceptor.uuid) {
            acceptor.sendSystemMessage(Paint.error("No request found"))
            return
        }
        // Consumed either way: a request that has timed out is spent by the
        // attempt, exactly as in Nucleus.
        requests.remove(requester.uuid)
        refreshCommands(server, acceptor.uuid)
        if (hasTimedOut(request.createdAtTick, server.tickCount)) {
            acceptor.sendSystemMessage(Paint.error("Request timed out"))
            return
        }
        if (CrystalEnergy.energyOf(requester) <= 0) {
            acceptor.sendSystemMessage(Paint.error("The requester has no energy"))
            requester.sendSystemMessage(Paint.error("You have no energy for this request"))
            return
        }
        acceptor.sendSystemMessage(Paint.success("Request accepted"))
        // The requester arrives where the request was accepted, not wherever the
        // acceptor has wandered to during the countdown.
        val landing = Landing.of(acceptor)
        val acceptorName = acceptor.gameProfile.name
        TeleportCountdown.begin(requester) {
            if (!landing.send(requester)) return@begin
            PassportFeature.recordCrystalTrip(requester)
            CrystalEnergy.modify(requester, -1)
            requester.sendSystemMessage(
                Paint.info(
                    Paint.aqua(acceptorName),
                    " has accepted your request; you used one energy",
                ),
            )
        }
    }

    /**
     * Removes requests older than [TIMEOUT_TICKS], notifying each requester
     * while they are online. Acceptance still checks lazily as a backstop.
     */
    fun sweep(server: MinecraftServer) {
        val now = server.tickCount
        for ((requesterUuid, request) in requests.entries.toList()) {
            if (!hasTimedOut(request.createdAtTick, now)) continue
            requests.remove(requesterUuid)
            refreshCommands(server, request.target)
            server.playerList.getPlayer(requesterUuid)?.sendSystemMessage(
                Paint.info(
                    "Your teleport request to ",
                    Paint.aqua(request.targetName),
                    " timed out",
                ),
            )
        }
    }

    /**
     * Drops everything [uuid] is party to — the request they made, and any
     * request aimed at them.
     *
     * Nucleus dropped only the first, and leaned on a `WeakHashMap` to collect
     * the rest once the player object died. A plain map has no such collector,
     * and a request whose target has gone can never be accepted anyway, so both
     * directions go here.
     */
    fun forget(uuid: UUID, server: MinecraftServer? = null) {
        val own = requests.remove(uuid)
        requests.values.removeIf { it.target == uuid }
        if (server != null && own != null) refreshCommands(server, own.target)
    }

    /** Whether a request made at [createdAtTick] has lapsed by [now]. */
    fun hasTimedOut(createdAtTick: Int, now: Int): Boolean = now - createdAtTick > TIMEOUT_TICKS

    /** Test seam: forget every outstanding request. */
    fun clear() {
        requests.clear()
    }

    /**
     * Test seam: back-dates every outstanding request by [ticks], so a test can
     * reach the timeout without sitting through five minutes of it.
     */
    fun backdate(ticks: Int) {
        for (request in requests.values) request.createdAtTick -= ticks
    }
}
