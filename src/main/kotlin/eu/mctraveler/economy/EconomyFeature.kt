package eu.mctraveler.economy

import eu.mctraveler.command.Audience
import eu.mctraveler.command.suggestsOnServer
import net.minecraft.commands.arguments.StringArgument
import net.minecraft.commands.arguments.IntegerArgument
import net.minecraft.commands.suggestions.SuggestionContext
import com.mojang.authlib.GameProfile
import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import eu.mctraveler.MCTraveler
import eu.mctraveler.region.RegionProtection
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Lang
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.ChatFormatting
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.GameProfileArgument
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.NameAndId
import net.minecraft.world.Container
import net.minecraft.world.SimpleContainer
import net.minecraft.world.SimpleMenuProvider
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.MenuType
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.item.component.ResolvableProfile

/**
 * Economy commands and login payouts. This feature is registered after
 * [eu.mctraveler.rank.RankFeature] so its end-of-tick balance write cannot
 * prevent RankFeature from recognizing a genuinely new player.
 */
object EconomyFeature {
    private val players = SuggestionProvider<CommandSourceStack> { context, builder ->
        SuggestionContext.suggest(
            context.source.server.playerList.players.map { it.gameProfile.name },
            builder,
        )
    }

    private data class PendingJoin(val uuid: UUID, val missingBalance: Boolean)

