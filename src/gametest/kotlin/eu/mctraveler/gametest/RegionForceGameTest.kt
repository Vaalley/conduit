package eu.mctraveler.gametest

import eu.mctraveler.region.RegionProtection
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Paint
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks

/** `-force` on `/rg end` and `/rg extend`: admins may overlap other regions, and are told which (issue #117). */
class RegionForceGameTest {

    @GameTest
    fun anAdminMayForceAnExtendAcrossAnotherRegionAndIsToldWhich(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117FrcA")
        val bob = MessageCapturingPlayer.join(helper, "T117FrcB")
        val admin = MessageCapturingPlayer.join(helper, "T117FrcAdm")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 5.0 to 3.0)
            createRegion(helper, bob, 0.0 to 6.0, 5.0 to 9.0)
            admin.makeAdmin()
            admin.standAt(helper, 2.0, 1.0, 1.0)
            admin.face(Direction.SOUTH)

            admin.runCommand("rg extend 10")
            helper.assertTrue(
                admin.messages.last().string.contains("Overlapping region"),
                "the plain extend should still refuse to overlap",
            )

            admin.runCommand("rg extend 10 -force")
            val reply = admin.messages.last().string
            helper.assertTrue(reply.contains("Extended"), "the forced extend was refused: $reply")
            helper.assertTrue(reply.contains("overlaps: T117FrcB's Place"), "the reply names no overlapped region: $reply")
            helper.assertTrue(region.maxZ >= region.minZ + 13, "the region did not grow")
            helper.succeed()
        } finally {
            alice.leave()
            bob.leave()
            admin.leave()
        }
    }

    @GameTest
    fun anAdminMayForceANewRegionOverAnotherOne(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117FrcC")
        val admin = MessageCapturingPlayer.join(helper, "T117FrcAdm2")
        try {
            createRegion(helper, alice, 0.0 to 0.0, 7.0 to 1.0)
            admin.makeAdmin()
            admin.standAt(helper, 0.0, 1.0, 0.0)
            admin.runCommand("rg start")
            admin.standAt(helper, 7.0, 1.0, 5.0)
            admin.runCommand("rg end")
            helper.assertTrue(admin.messages.last().string.contains("Overlapping region"), "the plain end should still refuse")

            admin.runCommand("rg end -force")
            val reply = admin.messages.last().string
            helper.assertTrue(reply.contains("created") && reply.contains("overlaps: T117FrcC's Place"), "unexpected reply: $reply")
            val made = RegionsFeature.regionAt(helper.level, helper.absolutePos(BlockPos(2, 1, 4)))
            helper.assertTrue(made != null && made.title == "T117FrcAdm2's Place", "the forced region was not created")
            helper.succeed()
        } finally {
            alice.leave()
            admin.leave()
        }
    }

    @GameTest
    fun nonAdminsGetTheOrdinaryRefusalEvenWithForce(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117FrcD")
        val bob = MessageCapturingPlayer.join(helper, "T117FrcE")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 5.0 to 3.0)
            createRegion(helper, bob, 0.0 to 6.0, 5.0 to 9.0)
            val edge = region.maxZ
            alice.standAt(helper, 2.0, 1.0, 1.0)
            alice.face(Direction.SOUTH)
            alice.runCommand("rg extend 10 -force")
            helper.assertValueEqual(
                alice.messages.last(),
                Paint.error("Overlapping region ", Paint.red("T117FrcE's Place"), "!"),
                "the non-admin -force reply",
            )
            helper.assertValueEqual(region.maxZ, edge, "the region grew for a non-admin")
            helper.succeed()
        } finally {
            alice.leave()
            bob.leave()
        }
    }

    @GameTest
    fun anOverlapOnlyOpensItsSharedPartToTheOtherRegionsMembers(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117OvlA")
        val bob = MessageCapturingPlayer.join(helper, "T117OvlB")
        val admin = MessageCapturingPlayer.join(helper, "T117OvlAdm")
        try {
            // Alice's region runs z 0..3 and Bob's z 6..9; a forced extend makes them share z 6.
            createRegion(helper, alice, 0.0 to 0.0, 5.0 to 3.0)
            createRegion(helper, bob, 0.0 to 6.0, 5.0 to 9.0)
            admin.makeAdmin()
            admin.standAt(helper, 2.0, 1.0, 1.0)
            admin.face(Direction.SOUTH)
            admin.runCommand("rg extend 3 -force")

            val level = helper.level
            val aliceOnly = helper.absolutePos(BlockPos(2, 2, 2))
            val shared = helper.absolutePos(BlockPos(2, 2, 6))
            val bobOnly = helper.absolutePos(BlockPos(2, 2, 8))

            // The shared strip is open to a member of either region...
            helper.assertTrue(RegionProtection.allowsBlockChange(alice, level, shared), "Alice was refused the shared part")
            helper.assertTrue(RegionProtection.allowsBlockChange(bob, level, shared), "Bob was refused the shared part")
            // ...but only that strip: the rest of the other region stays closed.
            helper.assertTrue(RegionProtection.allowsBlockChange(alice, level, aliceOnly), "Alice was refused her own part")
            helper.assertFalse(RegionProtection.allowsBlockChange(alice, level, bobOnly), "Alice could edit all of Bob's region")
            helper.assertTrue(RegionProtection.allowsBlockChange(bob, level, bobOnly), "Bob was refused his own part")
            helper.assertFalse(RegionProtection.allowsBlockChange(bob, level, aliceOnly), "Bob could edit all of Alice's region")
            helper.succeed()
        } finally {
            alice.leave()
            bob.leave()
            admin.leave()
        }
    }

    @GameTest
    fun theSharedPartAlsoOpensPressurePlatesBoatsAndVillagersToBothRegionsMembers(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117Ovl2A")
        val bob = MessageCapturingPlayer.join(helper, "T117Ovl2B")
        val admin = MessageCapturingPlayer.join(helper, "T117Ovl2Adm")
        try {
            val regionA = createRegion(helper, alice, 0.0 to 0.0, 5.0 to 3.0)
            val regionB = createRegion(helper, bob, 0.0 to 6.0, 5.0 to 9.0)
            for (region in listOf(regionA, regionB)) region.flags.remove("PUBLIC_REDSTONE")
            admin.makeAdmin()
            admin.standAt(helper, 2.0, 1.0, 1.0)
            admin.face(Direction.SOUTH)
            admin.runCommand("rg extend 3 -force")

            val level = helper.level
            val shared = BlockPos(2, 2, 6)
            val aliceOnly = BlockPos(2, 2, 2)
            val bobOnly = BlockPos(2, 2, 8)
            val plate = Blocks.STONE_PRESSURE_PLATE.defaultBlockState()

            // Pressure plates.
            helper.assertTrue(RegionProtection.allowsPressurePlate(plate, level, helper.absolutePos(shared), alice), "Alice was kept off the shared plate")
            helper.assertTrue(RegionProtection.allowsPressurePlate(plate, level, helper.absolutePos(shared), bob), "Bob was kept off the shared plate")
            helper.assertFalse(RegionProtection.allowsPressurePlate(plate, level, helper.absolutePos(bobOnly), alice), "Alice stood on a plate in all of Bob's region")

            // Chest boats.
            val sharedBoat = helper.spawn(EntityTypes.OAK_CHEST_BOAT, shared)
            helper.assertTrue(RegionProtection.allowsBoatPush(sharedBoat, alice), "Alice could not push the shared boat")
            helper.assertTrue(RegionProtection.allowsBoatPush(sharedBoat, bob), "Bob could not push the shared boat")
            val bobBoat = helper.spawn(EntityTypes.OAK_CHEST_BOAT, bobOnly)
            helper.assertFalse(RegionProtection.allowsBoatPush(bobBoat, alice), "Alice pushed a boat in all of Bob's region")

            // Villagers, with something in hand (an empty hand only looks at the trades).
            alice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.STICK))
            bob.setItemInHand(InteractionHand.MAIN_HAND, ItemStack(Items.STICK))
            val sharedVillager = helper.spawnWithNoFreeWill(EntityTypes.VILLAGER, shared)
            helper.assertTrue(RegionProtection.allowsEntityInteract(alice, InteractionHand.MAIN_HAND, sharedVillager), "Alice was refused the shared villager")
            helper.assertTrue(RegionProtection.allowsEntityInteract(bob, InteractionHand.MAIN_HAND, sharedVillager), "Bob was refused the shared villager")
            val aliceVillager = helper.spawnWithNoFreeWill(EntityTypes.VILLAGER, aliceOnly)
            helper.assertFalse(RegionProtection.allowsEntityInteract(bob, InteractionHand.MAIN_HAND, aliceVillager), "Bob used a villager in all of Alice's region")
            helper.succeed()
        } finally {
            alice.leave()
            bob.leave()
            admin.leave()
        }
    }
}
