package eu.mctraveler.gametest

import eu.mctraveler.region.RegionProtection
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Paint
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.gametest.framework.GameTestHelper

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
}
