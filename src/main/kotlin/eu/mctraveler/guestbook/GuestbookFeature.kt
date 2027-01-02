package eu.mctraveler.guestbook

import com.mojang.brigadier.Command
import eu.mctraveler.MCTraveler
import eu.mctraveler.admin.StaffAccess
import eu.mctraveler.command.Audience
import eu.mctraveler.command.playerGate
import eu.mctraveler.moderation.PunishmentType
import eu.mctraveler.passport.PassportMenu
import eu.mctraveler.rank.Rank
import eu.mctraveler.rank.RankFeature
import eu.mctraveler.region.Region
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Lang
import eu.mctraveler.text.Paint
import java.util.UUID
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.commands.Commands
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.ClickEvent
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.Filterable
import net.minecraft.util.Prediction
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.SimpleContainer
import net.minecraft.world.SimpleMenuProvider
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.component.WrittenBookContent
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.level.block.entity.LecternBlockEntity
import java.util.Optional
import net.minecraft.nbt.StringTag

/**
 * Guestbooks: a lectern whose book the server writes, that each player may sign once.
 *
 * The lectern holds a book and quill for show. Right-clicking it opens a written book built for the
 * reader, since only a written book can carry buttons.
 */
object GuestbookFeature {
    private const val SELECTOR_TAG = "mctraveler:guestbook_selector"
    private const val BOOK_TAG = "mctraveler:guestbook"

    /** A dropped guestbook reads as the original; [isGuestbook] is what keeps it from being copied. */
    private const val ORIGINAL = 0

    private val BREAK_ACTION = Identifier.fromNamespaceAndPath("mctraveler", "guestbook_break")
    private val KEEP_ACTION = Identifier.fromNamespaceAndPath("mctraveler", "guestbook_keep")

    private class Question(val token: String, val level: Level, val pos: BlockPos)

    private val questions = HashMap<UUID, Question>()

