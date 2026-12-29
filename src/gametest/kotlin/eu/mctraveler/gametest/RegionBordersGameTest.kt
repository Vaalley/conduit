package eu.mctraveler.gametest

import eu.mctraveler.region.RegionBorders
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.gametest.framework.GameTestHelper

/** `/rg borders` (issue #119): a toggle anyone can use. What it draws can only be judged on a real client. */
class RegionBordersGameTest {

    @GameTest
    fun anyoneCanToggleItAndGetsTheNotice(helper: GameTestHelper) {
        val player = MessageCapturingPlayer.join(helper, "T119Plain")
        try {
            player.runCommand("rg borders")
            val said = player.messages.joinToString("\n") { it.string }
            helper.assertTrue(said.contains("Region borders on"), "a plain player could not toggle borders: $said")
            helper.assertTrue(
                said.contains("INFO This feature is experimental and may not render properly.\nRegion borders render in a radius of 64 blocks around you.") &&
                    said.contains("Type /region borders again to turn back off."),
                "the notice is missing or wrong: $said",
            )
            player.runCommand("rg borders")
            helper.assertTrue(player.messages.last().string.contains("off"), "toggling again said ${player.messages.last().string}")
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
    fun aRegionWithCustomHeightBoundsGetsAFloorAndALid(helper: GameTestHelper) {
        val admin = MessageCapturingPlayer.join(helper, "T119Box")
        try {
            val region = createRegion(helper, admin, 0.0 to 0.0, 5.0 to 3.0)
            val full = RegionBorders.wallsFor(region, region.minX + 2, 0, region.minZ + 1, "minecraft:glass")
            helper.assertTrue(RegionBorders.Side.TOP !in full && RegionBorders.Side.BOTTOM !in full, "a full-height region got a lid or floor")
            region.startY = 20
            region.endY = 4
            val box = RegionBorders.wallsFor(region, region.minX + 2, 10, region.minZ + 1, "minecraft:glass")
            helper.assertValueEqual(box.keys.size, 6, "walls of a box")
            helper.assertTrue(box.getValue(RegionBorders.Side.TOP).y > 20.0, "the lid is not above the top block")
            helper.assertTrue(box.getValue(RegionBorders.Side.BOTTOM).y < 4.0 + 0.1, "the floor is not at the bottom block")
            helper.assertTrue(box.getValue(RegionBorders.Side.TOP).sy < 1f, "the lid is not thin")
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
