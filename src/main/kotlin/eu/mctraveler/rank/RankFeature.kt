package eu.mctraveler.rank

import eu.mctraveler.MCTraveler
import eu.mctraveler.geo.GeoIpFeature
import eu.mctraveler.persistence.PlayerStore
import eu.mctraveler.text.Lang
import eu.mctraveler.text.Paint
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.stats.Stats

/**
 * The rank ladder ([Rank]): a Newbie is welcomed on their first ever join and
 * promoted to Traveler after an hour of play time; Moderator and the Donator extra
 * are granted by staff (`/rank set`, [RankCommands]).
 *
 * A player record that predates this feature (every existing player) has no
 * stored rank at all — [rankOf] reads that as Traveler, never Newbie, so
 * nobody already playing wakes up unable to make a region. Only a genuinely
 * new account (no player record whatsoever — [PlayerStore.hasRecord]) is
 * welcomed and starts a Newbie.
 */
object RankFeature {

    /** An hour of *play* time, not wall clock — [Stats.PLAY_TIME] only advances in-game. */
    const val PROMOTION_TICKS = 60 * 60 * 20L

    /** How often the promotion sweep looks at online Newbies. */
    private const val CHECK_INTERVAL_TICKS = 200L

    private data class PendingWelcome(val uuid: UUID, val country: String?)

    private val pendingWelcomes = ArrayDeque<PendingWelcome>()

