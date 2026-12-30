package eu.mctraveler.rtp

import eu.mctraveler.admin.StaffAccess
import eu.mctraveler.text.Lang
import eu.mctraveler.text.Paint
import java.util.UUID
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.Level

/**
 * The "Portal selector": an enchanted brush that picks the two corners of a wilderness
 * portal the way a WorldEdit wand does — left click for the first corner, right click for
 * the second — and then asks, in chat, whether to build the portal there.
 *
 * Only staff in admin mode can use one, and only in the overworld or the End.
 */
object PortalSelector {

    private const val TAG = "mctraveler_portal_selector"

    private class Selection(val dimension: ResourceKey<Level>) {
        /** What the chat buttons carry; a new pair of corners gets a new one. */
        var token: String = ""
        var first: BlockPos? = null
        var second: BlockPos? = null
    }

    private val selections = HashMap<UUID, Selection>()

    fun register() {
        AttackBlockCallback.EVENT.register { player, _, hand, pos, _ ->
            if (player is ServerPlayer && hand == InteractionHand.MAIN_HAND && holdsTool(player)) {
                select(player, pos, first = true)
                InteractionResult.FAIL
            } else {
                InteractionResult.PASS
            }
        }
        UseBlockCallback.EVENT.register { player, _, hand, hit ->
            if (player is ServerPlayer && holdsTool(player)) {
                // Both hands fire; answer the main hand and swallow the other so the brush never brushes.
                if (hand == InteractionHand.MAIN_HAND) select(player, hit.blockPos, first = false)
                InteractionResult.SUCCESS_SERVER
            } else {
                InteractionResult.PASS
            }
        }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ -> selections.remove(handler.player.uuid) }
        ServerLifecycleEvents.SERVER_STOPPED.register { selections.clear() }
    }

    /** A fresh Portal selector. */
    fun tool(): ItemStack {
        val stack = ItemStack(Items.BRUSH)
        stack.set(
            DataComponents.CUSTOM_NAME,
            Lang.text("portal.tool-name"),
        )
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().also { it.putBoolean(TAG, true) }))
        return stack
    }

    fun isTool(stack: ItemStack): Boolean =
        stack.`is`(Items.BRUSH) && stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getBooleanOr(TAG, false) == true

    private fun holdsTool(player: Player): Boolean = isTool(player.mainHandItem)

    private fun select(player: ServerPlayer, pos: BlockPos, first: Boolean) {
        if (!StaffAccess.isActive(player)) {
            player.sendSystemMessage(Lang.text("portal.admin-only"))
            return
        }
        val dimension = player.level().dimension()
        if (dimension != Level.OVERWORLD && dimension != Level.END) {
            player.sendSystemMessage(Lang.text("portal.wrong-world"))
            return
        }
        val selection = selections[player.uuid]?.takeIf { it.dimension == dimension }
            ?: Selection(dimension).also { selections[player.uuid] = it }
        if (first) selection.first = pos else selection.second = pos
        val label = Lang.plain(if (first) "portal.corner-first" else "portal.corner-second")
        val a = selection.first
        val b = selection.second
        val size = if (a != null && b != null) PortalBox.of(a, b) else null
        player.sendSystemMessage(
            Lang.text(
                "portal.position",
                "label" to label,
                "x" to pos.x,
                "y" to pos.y,
                "z" to pos.z,
                "size" to (size?.let { Lang.plain("portal.size", "volume" to it.volume) } ?: ""),
            ),
        )
        if (size != null) {
            selection.token = UUID.randomUUID().toString().substring(0, 8)
            player.sendSystemMessage(
                Lang.text(
                    "portal.confirm",
                    "accept" to Paint.runs("/wilderness portal accept ${selection.token}")(Lang.text("portal.accept")),
                    "cancel" to Paint.runs("/wilderness portal cancel ${selection.token}")(Lang.text("portal.cancel")),
                ),
            )
        }
    }

    /**
     * The [Accept] button: builds the portal from the two selected corners. The command is
     * only ever run by clicking, since it needs the [token] the button for this selection carries.
     */
    fun accept(player: ServerPlayer, token: String): Component {
        val selection = selections[player.uuid]?.takeIf { it.dimension == player.level().dimension() && it.token == token }
        val a = selection?.first
        val b = selection?.second
        if (a == null || b == null) return Lang.text("portal.select-first")
        val box = PortalBox.of(a, b)
        if (box.volume > WildernessPortals.MAX_VOLUME) {
            return Lang.text("portal.too-large", "volume" to box.volume, "max" to WildernessPortals.MAX_VOLUME)
        }
        val level = player.level()
        if (WildernessPortals.overlaps(level, box)) {
            return Lang.text("portal.overlaps")
        }
        selections.remove(player.uuid)
        WildernessPortals.create(level, box)
        takeTools(player)
        return Lang.text("portal.created", "volume" to box.volume)
    }

    /** The brush has done its job: every Portal selector the player carries goes. */
    private fun takeTools(player: ServerPlayer) {
        val inventory = player.inventory
        for (slot in 0 until inventory.containerSize) {
            if (isTool(inventory.getItem(slot))) inventory.setItem(slot, ItemStack.EMPTY)
        }
        if (isTool(player.containerMenu.carried)) player.containerMenu.carried = ItemStack.EMPTY
        player.containerMenu.broadcastFullState()
        player.inventoryMenu.broadcastFullState()
    }

    /** The [Cancel] button: forgets the selection. */
    fun cancel(player: ServerPlayer, token: String): Component {
        val selection = selections[player.uuid]
        if (selection == null || selection.token != token) return Lang.text("portal.nothing-selected")
        selections.remove(player.uuid)
        return Lang.text("portal.cleared")
    }

    /** `/wilderness portal create`: hands over the tool. */
    fun give(player: ServerPlayer): Component {
        if (player.inventory.contains { isTool(it) }) return Lang.text("portal.already-have")
        if (!player.inventory.add(tool())) return Lang.text("store.inventory-full")
        return Lang.text("portal.instructions")
    }
}
