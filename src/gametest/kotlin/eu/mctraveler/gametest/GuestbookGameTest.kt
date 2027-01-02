package eu.mctraveler.gametest

import eu.mctraveler.MCTraveler
import eu.mctraveler.command.parseDispatcher
import net.minecraft.commands.ParseContext
import eu.mctraveler.guestbook.GuestbookFeature
import eu.mctraveler.guestbook.GuestbookMenu
import eu.mctraveler.guestbook.GuestbookPages
import eu.mctraveler.region.Region
import eu.mctraveler.region.RegionWorlds
import eu.mctraveler.region.RegionsFeature
import java.util.Optional
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.nbt.StringTag
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextColor
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.LecternMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.CraftingInput
import net.minecraft.world.item.crafting.RecipeType
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.level.block.entity.LecternBlockEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3

/** Guestbooks: making them with the Selector, signing, breaking and putting back. */
class GuestbookGameTest {

    private val first = BlockPos(1, 2, 1)
    private val second = BlockPos(3, 2, 3)

    @GameTest
    fun aGuestbookIsMadeSignedBrokenAndPutBack(helper: GameTestHelper) {
        val level = helper.level
        val staff = MessageCapturingPlayer.join(helper, "GbStaff")
        val member = MessageCapturingPlayer.join(helper, "GbMember")
        val visitor = MessageCapturingPlayer.join(helper, "GbVisitor")
        val service = RegionsFeature.requireService()
        val corner = helper.absolutePos(BlockPos(0, 1, 0))
        val region = Region(
            "Guest House", RegionWorlds.legacyName(level.dimension()),
            corner.x, corner.z, corner.x + 4, corner.z + 4,
        )
        try {
            service.add(region, null)
            region.members.add(member.uuid)
            staff.makeAdmin()
            helper.setBlock(first, Blocks.LECTERN)
            helper.setBlock(second, Blocks.LECTERN)
            val pos = helper.absolutePos(first)
            listOf(staff, member, visitor).forEach { it.standAt(helper, 2.0, 2.0, 2.0) }

            // Making one: staff only, one to a region.
            use(visitor, helper, first, GuestbookFeature.selector(false))
            helper.assertTrue(GuestbookFeature.guestbookAt(level, pos) == null, "a visitor made a guestbook")
            val selector = GuestbookFeature.selector(false)
            use(staff, helper, first, selector)
            val book = checkNotNull(GuestbookFeature.guestbookAt(level, pos)) { "no guestbook was made" }
            helper.assertTrue(selector.isEmpty, "the Selector was not used up")
            helper.assertTrue(lectern(helper, first).book.`is`(Items.WRITABLE_BOOK), "the lectern has no book and quill")
            use(staff, helper, second, GuestbookFeature.selector(false))
            helper.assertTrue(
                GuestbookFeature.guestbookAt(level, helper.absolutePos(second)) == null,
                "a region took a second guestbook",
            )

            // Reading and signing, once each.
            use(visitor, helper, first, ItemStack.EMPTY)
            val menu = visitor.containerMenu as GuestbookMenu
            helper.assertTrue(menu.page == 0, "the book did not open on page 1")
            helper.assertTrue(pages(menu.book).size == 2, "an empty guestbook has ${pages(menu.book).size} pages")
            helper.assertTrue("Guest House" in pages(menu.book)[0].string, "the region name is not on the title page")
            val sign = checkNotNull(click(pages(menu.book)[1], GuestbookPages.SIGN_ACTION)) { "no sign button" }
            visitor.connection.handleCustomClickAction(
                ServerboundCustomClickActionPacket(sign.id(), sign.payload()),
            )
            visitor.connection.handleCustomClickAction(
                ServerboundCustomClickActionPacket(sign.id(), sign.payload()),
            )
            helper.assertTrue(book.signatures.map { it.player } == listOf(visitor.uuid), "signed ${book.signatures.size} times")
            helper.assertTrue("GbVisitor" in pages(menu.book)[1].string, "the open book did not gain the signature")
            helper.assertTrue(click(pages(menu.book)[1], GuestbookPages.SIGN_ACTION) == null, "a signer may sign again")

            // Nothing can be taken out of the open book.
            helper.assertFalse(menu.clickMenuButton(visitor, LecternMenu.BUTTON_TAKE_BOOK), "the book was taken")
            menu.clicked(0, 0, ContainerInput.PICKUP, visitor)
            helper.assertTrue(menu.carried.isEmpty && !menu.book.isEmpty, "the book came out of its slot")

            // A rename shows the next time it is opened.
            region.title = "Inn"
            use(member, helper, first, ItemStack.EMPTY)
            helper.assertTrue("Inn" in pages((member.containerMenu as GuestbookMenu).book)[0].string, "old region name")

            // Breaking: members only, and only after saying yes.
            visitor.gameMode.destroyBlock(pos)
            helper.assertTrue(visitor.messages.none { click(it, breakAction) != null }, "a visitor was asked")
            helper.assertTrue(level.getBlockState(pos).block is LecternBlock, "a visitor broke it")
            member.gameMode.destroyBlock(pos)
            helper.assertTrue(level.getBlockState(pos).block is LecternBlock, "broken without asking")
            val yes = checkNotNull(click(member.messages.last(), breakAction)) { "no question" }
            member.connection.handleCustomClickAction(ServerboundCustomClickActionPacket(yes.id(), yes.payload()))
            helper.assertTrue(level.getBlockState(pos).isAir, "saying yes did not break it")
            val dropped = level.getEntitiesOfClass(ItemEntity::class.java, AABB(pos).inflate(2.0))
                .map { it.item }.single { it.`is`(Items.WRITTEN_BOOK) }
            val content = dropped.get(DataComponents.WRITTEN_BOOK_CONTENT)!!
            helper.assertTrue(content.author() == "§aInn", "signed by ${content.author()}")
            helper.assertTrue(content.generation() == 0, "the book reads as a copy")
            helper.assertTrue(dropped.hasFoil(), "the book has no glint")
            val cloning = CraftingInput.of(2, 1, listOf(dropped.copy(), ItemStack(Items.WRITABLE_BOOK)))
            helper.assertTrue(
                level.server.recipeManager.getRecipeFor(RecipeType.CRAFTING, cloning, level).isEmpty,
                "the guestbook can be copied",
            )
            val signed = Regex("""\d{2} [A-Z][a-z]{2} \d{4}""")
            helper.assertTrue(signed.containsMatchIn(pages(dropped)[1].string), "the date reads wrong")
            helper.assertTrue(
                colourOf(pages(dropped)[1], "GbVisitor") == TextColor.fromLegacyFormat(ChatFormatting.DARK_GREEN),
                "a Traveler is not in dark green",
            )
            helper.assertTrue(click(pages(dropped)[1], GuestbookPages.SIGN_ACTION) == null, "a dropped book can be signed")

            // Putting it back: vanilla puts the book on the lectern, the Selector brings it to life.
            val back = helper.absolutePos(second)
            lectern(helper, second).book = dropped.copy()
            LecternBlock.resetBookState(null, level, back, level.getBlockState(back), true)
            use(staff, helper, second, GuestbookFeature.selector(false))
            val restored = checkNotNull(GuestbookFeature.guestbookAt(level, back)) { "not restored" }
            helper.assertTrue(restored.id == book.id, "a different guestbook came back")
            helper.assertTrue(restored.signatures.size == 1, "the signatures were lost")

            // Only a permanent ban takes a signature out.
            val punishments = MCTraveler.persistence!!.punishments
            staff.runCommand("ban GbVisitor 1d test")
            helper.assertTrue(restored.signatures.size == 1, "a temporary ban erased the signature")
            punishments.lift(eu.mctraveler.moderation.PunishmentType.BAN, visitor.uuid, "test")
            staff.runCommand("ban GbVisitor test")
            helper.assertTrue(restored.signatures.isEmpty(), "a permanent ban left the signature")
            punishments.lift(eu.mctraveler.moderation.PunishmentType.BAN, visitor.uuid, "test")
            helper.succeed()
        } finally {
            helper.setBlock(first, Blocks.AIR)
            helper.setBlock(second, Blocks.AIR)
            service.remove(region)
            listOf(staff, member, visitor).forEach { it.leave() }
        }
    }