    fun register() {
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ ->
            val player = handler.player
            if (!store().hasRecord(player.uuid)) {
                val address = handler.getRemoteAddress() as? InetSocketAddress
                val country = address?.address
                    ?.takeUnless(::isPrivateAddress)
                    ?.let(GeoIpFeature::lookup)
                    ?.name
                pendingWelcomes += PendingWelcome(player.uuid, country)
            }
        }
        ServerTickEvents.END_SERVER_TICK.register(::onEndServerTick)
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            RankCommands.register(dispatcher)
        }
    }

    // -- store-shaped: the behaviour --

    /**
     * [uuid]'s rank. A stored value wins outright; otherwise a brand-new
     * account (no record at all) is a Newbie-in-waiting (the join handler
     * persists it before this is ever asked), and an existing, rank-less
     * record is grandfathered in as a Traveler.
     */
    fun rankOf(store: PlayerStore, uuid: UUID): Rank =
        // A stored "DONATOR" is the old ladder: that player is a Traveler who donates.
        store.rank(uuid)?.let(Rank::parse)
            ?: if (store.hasRecord(uuid)) Rank.TRAVELER else Rank.NEWBIE

    /** Whether [uuid] holds the Donator extra (or still has the old stored `DONATOR` rank). */
    fun isDonator(store: PlayerStore, uuid: UUID): Boolean =
        store.donator(uuid) ?: store.rank(uuid).equals(LEGACY_DONATOR, ignoreCase = true)

    /** The colour of the Donator extra, which wins over the rank colour. */
    val DONATOR_COLOR: Paint get() = Paint.gold

    private const val LEGACY_DONATOR = "DONATOR"

    /** Moves an old stored `DONATOR` rank to its new shape: a Traveler with the extra. */
    private fun migrateLegacy(store: PlayerStore, uuid: UUID) {
        if (store.rank(uuid).equals(LEGACY_DONATOR, ignoreCase = true)) {
            store.setDonator(uuid, true)
            store.setRank(uuid, Rank.TRAVELER.name)
        }
    }

    // -- player-shaped façade --

    fun rankOf(player: ServerPlayer): Rank = rankOf(store(), player.uuid)

    /** [uuid]'s rank whether or not they are online — the stored record is what decides it. */
    fun rankOf(uuid: UUID): Rank = rankOf(store(), uuid)

    /**
     * The rank a player's permissions follow: an operator is at least a Traveler even with
     * admin mode off, so they are never held back as a Newbie.
     */
    fun effectiveRank(player: ServerPlayer): Rank {
        val rank = rankOf(player)
        return if (rank == Rank.NEWBIE && eu.mctraveler.admin.StaffAccess.isOperator(player)) Rank.TRAVELER else rank
    }

    /** Whether [player] holds the Donator extra: the bigger region cap, markdown and locator colour. */
    fun hasDonatorPerks(player: ServerPlayer): Boolean = isDonator(store(), player.uuid)

    /** [uuid] whether or not they are online. */
    fun isDonator(uuid: UUID): Boolean = isDonator(store(), uuid)

    /** The area cap, in blocks, of the regions [player] may make. */
    fun regionCap(player: ServerPlayer): Int =
        if (hasDonatorPerks(player)) Rank.DONATOR_REGION_CAP else Rank.REGION_CAP

    /** Gives or takes the Donator extra, leaving the rank alone. */
    fun setDonator(player: ServerPlayer, donator: Boolean) {
        migrateLegacy(store(), player.uuid)
        store().setDonator(player.uuid, donator)
        resyncCommands(player)
    }

    fun setRank(player: ServerPlayer, rank: Rank) {
        migrateLegacy(store(), player.uuid)
        store().setRank(player.uuid, rank.name)
        resyncCommands(player)
    }

    /**
     * Re-sends [player]'s command tree. What the client offers on `/` is computed
     * from who the player is when the tree is synced, so a rank change has to
     * push a fresh one (vanilla does the same for `/op` and `/deop`).
     */
    fun resyncCommands(player: ServerPlayer) {
        if (player.connection == null) return
        player.level().server.commands.sendCommands(player)
    }

    /**
     * The color a player's name is painted in chat and the tab list. Every
     * display-name build (vanilla's own tab-list refresh loop included) goes
     * through this, so an unreadable player record must never crash it — an
     * unrenderable name would be far worse than a wrong-colored one — hence
     * the fallback [MCTraveler.LOGGER] only warns about.
     */
    fun nameColor(player: ServerPlayer): Paint = try {
        if (hasDonatorPerks(player)) DONATOR_COLOR else rankOf(player).chatColor
    } catch (failure: Exception) {
        MCTraveler.LOGGER.warn("Could not read ${player.gameProfile.name}'s rank; showing the default color", failure)
        Rank.TRAVELER.chatColor
    }

    /** [nameColor] for someone who may be offline. */
    fun nameColor(uuid: UUID): Paint = if (isDonator(uuid)) DONATOR_COLOR else rankOf(uuid).chatColor

    // -- the promotion + welcome loop --

    private fun onEndServerTick(server: MinecraftServer) {
        flushWelcomes(server)
        if (server.tickCount.toLong() % CHECK_INTERVAL_TICKS != 0L) return
        for (player in server.playerList.players) {
            checkPromotion(player)
        }
    }

    private fun flushWelcomes(server: MinecraftServer) {
        while (true) {
            val pending = pendingWelcomes.removeFirstOrNull() ?: return
            val player = server.playerList.getPlayer(pending.uuid) ?: continue
            val store = store()
            // A record may already exist by now (e.g. a race with another
            // login path) — never overwrite it, and never welcome twice.
            if (store.hasRecord(pending.uuid)) continue
            store.setRank(pending.uuid, Rank.NEWBIE.name)
            server.playerList.broadcastSystemMessage(welcomeLine(player.gameProfile.name, pending.country), false)
        }
    }

    private fun checkPromotion(player: ServerPlayer) {
        val store = store()
        if (rankOf(store, player.uuid) != Rank.NEWBIE) return
        if (playTimeTicks(player) < PROMOTION_TICKS) return
        store.setRank(player.uuid, Rank.TRAVELER.name)
        resyncCommands(player)
        player.sendSystemMessage(promotionMessage())
    }

    private fun playTimeTicks(player: ServerPlayer): Int = player.stats.getValue(Stats.CUSTOM, Stats.PLAY_TIME)

    /** `Welcome <name> from <Country> to MCTraveler!` — country omitted when unknown. */
    private fun welcomeLine(name: String, country: String?): Component {
        val from: Any = country?.let { Lang.text("welcome.from", "country" to it) } ?: ""
        return Lang.text("welcome.line", "player" to name, "from" to from)
    }

    /** The Newbie → Traveler promotion message, `/region start` click-to-run. */
    private fun promotionMessage(): Component = Lang.text(
        "rank.promotion",
        "command" to Paint.runs("/region start")(Lang.text("rank.promotion-button")),
    )

    private fun isPrivateAddress(address: InetAddress): Boolean =
        address.isLoopbackAddress ||
            address.isSiteLocalAddress ||
            address.isLinkLocalAddress ||
            address.isAnyLocalAddress

    private fun store(): PlayerStore =
        checkNotNull(MCTraveler.persistence) { "Ranks need the Persistence service" }.players
}
