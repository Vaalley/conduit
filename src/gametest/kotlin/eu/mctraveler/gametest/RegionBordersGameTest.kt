package eu.mctraveler.gametest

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
}