    @GameTest
    fun onlyOneSpawnGuestbookExistsAndNoBlastMovesIt(helper: GameTestHelper) {
        val level = helper.level
        val staff = MessageCapturingPlayer.join(helper, "GbSpawn")
        try {
            staff.makeAdmin()
            staff.standAt(helper, 2.0, 2.0, 2.0)
            helper.setBlock(first, Blocks.LECTERN)
            helper.setBlock(second, Blocks.LECTERN)
            val pos = helper.absolutePos(first)

            use(staff, helper, first, GuestbookFeature.selector(false))
            helper.assertTrue(GuestbookFeature.guestbookAt(level, pos) == null, "a guestbook outside any region")
            use(staff, helper, first, GuestbookFeature.selector(true))
            helper.assertTrue(GuestbookFeature.guestbookAt(level, pos)?.spawn == true, "no spawn guestbook")
            use(staff, helper, second, GuestbookFeature.selector(true))
            helper.assertTrue(
                GuestbookFeature.guestbookAt(level, helper.absolutePos(second)) == null,
                "a second spawn guestbook",
            )
            val spawnNode = level.server.commands.parseDispatcher.root.getChild("guestbook").getChild("new").getChild("-spawn")
            helper.assertFalse(spawnNode.requirement.test(ParseContext.of(staff.createCommandSourceStack())), "-spawn is still offered")

            val centre = Vec3.atCenterOf(pos)
            level.explode(null, centre.x + 1, centre.y, centre.z, 4.0f, Level.ExplosionInteraction.TNT)
            helper.assertTrue(level.getBlockState(pos).block is LecternBlock, "TNT took the guestbook")

            // Gone some other way: the next /guestbook new lets it go.
            helper.setBlock(first, Blocks.AIR)
            staff.runCommand("guestbook new")
            helper.assertTrue(spawnNode.requirement.test(ParseContext.of(staff.createCommandSourceStack())), "-spawn did not come back")
            helper.succeed()
        } finally {
            helper.setBlock(first, Blocks.AIR)
            helper.setBlock(second, Blocks.AIR)
            staff.leave()
        }
    }

