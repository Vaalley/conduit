package eu.mctraveler.gametest

import eu.mctraveler.region.RegionBorders
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.gametest.framework.GameTestHelper

/** `/rg borders` (issue #119): an admin-only toggle. What it draws can only be judged on a real client. */
class RegionBordersGameTest {

    @GameTest
    fun nonAdminsCannotUseIt(helper: GameTestHelper) {
        val player = MessageCapturingPlayer.join(helper, "T119Plain")
        try {
            player.runCommand("rg borders")
            helper.assertTrue(
                player.messages.none { it.string.contains("Region borders") },
                "a non-admin could toggle borders: ${player.messages.map { it.string }}",
            )
            helper.succeed()
        } finally {
            player.leave()
        }
    }

    @GameTest
    fun anAdminCanToggleItOnAndOff(helper: GameTestHelper) {
        val admin = MessageCapturingPlayer.join(helper, "T119Admin")
        try {
            admin.makeAdmin()
            createRegion(helper, admin, 0.0 to 0.0, 5.0 to 3.0)
            admin.runCommand("rg borders")
            helper.assertTrue(admin.messages.last().string.contains("on"), "toggle on said ${admin.messages.last().string}")
            admin.runCommand("rg borders")
            helper.assertTrue(admin.messages.last().string.contains("off"), "toggle off said ${admin.messages.last().string}")
            helper.succeed()
        } finally {
            admin.leave()
        }
    }

    @GameTest
    fun aRegionGetsAWallOnEachSideNearTheAdmin(helper: GameTestHelper) {
        val admin = MessageCapturingPlayer.join(helper, "T119Walls")
        try {
            val region = createRegion(helper, admin, 0.0 to 0.0, 5.0 to 3.0)
            val walls = RegionBorders.wallsFor(region, region.minX + 2, 1, region.minZ + 1, "minecraft:glass")
            helper.assertValueEqual(walls.keys.size, 4, "walls drawn")
            // A wall sits on the outer face of the edge blocks, straddling it by half its thickness.
            helper.assertTrue(walls.getValue(RegionBorders.Side.WEST).x < region.minX.toDouble(), "west wall not on the west edge")
            helper.assertTrue(walls.getValue(RegionBorders.Side.EAST).x > region.maxX.toDouble(), "east wall not past the east edge")
            // A region far outside the window is not drawn.
            helper.assertTrue(
                RegionBorders.wallsFor(region, region.minX + 5_000, 1, region.minZ, "minecraft:glass").isEmpty(),
                "a faraway region was drawn",
            )
            helper.succeed()
        } finally {
            admin.leave()
        }
    }

    @GameTest
    fun aWallIsABlockDisplayWithItsBlockAndSize(helper: GameTestHelper) {
        val wall = RegionBorders.Wall(1.0, 2.0, 3.0, 0.1f, 8f, 5f, "minecraft:glass", 1.05, 6.0, 5.5)
        val display = RegionBorders.displayOf(helper.level, wall)
        val values = display.entityData.nonDefaultValues!!.map { it.value() }
        helper.assertTrue(
            values.any { it == net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState() },
            "the display's block is not glass: $values",
        )
        helper.assertTrue(
            values.any { it is org.joml.Vector3fc && it.x() == 0.1f && it.y() == 8f && it.z() == 5f },
            "the display's scale is not the wall's size: $values",
        )
        // The entity sits at the origin beside the admin, the model is shifted back to the wall's corner,
        // and the culling box reaches the wall's far end and its top.
        helper.assertTrue(values.any { it == 5f }, "no culling width covering the wall: $values")
        helper.assertTrue(values.any { it == 4f }, "no culling height up to the wall's top: $values")
        helper.assertTrue(
            values.any { it is org.joml.Vector3fc && it.x() < 0f && it.y() < 0f && it.z() < 0f },
            "the model is not shifted back from the origin: $values",
        )
        helper.assertTrue(display.position().distanceTo(net.minecraft.world.phys.Vec3(1.05, 6.0, 5.5)) < 1e-6, "the entity is not at the origin")
        helper.succeed()
    }
}