    /** Before the region rules, which would otherwise answer a click on a lectern first. */
    fun register() {
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            if (player !is ServerPlayer || level.isClientSide) {
                InteractionResult.PASS
            } else {
                useBlock(player, level, hand, hit.blockPos)
            }
        }
        PlayerBlockBreakEvents.BEFORE.register { level, player, pos, _, _ ->
            if (player !is ServerPlayer || guestbookAt(level, pos) == null) {
                true
            } else {
                askBeforeBreaking(player, level, pos)
                false
            }
        }
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            dispatcher.register(
                Commands.literal("guestbook").requires(Audience.STAFF.gate)
                    .executes { context ->
                        context.source.sendSystemMessage(text(GuestbookWording.USAGE))
                        Command.SINGLE_SUCCESS
                    }
                    .then(
                        Commands.literal("new")
                            .executes { context -> give(context.source.playerOrException, spawn = false) }
                            .then(
                                Commands.literal("-spawn")
                                    .requires(playerGate { !spawnExists() })
                                    .executes { context -> give(context.source.playerOrException, spawn = true) },
                            ),
                    ),
            )
        }
    }

    fun guestbookAt(level: Level, pos: BlockPos): Guestbook? =
        store()?.at(dimensionOf(level), pos.x, pos.y, pos.z)
            ?.takeIf { level.getBlockState(pos).block is LecternBlock }

    /** Region members, and staff in admin mode, may break a guestbook's lectern once they agree. */
    fun mayBreak(player: ServerPlayer, level: Level, pos: BlockPos): Boolean =
        StaffAccess.isActive(player) || RegionsFeature.regionAt(level, pos)?.members?.contains(player.uuid) == true

    /** Whether [stack] is a guestbook's own book. */
    @JvmStatic
    fun isGuestbook(stack: ItemStack): Boolean = guestbookId(stack) != null

    /** A permanent ban takes the player out of every guestbook. */
    fun erase(player: UUID) {
        store()?.erase(player)
    }

    /** A Selector, which makes the next lectern it is used on a guestbook. */
    fun selector(spawn: Boolean): ItemStack = ItemStack(Items.COMPASS).apply {
        set(DataComponents.CUSTOM_NAME, text(GuestbookWording.SELECTOR).withStyle { it.withItalic(false) })
        set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().also { it.putBoolean(SELECTOR_TAG, spawn) }))
    }

    /** A button in a guestbook or in the break warning. */
    @JvmStatic
    fun clicked(player: ServerPlayer, action: Identifier, payload: Optional<Tag>) {
        val value = payload.orElse(null)?.asString()?.orElse(null) ?: return
        when (action) {
            GuestbookPages.SIGN_ACTION -> sign(player, value)
            GuestbookPages.PASSPORT_ACTION ->
                runCatching { UUID.fromString(value) }.getOrNull()?.let { PassportMenu.open(player, it) }
            BREAK_ACTION -> breakLectern(player, value)
            KEEP_ACTION -> if (questions[player.uuid]?.token == value) {
                questions.remove(player.uuid)
                player.sendSystemMessage(text(GuestbookWording.KEPT))
            }
        }
    }

    private fun give(player: ServerPlayer, spawn: Boolean): Int {
        prune(player.level().server)
        if (spawn && spawnExists()) {
            player.sendSystemMessage(text(GuestbookWording.SPAWN_EXISTS))
            return 0
        }
        val selector = selector(spawn)
        if (!player.inventory.add(selector)) player.drop(selector, false, Prediction.SERVER_ONLY)
        player.sendSystemMessage(text(GuestbookWording.GIVEN))
        return Command.SINGLE_SUCCESS
    }

    private fun useBlock(player: ServerPlayer, level: Level, hand: InteractionHand, pos: BlockPos): InteractionResult {
        if (level.getBlockState(pos).block !is LecternBlock) return InteractionResult.PASS
        val held = player.getItemInHand(hand)
        val spawn = held.get(DataComponents.CUSTOM_DATA)?.copyTag()
            ?.takeIf { held.`is`(Items.COMPASS) }?.getBoolean(SELECTOR_TAG)?.orElse(null)
        if (spawn != null) {
            select(player, level, pos, held, spawn)
            return InteractionResult.SUCCESS_SERVER
        }
        val book = guestbookAt(level, pos) ?: return InteractionResult.PASS
        // Sneaking with something in hand places it against the lectern, as it would anywhere.
        if (player.isSecondaryUseActive && !held.isEmpty) return InteractionResult.PASS
        if (hand == InteractionHand.MAIN_HAND) open(player, book, level, pos)
        return InteractionResult.SUCCESS_SERVER
    }

    private fun select(player: ServerPlayer, level: Level, pos: BlockPos, selector: ItemStack, spawnSelector: Boolean) {
        fun refuse(wording: String) = player.sendSystemMessage(text(wording))
        if (!StaffAccess.isActive(player)) return refuse(GuestbookWording.NOT_STAFF)
        val store = store() ?: return
        prune(level.server ?: return)
        if (guestbookAt(level, pos) != null) return refuse(GuestbookWording.ALREADY)
        val lectern = level.getBlockEntity(pos) as? LecternBlockEntity ?: return

        // A guestbook's own book on a lectern is put back; any other book is in the way.
        val dropped = guestbookId(lectern.book)?.let(store::byId)
        if (lectern.hasBook() && dropped == null) return refuse(GuestbookWording.HAS_BOOK)
        if (dropped?.placed == true) return refuse(GuestbookWording.IN_USE)
        val spawn = dropped?.spawn ?: spawnSelector
        if (spawn && spawnExists()) return refuse(GuestbookWording.SPAWN_EXISTS)
        val region = RegionsFeature.regionAt(level, pos)
        if (region == null && !spawn) return refuse(GuestbookWording.NO_REGION)
        if (region != null && occupied(level.server!!, region)) return refuse(GuestbookWording.REGION_TAKEN)

        val book = dropped
            ?: Guestbook(UUID.randomUUID(), spawn, dimensionOf(level), pos.x, pos.y, pos.z, false, null)
        book.dimension = dimensionOf(level)
        book.x = pos.x
        book.y = pos.y
        book.z = pos.z
        book.placed = true
        book.regionName = region?.title ?: book.regionName
        lectern.book = tagged(ItemStack(Items.WRITABLE_BOOK), book.id)
        LecternBlock.resetBookState(null, level, pos, level.getBlockState(pos), true)
        store.add(book)
        selector.shrink(1)
        refreshCommands(level.server!!)
        player.sendSystemMessage(
            text(if (dropped == null) GuestbookWording.CREATED else GuestbookWording.RESTORED),
        )
    }

    private fun open(player: ServerPlayer, book: Guestbook, level: Level, pos: BlockPos) {
        val shown = SimpleContainer(1)
        shown.setItem(0, render(player, book, level, pos))
        player.openMenu(
            SimpleMenuProvider(
                { id, _, _ -> GuestbookMenu(id, shown, book.id, level.dimension(), pos.immutable()) },
                text(GuestbookWording.BOOK_NAME),
            ),
        )
    }

    /** The written book as it reads now: to [reader] with a sign button, or to nobody without one. */
    fun render(reader: ServerPlayer?, book: Guestbook, level: Level, pos: BlockPos): ItemStack {
        val persistence = MCTraveler.persistence
        val store = store()
        RegionsFeature.regionAt(level, pos)?.title?.let {
            if (it != book.regionName) {
                book.regionName = it
                store?.save()
            }
        }
        book.signatures.map { it.player }
            .filter { persistence?.punishments?.activeBan(it)?.let { ban -> ban.type == PunishmentType.BAN && ban.expiresAt == null } == true }
            .forEach { store?.erase(it) }
        val guests = book.signatures.map { signature ->
            val name = persistence?.names?.usernameFor(signature.player) ?: signature.player.toString().take(8)
            Guest(signature.player.toString(), bookColour(signature.player)(name), name, signature.signedAt)
        }
        val maySign = reader != null && book.signatures.none { it.player == reader.uuid }
        val pages = GuestbookPages.pages(
            title = if (book.spawn) null else book.regionName.orEmpty(),
            guests = guests,
            signId = book.id.toString().takeIf { maySign },
        )
        val content = WrittenBookContent(
            Filterable.passThrough(GuestbookWording.BOOK_TITLE),
            GuestbookWording.AUTHOR.replace('%', '§')
                .replace("{region}", book.regionName ?: GuestbookWording.NO_REGION_AUTHOR),
            ORIGINAL,
            pages.map { Filterable.passThrough(it) },
            true,
        )
        return tagged(ItemStack(Items.WRITTEN_BOOK), book.id).apply {
            set(DataComponents.WRITTEN_BOOK_CONTENT, content)
            set(DataComponents.CUSTOM_NAME, text(GuestbookWording.BOOK_NAME).withStyle { it.withItalic(false) })
            set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        }
    }

    /** The rank colour, but with dark green for green, which is hard to read on a white page. */
    private fun bookColour(player: UUID): Paint = when {
        RankFeature.isDonator(player) -> RankFeature.DONATOR_COLOR
        RankFeature.rankOf(player) == Rank.NEWBIE -> Rank.NEWBIE.chatColor
        else -> Paint.darkGreen
    }

    private fun sign(player: ServerPlayer, id: String) {
        // Only from the open book, so nobody signs a guestbook they are not reading.
        val menu = player.containerMenu as? GuestbookMenu ?: return
        if (menu.guestbook.toString() != id || !menu.stillValid(player)) return
        val store = store() ?: return
        val book = store.byId(menu.guestbook) ?: return
        if (book.signatures.any { it.player == player.uuid }) return
        book.signatures += Signature(player.uuid, System.currentTimeMillis())
        store.save()
        menu.show(render(player, book, player.level(), BlockPos(book.x, book.y, book.z)))
    }

    private fun askBeforeBreaking(player: ServerPlayer, level: Level, pos: BlockPos) {
        if (!mayBreak(player, level, pos)) {
            player.sendSystemMessage(text(GuestbookWording.CANNOT_BREAK))
            return
        }
        val token = UUID.randomUUID().toString()
        questions[player.uuid] = Question(token, level, pos.immutable())
        fun button(wording: String, action: Identifier) = text(wording).withStyle {
            it.withClickEvent(ClickEvent.Custom(action, Optional.of(StringTag.valueOf(token))))
        }
        player.sendSystemMessage(
            Lang.render(
                GuestbookWording.BREAK_WARNING,
                mapOf(
                    "yes" to button(GuestbookWording.YES, BREAK_ACTION),
                    "no" to button(GuestbookWording.NO, KEEP_ACTION),
                ),
            ),
        )
    }

    private fun breakLectern(player: ServerPlayer, token: String) {
        val question = questions[player.uuid]?.takeIf { it.token == token }
        val book = question?.let { guestbookAt(it.level, it.pos) }
        if (question == null || book == null || player.level() != question.level ||
            !mayBreak(player, question.level, question.pos)
        ) {
            player.sendSystemMessage(text(GuestbookWording.EXPIRED))
            return
        }
        questions.remove(player.uuid)
        val level = question.level
        val lectern = level.getBlockEntity(question.pos) as? LecternBlockEntity ?: return
        // The lectern drops whatever it holds, so hand it the book as it reads now.
        lectern.book = render(null, book, level, question.pos)
        book.placed = false
        store()?.save()
        level.destroyBlock(question.pos, true, player)
        refreshCommands(player.level().server)
    }

    /** Lets go of guestbooks whose lectern went some other way, such as a `/setblock`. */
    private fun prune(server: MinecraftServer) {
        val store = store() ?: return
        var changed = false
        for (book in store.all().filter { it.placed }) {
            val level = server.allLevels.firstOrNull { dimensionOf(it) == book.dimension } ?: continue
            val lectern = level.getBlockEntity(BlockPos(book.x, book.y, book.z)) as? LecternBlockEntity
            if (lectern == null || guestbookId(lectern.book) != book.id) {
                book.placed = false
                changed = true
            }
        }
        if (changed) {
            store.save()
            refreshCommands(server)
        }
    }

    private fun occupied(server: MinecraftServer, region: Region): Boolean =
        store()?.all().orEmpty().any { book ->
            book.placed && server.allLevels.firstOrNull { dimensionOf(it) == book.dimension }
                ?.let { RegionsFeature.regionAt(it, BlockPos(book.x, book.y, book.z)) } === region
        }

    private fun spawnExists(): Boolean = store()?.all().orEmpty().any { it.spawn && it.placed }

    /** What `/guestbook new` offers depends on whether there is a spawn guestbook. */
    private fun refreshCommands(server: MinecraftServer) {
        server.playerList.players.forEach(RankFeature::resyncCommands)
    }

    private fun tagged(stack: ItemStack, id: UUID): ItemStack = stack.apply {
        set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().also { it.putString(BOOK_TAG, id.toString()) }))
    }

    private fun guestbookId(stack: ItemStack): UUID? =
        stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getString(BOOK_TAG)?.orElse(null)
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun text(template: String) = Lang.render(template, emptyMap())

    private fun dimensionOf(level: Level): String = level.dimension().identifier().toString()

    private fun store(): GuestbookStore? = MCTraveler.persistence?.guestbooks
}