    private val breakAction = net.minecraft.resources.Identifier.fromNamespaceAndPath("mctraveler", "guestbook_break")

    /** Right-clicks the block at the structure position with [stack], as the packet would. */
    private fun use(player: MessageCapturingPlayer, helper: GameTestHelper, at: BlockPos, stack: ItemStack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack)
        val pos = helper.absolutePos(at)
        player.gameMode.useItemOn(
            player, helper.level, player.mainHandItem, InteractionHand.MAIN_HAND,
            BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false),
        )
    }

    private fun lectern(helper: GameTestHelper, at: BlockPos) =
        helper.level.getBlockEntity(helper.absolutePos(at)) as LecternBlockEntity

    private fun pages(book: ItemStack): List<Component> =
        book.get(DataComponents.WRITTEN_BOOK_CONTENT)!!.getPages(false)

    private fun colourOf(text: Component, shown: String): TextColor? =
        if (text.siblings.isEmpty() && text.string == shown) {
            text.style.color
        } else {
            text.siblings.firstNotNullOfOrNull { colourOf(it, shown) }
        }

    private fun click(text: Component, action: net.minecraft.resources.Identifier): ClickEvent.Custom? {
        val own = text.style.clickEvent as? ClickEvent.Custom
        if (own?.id() == action) return own
        return text.siblings.firstNotNullOfOrNull { click(it, action) }
    }
}
