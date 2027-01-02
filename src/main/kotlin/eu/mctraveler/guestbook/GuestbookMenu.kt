package eu.mctraveler.guestbook

import java.util.UUID
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.LecternMenu
import net.minecraft.world.inventory.SimpleContainerData
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level

/**
 * One reader's copy of a guestbook in the lectern screen. It is their own, so their page turns
 * move nobody else's, and nothing in it can be taken.
 */
class GuestbookMenu(
    containerId: Int,
    private val shown: SimpleContainer,
    val guestbook: UUID,
    private val dimension: ResourceKey<Level>,
    private val pos: BlockPos,
) : LecternMenu(containerId, shown, SimpleContainerData(1)) {

    fun show(book: ItemStack) {
        shown.setItem(0, book)
        broadcastChanges()
    }

    override fun clickMenuButton(player: Player, id: Int): Boolean =
        id != BUTTON_TAKE_BOOK && super.clickMenuButton(player, id)

    override fun clicked(slotIndex: Int, buttonNum: Int, containerInput: ContainerInput, player: Player) = Unit

    override fun stillValid(player: Player): Boolean =
        player.level().dimension() == dimension &&
            player.blockPosition().distSqr(pos) <= REACH * REACH &&
            GuestbookFeature.guestbookAt(player.level(), pos)?.id == guestbook

    private companion object {
        const val REACH = 8.0
    }
}