    private val pendingJoins = ArrayDeque<PendingJoin>()
    private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC)

    fun register() {
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ -> registerCommands(dispatcher) }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ ->
            pendingJoins += PendingJoin(
                handler.player.uuid,
                MCTraveler.persistence?.players?.balance(handler.player.uuid)?.let { false } ?: true,
            )
        }
        ServerTickEvents.END_SERVER_TICK.register(::drainJoins)
        RegionProtection.exemptMenu { it is LeaderboardMenu }
    }

    private fun registerCommands(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("balance")
                .executes { ctx -> reply(ctx) { ownBalance(it) } }
                .then(Commands.literal("top").executes { ctx -> top(ctx.source.playerOrException) })
                .then(
                    Commands.literal("history")
                        .executes { ctx -> history(ctx, null, 1) }
                        .then(
                            Commands.argument("page", IntegerArgument.integer(1))
                                .executes { ctx ->
                                    history(
                                        ctx,
                                        null,
                                        IntegerArgumentType.getInteger(ctx, "page"),
                                    )
                                },
                        )
                        .then(
                            Commands.argument("player", GameProfileArgument.gameProfile())
                                .suggestsOnServer(players)
                                .executes { ctx -> history(ctx, profile(ctx), 1) }
                                .then(
                                    Commands.argument("page", IntegerArgument.integer(1))
                                        .executes { ctx ->
                                            history(
                                                ctx,
                                                profile(ctx),
                                                IntegerArgumentType.getInteger(ctx, "page"),
                                            )
                                        },
                                ),
                        )
                )
                .then(
                    Commands.argument("player", GameProfileArgument.gameProfile())
                        .suggestsOnServer(players)
                        .executes { ctx ->
                            reply(ctx) { sender ->
                                RegionsFeature.fullAdminGate(sender)?.let { return@reply it }
                                val target = profile(ctx) ?: return@reply Lang.error("economy.player-not-found")
                                Lang.balance("economy.other-balance", "player" to target.name(), "amount" to Economy.format(economy().balanceOf(target.id())))
                            }
                        },
                )
                .then(adminMutation("set", 0) { target, value, sender ->
                    economy().set(target, value, Reasons.admin(sender.uuid))
                })
                .then(adminMutation("give", 1) { target, value, sender ->
                    economy().deposit(target, value, Reasons.admin(sender.uuid))
                }),
        )

        dispatcher.register(
            Commands.literal("pay")
                .then(
                    Commands.argument("player", StringArgument.word())
                        .suggestsOnServer(players)
                        .then(
                            Commands.argument("amount", StringArgument.word())
                                .executes { ctx ->
                                    reply(ctx) {
                                        val value = amount(ctx, 1)
                                            ?: return@reply Lang.error("economy.bad-amount")
                                        pay(it, StringArgumentType.getString(ctx, "player"), value)
                                    }
                                },
                        ),
                ),
        )

        dispatcher.register(
            Commands.literal("economy")
                .requires(Audience.ADMIN.gate)
                .then(Commands.literal("stats").executes { ctx -> stats(ctx.source.playerOrException) }),
        )
    }

    private fun adminMutation(
        literal: String,
        minimum: Long,
        mutation: (UUID, Long, ServerPlayer) -> Unit,
    ) = Commands.literal(literal).then(
        Commands.argument("player", GameProfileArgument.gameProfile())
            .suggestsOnServer(players)
            .then(
                Commands.argument("amount", StringArgument.word())
                    .executes { ctx ->
                        reply(ctx) { sender ->
                            val target = profile(ctx) ?: return@reply Lang.error("economy.player-not-found")
                            RegionsFeature.fullAdminGate(sender)?.let { return@reply it }
                            val value = amount(ctx, minimum)
                                ?: return@reply Lang.error("economy.bad-amount")
                            mutation(target.id(), value, sender)
                            if (literal == "set") {
                                Lang.success("economy.set", "player" to target.name(), "amount" to Economy.format(value))
                            } else {
                                Lang.success("economy.given", "player" to target.name(), "amount" to Economy.format(value))
                            }
                        }
                    },
            ),
    )

    /** Public for tests: pays out any join bonus still queued, so a test can set balances afterwards. */
    fun drainJoins(server: MinecraftServer) {
        while (true) {
            val pending = pendingJoins.removeFirstOrNull() ?: break
            val uuid = pending.uuid
            val player = server.playerList.getPlayer(uuid) ?: continue
            val persistence = MCTraveler.persistence ?: continue
            try {
                if (pending.missingBalance || persistence.players.balance(uuid) == null) {
                    persistence.economy.deposit(uuid, Economy.dollars(100), Reasons.JOIN_BONUS)
                }
                val firstJoin = persistence.players.firstJoin(uuid)
                    ?: persistence.passports.get(uuid)?.firstJoin
                    ?: continue
                val now = System.currentTimeMillis()
                val years = Anniversary.years(firstJoin, now)
                val alreadyPaid = persistence.players.anniversaryPaid(uuid) ?: 0
                for (year in Anniversary.due(firstJoin, now, alreadyPaid)) {
                    val payout = Anniversary.payout(year)
                    persistence.economy.deposit(uuid, payout, Reasons.anniversary(year))
                    player.sendSystemMessage(
                        Lang.balance("economy.anniversary", "year" to ordinal(year), "amount" to Economy.format(payout)),
                    )
                }
                if (years > alreadyPaid) persistence.players.setAnniversaryPaid(uuid, years)
            } catch (failure: Exception) {
                MCTraveler.LOGGER.warn("Skipping economy payouts for $uuid because its player record could not be read", failure)
            }
        }
    }

    private fun top(player: ServerPlayer): Int {
        val contents = SimpleContainer(54)
        val entries = economy().top()
        entries.take(45).forEachIndexed { index, (uuid, balance) ->
            contents.setItem(index, head(player, uuid, Lang.text("economy.richest-entry", "rank" to index + 1, "player" to name(uuid, player)), balance))
        }
        val ownRank = entries.indexOfFirst { it.first == player.uuid }
        val own = name(player.uuid, player)
        val title = if (ownRank < 0) {
            Lang.text("economy.richest-unranked", "player" to own)
        } else {
            Lang.text("economy.richest-entry", "rank" to ownRank + 1, "player" to own)
        }
        contents.setItem(49, head(player, player.uuid, title, economy().balanceOf(player.uuid)))
        player.openMenu(
            SimpleMenuProvider(
                { id, inventory, _ -> LeaderboardMenu(id, inventory, contents) },
                Lang.text("economy.richest-title"),
            ),
        )
        return Command.SINGLE_SUCCESS
    }

    private fun history(context: CommandContext<CommandSourceStack>, target: NameAndId?, page: Int): Int {
        val sender = context.source.playerOrException
        val actual = target ?: NameAndId(sender.uuid, sender.gameProfile.name)
        if (actual.id() != sender.uuid) {
            RegionsFeature.fullAdminGate(sender)?.let {
                sender.sendSystemMessage(it)
                return Command.SINGLE_SUCCESS
            }
        }
        val entries = ledger().read(actual.id()).asReversed()
        if (entries.isEmpty()) {
            sender.sendSystemMessage(Lang.balance("economy.no-transactions"))
            return Command.SINGLE_SUCCESS
        }
        val pages = (entries.size + 9) / 10
        val selectedPage = page.coerceAtMost(pages)
        sender.sendSystemMessage(
            Lang.balance("economy.history-header", "player" to name(actual.id(), sender), "page" to selectedPage, "pages" to pages),
        )
        entries.drop((selectedPage - 1) * 10).take(10).forEach { entry ->
            val delta = if (entry.delta >= 0) Lang.text("economy.history-gain", "amount" to Economy.format(entry.delta))
            else Lang.text("economy.history-loss", "amount" to Economy.format(-entry.delta))
            sender.sendSystemMessage(
                Lang.text(
                    "economy.history-line",
                    "date" to dateFormat.format(Instant.ofEpochMilli(entry.at)),
                    "change" to delta,
                    "balance" to Economy.format(entry.balance),
                    "reason" to entry.reason,
                ),
            )
        }
        return Command.SINGLE_SUCCESS
    }

    private fun stats(player: ServerPlayer): Int {
        RegionsFeature.fullAdminGate(player)?.let {
            player.sendSystemMessage(it)
            return Command.SINGLE_SUCCESS
        }
        val stats = EconomyStats.of(ledger().all(), System.currentTimeMillis())
        player.sendSystemMessage(Lang.balance("economy.total-supply", "amount" to Economy.format(economy().top().sumOf { it.second })))
        sendPeriod(player, Lang.plain("economy.all-time"), stats.allTime)
        sendPeriod(player, Lang.plain("economy.last-week"), stats.lastSevenDays)
        return Command.SINGLE_SUCCESS
    }

    private fun sendPeriod(player: ServerPlayer, label: String, period: EconomyPeriod) {
        player.sendSystemMessage(
            Lang.text(
                "economy.period",
                "label" to label,
                "created" to Economy.format(period.created),
                "destroyed" to Economy.format(period.destroyed),
                "net" to Economy.format(period.net),
            ),
        )
        period.byCategory.entries.sortedByDescending { it.value.created + it.value.destroyed }.forEach { (category, values) ->
            player.sendSystemMessage(
                Lang.text(
                    "economy.category",
                    "category" to category,
                    "created" to Economy.format(values.created),
                    "destroyed" to Economy.format(values.destroyed),
                ),
            )
        }
        period.topFaucet?.let { player.sendSystemMessage(Lang.text("economy.top-faucet", "name" to it.first, "amount" to Economy.format(it.second))) }
        period.topSink?.let { player.sendSystemMessage(Lang.text("economy.top-sink", "name" to it.first, "amount" to Economy.format(it.second))) }
        player.sendSystemMessage(Lang.text("economy.volume", "amount" to Economy.format(period.transferVolume)))
    }

    private fun head(viewer: ServerPlayer, uuid: UUID, title: Component, balance: Long): ItemStack {
        val profile = viewer.level().server.playerList.getPlayer(uuid)?.gameProfile
            ?: GameProfile(uuid, name(uuid, viewer))
        return ItemStack(Items.PLAYER_HEAD).apply {
            set(DataComponents.CUSTOM_NAME, Component.empty().withStyle(Style.EMPTY.withItalic(false)).append(title))
            set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile))
            set(
                DataComponents.LORE,
                ItemLore(
                    listOf(
                        Component.empty().withStyle(Style.EMPTY.withItalic(false))
                            .append(Lang.text("economy.richest-balance", "amount" to Economy.format(balance))),
                    ),
                ),
            )
        }
    }

    private fun name(uuid: UUID, viewer: ServerPlayer): String =
        MCTraveler.persistence?.names?.usernameFor(uuid)
            ?: viewer.level().server.playerList.getPlayer(uuid)?.gameProfile?.name
            ?: uuid.toString()

    private fun ownBalance(player: ServerPlayer): Component =
        Lang.balance("economy.own-balance", "amount" to Economy.format(economy().balanceOf(player.uuid)))

    private fun pay(sender: ServerPlayer, targetName: String, amount: Long): Component {
        val target = sender.level().server.playerList.getPlayerByName(targetName)
            ?: return Lang.error("economy.not-online", "player" to targetName)
        if (target.uuid == sender.uuid) return Lang.error("economy.pay-self")
        if (!economy().withdraw(sender.uuid, amount, Reasons.pay(target.uuid))) {
            return Lang.error("economy.not-enough")
        }
        economy().deposit(target.uuid, amount, Reasons.pay(sender.uuid))
        target.sendSystemMessage(Lang.balance("economy.paid-you", "player" to sender.gameProfile.name, "amount" to Economy.format(amount)))
        return Lang.success("economy.paid", "player" to target.gameProfile.name, "amount" to Economy.format(amount))
    }

    private fun profile(context: CommandContext<CommandSourceStack>): NameAndId? =
        runCatching { GameProfileArgument.getGameProfiles(context, "player").firstOrNull() }.getOrNull()

    private fun amount(context: CommandContext<CommandSourceStack>, minimum: Long): Long? =
        Economy.parseAmount(StringArgumentType.getString(context, "amount"), minimum)

    private fun ordinal(year: Int): String =
        when {
            year % 100 in 11..13 -> Lang.plain("economy.ordinal-th", "number" to year)
            year % 10 == 1 -> Lang.plain("economy.ordinal-st", "number" to year)
            year % 10 == 2 -> Lang.plain("economy.ordinal-nd", "number" to year)
            year % 10 == 3 -> Lang.plain("economy.ordinal-rd", "number" to year)
            else -> Lang.plain("economy.ordinal-th", "number" to year)
        }

    private inline fun reply(
        context: CommandContext<CommandSourceStack>,
        handler: (ServerPlayer) -> Component,
    ): Int {
        val player = context.source.playerOrException
        player.sendSystemMessage(handler(player))
        return Command.SINGLE_SUCCESS
    }

    private fun economy(): Economy =
        checkNotNull(MCTraveler.persistence) { "the Economy needs the Persistence service" }.economy

    private fun ledger(): Ledger =
        checkNotNull(MCTraveler.persistence) { "the Economy needs the Persistence service" }.ledger

    class LeaderboardMenu(
        containerId: Int,
        inventory: Inventory,
        private val contents: Container,
    ) : ChestMenu(MenuType.GENERIC_9x6, containerId, inventory, contents, 6) {
        override fun clicked(slot: Int, button: Int, input: ContainerInput, player: Player) = Unit

        override fun quickMoveStack(player: Player, index: Int): ItemStack = ItemStack.EMPTY
    }
}
